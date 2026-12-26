# Runs AygoBridge's NCM helper on the phone over adb. See README.md, "USB network".
param([ValidateSet('start','stop','status')][string]$Action='status',[switch]$AllowInternet,[ValidateRange(1,480)][int]$Minutes=60)
$ErrorActionPreference='Stop'
$log='/data/local/tmp/aygobridge-ncm.log'
switch($Action){
 'start' {
  $apk=(adb shell pm path local.aygobridge | Select-Object -First 1) -replace '^package:',''
  if(!$apk){throw 'Install AygoBridge on the phone first'}
  $options="--minutes $Minutes"
  if($AllowInternet){$options+=' --allow-internet'}
  # setsid and nohup keep the helper alive when the cable moves from the computer to the car.
  adb shell "CLASSPATH='$($apk.Trim())' setsid nohup app_process / local.aygobridge.NcmShare $options >$log 2>&1 </dev/null &"
  'Started. Move the cable to the car, or run: ./Ncm.ps1 status'
 }
 'stop' {adb shell "touch /data/local/tmp/aygobridge-ncm.stop"}
 'status' {adb shell "cat $log"}
}
