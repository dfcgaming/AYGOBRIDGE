param([string]$ToolsVersion='35.0.0',[string]$Platform='android-35')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$b="$env:ANDROID_HOME\build-tools\$ToolsVersion"
$lib="$env:ANDROID_HOME\platforms\$Platform\android.jar"
if(!(Test-Path $lib)){throw 'Set ANDROID_HOME and install platform 35'}
Push-Location $PSScriptRoot
try {
 $temp="build\$([guid]::NewGuid())"
 New-Item -ItemType Directory "$temp\classes","$temp\dex","$temp\tests" -Force | Out-Null
 javac --release 11 -classpath $lib -d "$temp\classes" (Get-ChildItem src\*.java).FullName
 javac --release 11 -classpath "$temp\classes;$lib" -d "$temp\tests" tests\Check.java
 java -cp "$temp\tests;$temp\classes;$lib" local.aygobridge.Check
 jar cf "$temp\app.jar" -C "$temp\classes" .
 java -cp "$b\lib\d8.jar" com.android.tools.r8.D8 --min-api 30 --lib $lib --output "$temp\dex" "$temp\app.jar"
 & "$b\aapt2.exe" link -I $lib --manifest src\AndroidManifest.xml -o "$temp\base.apk"
 jar uf "$temp\base.apk" -C "$temp\dex" classes.dex
 & "$b\zipalign.exe" -f 4 "$temp\base.apk" "$temp\aligned.apk"
 if(!(Test-Path build\debug.p12)){
  keytool -genkeypair -keystore build\debug.p12 -storepass android -alias debug -keyalg RSA -validity 3650 -dname "CN=Android Debug"
 }
 java -jar "$b\lib\apksigner.jar" sign --ks build\debug.p12 --ks-pass pass:android --out build\AygoBridge.apk "$temp\aligned.apk"
 java -jar "$b\lib\apksigner.jar" verify build\AygoBridge.apk
} finally { Pop-Location }


