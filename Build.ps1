param([string]$ToolsVersion='35.0.0',[string]$Platform='android-35',[string]$SigningKey=$env:AYGOBRIDGE_SIGNING_KEY,[string]$StorePass=$env:AYGOBRIDGE_STORE_PASS)
$ErrorActionPreference='Stop'
# Windows PowerShell 5.1 goes on after a failed program, and would sign an APK without code.
function Run {
 $program,$rest=$args
 & $program @rest
 if($LASTEXITCODE){throw "$program failed with exit code $LASTEXITCODE"}
}
$b="$env:ANDROID_HOME\build-tools\$ToolsVersion"
$lib="$env:ANDROID_HOME\platforms\$Platform\android.jar"
if(!(Test-Path $lib)){throw 'Set ANDROID_HOME and install platform 35'}
Push-Location $PSScriptRoot
try {
 $temp="build\$([guid]::NewGuid())"
 New-Item -ItemType Directory "$temp\classes","$temp\dex","$temp\tests" -Force | Out-Null
 Run javac --release 11 -classpath $lib -d "$temp\classes" (Get-ChildItem src\*.java).FullName
 Run javac --release 11 -classpath "$temp\classes;$lib" -d "$temp\tests" tests\Check.java tests\SoundCheck.java
 Run java -cp "$temp\tests;$temp\classes;$lib" local.aygobridge.Check
 Run jar cf "$temp\app.jar" -C "$temp\classes" .
 Run java -cp "$b\lib\d8.jar" com.android.tools.r8.D8 --min-api 30 --lib $lib --output "$temp\dex" "$temp\app.jar"
 Run "$b\aapt2.exe" compile --dir res -o "$temp\res.zip"
 Run "$b\aapt2.exe" link -I $lib --manifest src\AndroidManifest.xml -o "$temp\base.apk" "$temp\res.zip"
 Run jar uf "$temp\base.apk" -C "$temp\dex" classes.dex
 Run "$b\zipalign.exe" -f 4 "$temp\base.apk" "$temp\aligned.apk"
 if(!$SigningKey){$SigningKey='build\debug.p12';$StorePass='android';if(!(Test-Path $SigningKey)){Run keytool -genkeypair -keystore $SigningKey -storepass $StorePass -alias debug -keyalg RSA -validity 3650 -dname 'CN=Android Debug'|Out-Null}}
 if(!$StorePass){throw 'Set AYGOBRIDGE_STORE_PASS for an existing signing key'}
 Run java -jar "$b\lib\apksigner.jar" sign --ks $SigningKey --ks-pass "pass:$StorePass" --out build\AygoBridge.apk "$temp\aligned.apk"
 Run java -jar "$b\lib\apksigner.jar" verify build\AygoBridge.apk
} finally { Pop-Location }
