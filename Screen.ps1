# Starts or stops the helper that opens apps on the car screen, over adb. See README.md, "Apps on the car screen".
param([ValidateSet('start','stop','status')][string]$Action='status',[string]$Serial)
$ErrorActionPreference='Stop'
$log='/data/local/tmp/aygobridge-screen.log'
$stop="pkill -f 'local.aygobridge.[A]ppScreen'"
$to=if($Serial){@('-s',$Serial)}else{@()}
$adb=if(Get-Command adb -ErrorAction SilentlyContinue){'adb'}else{
 $sdk=@($env:ANDROID_HOME,$env:ANDROID_SDK_ROOT,"$env:LOCALAPPDATA\Android\Sdk") | Where-Object {$_ -and (Test-Path $_)} | Select-Object -First 1
 "$sdk\platform-tools\adb.exe"
}
switch($Action){
 'start' {
  $apk=(& $adb @to shell pm path local.aygobridge | Select-Object -First 1) -replace '^package:',''
  if(!$apk){throw 'Install AygoBridge on the phone first'}
  # An older copy would keep running the code from before an update.
  & $adb @to shell "$stop; sleep 1"
  & $adb @to shell "CLASSPATH='$($apk.Trim())' setsid nohup app_process / local.aygobridge.AppScreen >$log 2>&1 </dev/null &"
  'Started. Open AygoBridge on the phone, then run: ./Screen.ps1 status'
 }
 'stop' {& $adb @to shell $stop}
 'status' {& $adb @to shell "cat $log"}
}
