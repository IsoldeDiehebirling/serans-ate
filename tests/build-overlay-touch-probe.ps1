[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$AndroidSdk,
    [Parameter(Mandatory)][string]$Keystore,
    [Parameter(Mandatory)][ValidatePattern('^local\.seransate\.[a-z][a-z0-9]*$')][string]$TargetPackage,
    [string]$JdkPath = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'
if (!$env:X_KEYSTORE_PASSWORD -or !$env:X_KEY_PASSWORD) {
    throw 'Set X_KEYSTORE_PASSWORD and X_KEY_PASSWORD in the build process.'
}
$sdk = (Resolve-Path -LiteralPath $AndroidSdk).Path
$key = (Resolve-Path -LiteralPath $Keystore).Path
$buildTools = Join-Path $sdk 'build-tools/34.0.0'
$androidJar = Join-Path $sdk 'platforms/android-34/android.jar'
if (!(Test-Path -LiteralPath $buildTools)) { $buildTools = Join-Path $sdk 'android-14' }
if (!(Test-Path -LiteralPath $androidJar)) { $androidJar = Join-Path $sdk 'android-34-ext12/android.jar' }
if (!$JdkPath) {
    $JdkPath = Get-ChildItem -LiteralPath $sdk -Directory -Filter 'jdk-17*' | Select-Object -First 1 -ExpandProperty FullName
}
if (!$JdkPath) { throw 'Set JAVA_HOME or pass -JdkPath for JDK 17.' }
$jdk = (Resolve-Path -LiteralPath $JdkPath).Path
$out = (New-Item -ItemType Directory -Force "$PSScriptRoot/../build/overlay-touch-probe").FullName
$classes = (New-Item -ItemType Directory -Force "$out/classes").FullName
$dex = (New-Item -ItemType Directory -Force "$out/dex").FullName
$manifest = "$out/AndroidManifest.xml"
@"
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="local.seransate.touchprobe">
    <uses-sdk android:minSdkVersion="31" android:targetSdkVersion="34" />
    <application android:label="SERANS-ATE touch probe" />
    <instrumentation android:name=".OverlayTouchProbe" android:targetPackage="$TargetPackage" />
</manifest>
"@ | Set-Content -LiteralPath $manifest -Encoding utf8

function Invoke-Checked($tool) {
    & $tool @args
    if ($LASTEXITCODE -ne 0) { throw "$(Split-Path -Leaf $tool) failed ($LASTEXITCODE)." }
}

$previousJavaHome = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $jdk
    Invoke-Checked "$jdk/bin/javac.exe" -encoding UTF-8 --release 8 -cp $androidJar -d $classes "$PSScriptRoot/OverlayTouchProbe.java"
    Invoke-Checked "$jdk/bin/jar.exe" cf "$out/classes.jar" -C $classes .
    Invoke-Checked "$buildTools/d8.bat" --lib $androidJar --min-api 31 --output $dex "$out/classes.jar"
    Invoke-Checked "$buildTools/aapt2.exe" link -I $androidJar --manifest $manifest -o "$out/unsigned.apk"
    Invoke-Checked "$jdk/bin/jar.exe" uf "$out/unsigned.apk" -C $dex classes.dex
    Invoke-Checked "$buildTools/zipalign.exe" -p -f 4 "$out/unsigned.apk" "$out/aligned.apk"
    Invoke-Checked "$buildTools/apksigner.bat" sign --ks $key --ks-key-alias captureprobe `
        --ks-pass env:X_KEYSTORE_PASSWORD --key-pass env:X_KEY_PASSWORD `
        --out "$out/overlay-touch-probe.apk" "$out/aligned.apk"
    Invoke-Checked "$buildTools/apksigner.bat" verify "$out/overlay-touch-probe.apk"
    Write-Output "$out/overlay-touch-probe.apk"
} finally {
    $env:JAVA_HOME = $previousJavaHome
}
