#!/bin/bash
# Tests AygoBridge without a phone or a car. Needs Ubuntu 24.04 on x86-64, root and about 2 GB.
#   apt-get install openjdk-21-jdk gcc zip zstd cpio kmod busybox-static iproute2 dnsmasq-base qemu-system-x86
# 1. The NCM helper against Android 17's own TetheringManager classes.
# 2. A virtual machine with a real Linux NCM device and NCM host, DHCP, the bridge and a pretend car.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/../.." && pwd)
b=${AYGOBRIDGE_VIRTUAL_BUILD:-$root/build/virtual}
android=17-robolectric-16653203
release=6.8.0-163
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
rm -rf "$b/classes" "$b/tests" "$b/stub" "$b/initrd"
mkdir -p "$b/lib" "$b/initrd" "$b/download"

if [ ! -f "$b/framework.jar" ]; then
  curl -fsS -o "$b/download/fw.jar" "https://repo1.maven.org/maven2/org/robolectric/android-all/$android/android-all-$android.jar"
  zip -qd "$b/download/fw.jar" android/os/Service.class # Clashes with android.app.Service.
  mv "$b/download/fw.jar" "$b/framework.jar"
fi
if [ ! -f "$b/kernel/ready" ]; then
  (cd "$b/download" && apt-get download "linux-image-$release-generic" "linux-modules-$release-generic" \
    "linux-modules-extra-$release-generic" "linux-tools-$release")
  for d in "$b"/download/*.deb; do dpkg -x "$d" "$b/kernel"; done
  depmod -b "$b/kernel" "$release-generic"
  ln -sfn "kernel/usr/lib/linux-tools-$release" "$b/usbip"
  touch "$b/kernel/ready"
fi

jdk=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
gcc -shared -fPIC -I"$jdk/include" -I"$jdk/include/linux" "$here/native.c" -o "$b/lib/libframework-connectivity-jni.so"
javac -nowarn --release 11 -cp "$b/framework.jar" -d "$b/classes" "$root"/src/*.java
javac -cp "$b/framework.jar" -d "$b/stub" $(find "$here/stub" -name '*.java')
javac -cp "$b/classes:$b/framework.jar" -d "$b/tests" "$root/tests/Check.java" "$root/tests/SoundCheck.java" "$here"/local/aygobridge/*.java
java -cp "$b/stub:$b/tests:$b/classes:$b/framework.jar" local.aygobridge.Check
java -Djava.library.path="$b/lib" -cp "$b/stub:$b/tests:$b/classes:$b/framework.jar" local.aygobridge.NcmShareCheck

# The machine boots this computer's own files read-only, with changes kept in memory.
mkdir -p "$b"/initrd/{bin,mods,proc,lower,upper,new}
cp "$(command -v busybox)" "$b/initrd/bin/busybox"
modprobe -d "$b/kernel" -S "$release-generic" --show-depends -a 9pnet_virtio 9p overlay | sed -n 's/^insmod //p' | awk '!seen[$1]++ {print $1}' >"$b/initrd/order.host"
: >"$b/initrd/order"
while read -r m; do
  n=$(basename "$m" .zst)
  zstd -dqf "$m" -o "$b/initrd/mods/$n"
  echo "$n" >>"$b/initrd/order"
done <"$b/initrd/order.host"
cat >"$b/initrd/init" <<EOF
#!/bin/busybox sh
/bin/busybox --install -s /bin
mount -t proc none /proc
while read m; do insmod /mods/\$m; done </order
mount -t 9p -o trans=virtio,version=9p2000.L,ro,msize=512000,cache=loose host /lower || poweroff -f
mount -t tmpfs none /upper
mkdir /upper/up /upper/work
mount -t overlay -o lowerdir=/lower,upperdir=/upper/up,workdir=/upper/work none /new
mount -t proc none /new/proc
mount -t sysfs none /new/sys
mount -t devtmpfs none /new/dev
mount -t tmpfs none /new/run
mount -t tmpfs none /new/tmp
chroot /new /bin/sh "$here/guest.sh" "$b"
echo "RESULT \$?"
poweroff -f
EOF
chmod +x "$b/initrd/init"
(cd "$b/initrd" && find . | cpio -o -H newc --quiet | gzip) >"$b/initrd.gz"
kvm=()
[ -w /dev/kvm ] && kvm=(-enable-kvm -cpu host)
timeout 900 qemu-system-x86_64 "${kvm[@]}" -m 2048 -smp 2 -nographic -no-reboot -nic none \
  -kernel "$b/kernel/boot/vmlinuz-$release-generic" -initrd "$b/initrd.gz" -append "console=ttyS0 quiet loglevel=3 panic=-1" \
  -virtfs local,path=/,mount_tag=host,security_model=none,readonly=on,multidevs=remap </dev/null >"$b/vm.log" && true
tr -d "\r" <"$b/vm.log" | sed -n "s/^PICTURE //p" | base64 -d >"$b/screen.png"
grep -av "^PICTURE" "$b/vm.log"
grep -q "^RESULT 0" "$b/vm.log"
