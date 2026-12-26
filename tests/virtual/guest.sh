#!/bin/sh
# Runs inside the virtual machine. Plugs a virtual phone into a virtual car over USB NCM.
# $1 is the build folder.
build=$1
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
fail() { echo "FAILED: $1"; dmesg | tail -n 15; exit 1; }
for m in libcomposite usb_f_ncm cdc_ncm usbip-vudc vhci-hcd veth; do modprobe -d "$build/kernel" "$m" || fail "module $m"; done
mount -t configfs none /sys/kernel/config
ip link set lo up

# The phone: a USB device with one NCM function whose network is called usb0, like the Galaxy S25.
g=/sys/kernel/config/usb_gadget/phone
mkdir -p $g/strings/0x409 $g/configs/c.1 $g/functions/ncm.usb0
echo 0x04e8 >$g/idVendor
echo 0x6864 >$g/idProduct
echo "Virtual phone" >$g/strings/0x409/product
echo 02:00:00:00:07:02 >$g/functions/ncm.usb0/dev_addr
echo 02:00:00:00:07:44 >$g/functions/ncm.usb0/host_addr
ln -s $g/functions/ncm.usb0 $g/configs/c.1/
echo usbip-vudc.0 >$g/UDC || fail "USB device"

# The cable.
"$build/usbip/usbipd" --device -D
for i in 1 2 3 4 5; do "$build/usbip/usbip" attach -r 127.0.0.1 -d usbip-vudc.0 && break; sleep 1; done

# Two separate network stacks, so that traffic has to cross the USB link.
ip netns add phone
ip netns add car
phone=$(cat $g/functions/ncm.usb0/ifname)
for i in $(seq 20); do
  car=$(for n in /sys/class/net/*; do [ "$(cat $n/address)" = 02:00:00:00:07:44 ] && basename $n; done)
  [ -n "$car" ] && break
  sleep 1
done
[ -n "$car" ] || fail "the car did not see a USB network"
driver=$(basename "$(readlink -f /sys/class/net/$car/device/driver)")
echo "USB: car side is $car, driver $driver"
[ "$driver" = cdc_ncm ] || fail "expected the NCM driver"
ip link set "$phone" netns phone name usb0
ip link set "$car" netns car name usbcar

# What NcmShare asks Android for: this address, and a DHCP server that offers only one address.
p="ip netns exec phone"
c="ip netns exec car"
$p ip link set lo up
$p ip addr add 192.168.7.2/24 dev usb0
$p ip link set usb0 up
$p dnsmasq --conf-file=/dev/null --port=0 --interface=usb0 --bind-interfaces --dhcp-authoritative \
  --dhcp-range=192.168.7.44,192.168.7.44,255.255.255.0 --dhcp-leasefile=/tmp/leases --pid-file=/tmp/dnsmasq.pid || fail DHCP
$c ip link set lo up
$c ip link set usbcar up
printf '#!/bin/sh\n[ "$1" = bound ] && ip addr add $ip/24 dev $interface && echo "DHCP: car got $ip from $serverid"\nexit 0\n' >/tmp/lease
chmod +x /tmp/lease
$c busybox udhcpc -i usbcar -q -n -t 10 -s /tmp/lease 2>/dev/null || fail "no DHCP address"

java="java -XX:TieredStopAtLevel=1 -Djava.awt.headless=true -cp $build/tests:$build/classes:$build/framework.jar"
$p $java local.aygobridge.VirtualPhone usb0 >/tmp/phone.log 2>&1 &
$c timeout 400 $java local.aygobridge.HeadUnit usbcar /tmp/screen.png
result=$?
echo "USB bytes received by the car: $($c cat /sys/class/net/usbcar/statistics/rx_bytes)"
if [ $result = 0 ]; then echo "PICTURE $(base64 -w0 /tmp/screen.png)"; else cat /tmp/phone.log; fi
exit $result
