# Opens Google's Android emulator with AygoBridge and a network link for a head unit VM. See README.md, "Virtual phone".
param([ValidateSet('start','link','stop')][string]$Action='start',[int]$Port=5584,[int]$LinkPort=7044,[string]$Image='system-images;android-35;google_apis;x86_64')
$ErrorActionPreference='Stop'
$name='AygoBridge'
$sdk=@($env:ANDROID_HOME,$env:ANDROID_SDK_ROOT,"$env:LOCALAPPDATA\Android\Sdk") | Where-Object {$_ -and (Test-Path $_)} | Select-Object -First 1
if(!$sdk){throw 'Install the Android SDK and set ANDROID_HOME'}
$adb="$sdk\platform-tools\adb.exe"
$emulator="$sdk\emulator\emulator.exe"
# Always name the emulator, so that a real phone on USB is never touched.
$serial="emulator-$Port"
function Phone {
 # Windows PowerShell turns any stderr text of a program into an error; judge adb by its exit code.
 $ErrorActionPreference='Continue'
 $out=& $adb -s $serial @args 2>&1 | ForEach-Object {"$_"} | Out-String
 if($LASTEXITCODE){throw "adb $args failed: $out"}
 $out.Trim()
}
function Wait-Phone([string]$Property,[string]$Value) {
 $ErrorActionPreference='Continue'
 $end=(Get-Date).AddMinutes(15)
 while((& $adb -s $serial shell getprop $Property 2>$null | Out-String).Trim() -ne $Value){
  if((Get-Date) -gt $end){throw "The virtual phone did not reach $Property=$Value in 15 minutes"}
  Start-Sleep 2
 }
}
function Open-Link {
 Phone root | Out-Null
 Start-Sleep 3
 Wait-Phone sys.boot_completed 1
 # AygoBridge only serves USB networks, so the card facing the head unit VM gets that name.
 $setup=@'
if ! ip link show usb0 >/dev/null 2>&1; then
 ip link set eth1 down
 ip link set eth1 name usb0 || exit 1
fi
ip addr replace 192.168.7.2/24 dev usb0
ip link set usb0 up
ndc network interface add local usb0 >/dev/null 2>&1
ndc network route add local usb0 192.168.7.0/24 >/dev/null 2>&1
if [ -f /data/local/tmp/car-dhcp.pid ]; then kill $(cat /data/local/tmp/car-dhcp.pid) 2>/dev/null; fi
if which dnsmasq >/dev/null; then
 # Android's dnsmasq takes its interface from a command on its input, and fails when that closes.
 (printf 'update_ifaces|usb0\0'; exec sleep 86400) 2>/dev/null </dev/null | dnsmasq --keep-in-foreground --no-resolv --no-poll --no-hosts --port=0 --interface=usb0 --bind-interfaces --dhcp-authoritative --dhcp-range=192.168.7.44,192.168.7.44,1h --dhcp-option=3 --dhcp-leasefile=/data/local/tmp/car-dhcp.leases --pid-file= >/data/local/tmp/car-dhcp.log 2>&1 &
 echo $! >/data/local/tmp/car-dhcp.pid
 sleep 1
 kill -0 $! 2>/dev/null && echo "DHCP offers 192.168.7.44" || cat /data/local/tmp/car-dhcp.log
else
 echo "No DHCP server in this Android version. Give the head unit 192.168.7.44/24 by hand."
fi
ip -br addr show usb0
'@ -replace "`r",''
 $file=New-TemporaryFile
 try {
  [IO.File]::WriteAllText($file,$setup)
  Phone push $file /data/local/tmp/car-link.sh | Out-Null
 } finally {Remove-Item $file}
 Phone shell sh /data/local/tmp/car-link.sh
 & "$PSScriptRoot\Screen.ps1" start -Serial $serial | Out-Null
 Phone shell am start -n local.aygobridge/.Dashboard | Out-Null
 "The head unit VM connects with: -netdev socket,id=phone,connect=127.0.0.1:$LinkPort"
}
switch($Action){
 'start' {
  if(!(Test-Path $emulator)){throw 'Install the SDK package "emulator"'}
  $apk="$PSScriptRoot\build\AygoBridge.apk"
  if(!(Test-Path $apk)){throw 'Run ./Build.ps1 first'}
  $java=if(Get-Command java -ErrorAction SilentlyContinue){'java'}else{"$env:JAVA_HOME\bin\java.exe"}
  if($java -ne 'java' -and !(Test-Path $java)){throw 'Install Java and set JAVA_HOME'}
  if((& $emulator -list-avds) -notcontains $name){
   $tools="$sdk\cmdline-tools\latest\bin"
   & "$tools\sdkmanager.bat" $Image
   if($LASTEXITCODE){throw 'Could not install the Android image'}
   'no' | & "$tools\avdmanager.bat" create avd -n $name -k $Image -d pixel_6
   if($LASTEXITCODE){throw 'Could not create the virtual phone'}
  }
  if((& $adb devices | Out-String) -notmatch "(?m)^$serial\s"){
   # The Windows emulator dies when a TCP link drops, so it gets UDP and the bridge offers TCP.
   $phoneUdp=$LinkPort+2
   $bridgeUdp=$LinkPort+3
   $phone=Start-Process $emulator -PassThru -ArgumentList "-avd $name -port $Port -no-snapshot -qemu -netdev socket,id=car,udp=127.0.0.1:$bridgeUdp,localaddr=127.0.0.1:$phoneUdp -device virtio-net-pci,netdev=car,mac=02:00:00:00:07:02"
   Start-Process $java -WindowStyle Hidden -ArgumentList "`"$PSScriptRoot\tools\LinkBridge.java`" $LinkPort $phoneUdp $bridgeUdp $($phone.Id)" -RedirectStandardOutput "$PSScriptRoot\build\bridge.log" -RedirectStandardError "$PSScriptRoot\build\bridge-errors.log"
  }
  Wait-Phone sys.boot_completed 1
  Phone install -r $apk | Out-Null
  Open-Link
 }
 'link' {Open-Link}
 'stop' {Phone emu kill}
}
