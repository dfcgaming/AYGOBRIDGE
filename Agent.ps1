# Starts or stops the AygoBridge agent over adb: one phone process that runs the USB NCM link and
# the car screen together, so no computer is needed while driving. Start it once per boot (over a
# USB cable or wireless debugging); setsid and nohup keep it alive after adb disconnects and when
# the cable moves to the car. See README.md, "One press with no computer".
param([ValidateSet('start','stop','status')][string]$Action='status',[switch]$AllowInternet,[ValidateRange(1,480)][int]$Minutes=480,[string]$Serial)
$ErrorActionPreference='Stop'
$log='/data/local/tmp/aygobridge-agent.log'
$stopFile='/data/local/tmp/aygobridge-ncm.stop'
$kill="pkill -f 'local.aygobridge.[A]gent'"
$to=if($Serial){@('-s',$Serial)}else{@()}
$adb=if(Get-Command adb -ErrorAction SilentlyContinue){'adb'}else{
 $sdk=@($env:ANDROID_HOME,$env:ANDROID_SDK_ROOT,"$env:LOCALAPPDATA\Android\Sdk") | Where-Object {$_ -and (Test-Path $_)} | Select-Object -First 1
 "$sdk\platform-tools\adb.exe"
}
switch($Action){
 'start' {
  $apk=(& $adb @to shell pm path local.aygobridge | Select-Object -First 1) -replace '^package:',''
  if(!$apk){throw 'Install AygoBridge on the phone first'}
  $options="--minutes $Minutes"
  if($AllowInternet){$options+=' --allow-internet'}
  # An older copy would keep running the code from before an update.
  & $adb @to shell "$kill; rm -f $stopFile; sleep 1"
  & $adb @to shell "CLASSPATH='$($apk.Trim())' setsid nohup app_process / local.aygobridge.Agent $options >$log 2>&1 </dev/null &"
  'Started. Open AygoBridge on the phone, then plug into the car. Check: ./Agent.ps1 status'
 }
 'stop' {& $adb @to shell "touch $stopFile; $kill"}
 'status' {& $adb @to shell "cat $log"}
}
