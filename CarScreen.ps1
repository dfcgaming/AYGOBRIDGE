# Opens the virtual car screen. With -Usb it uses the phone plugged into this computer.
# Needs JDK 17 and, like Build.ps1, Android SDK platform 35. See README.md, "Virtual car screen".
param([switch]$Usb,[string]$Platform='android-35')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$lib="$env:ANDROID_HOME\platforms\$Platform\android.jar"
if(!(Test-Path $lib)){throw 'Set ANDROID_HOME and install platform 35'}
$out="$PSScriptRoot\build\carscreen"
New-Item -ItemType Directory $out -Force | Out-Null
$names='src\Link','src\Rfb','src\Discovery','src\NcmShare','tests\virtual\local\aygobridge\VirtualPhone','tests\virtual\local\aygobridge\HeadUnit','tests\virtual\local\aygobridge\CarSession','tests\virtual\local\aygobridge\CarScreen'
javac -nowarn -encoding UTF-8 -classpath $lib -d $out ($names | ForEach-Object {"$PSScriptRoot\$_.java"})
$mode=@(); if($Usb){$mode='usb'}
java -cp $out local.aygobridge.CarScreen @mode
