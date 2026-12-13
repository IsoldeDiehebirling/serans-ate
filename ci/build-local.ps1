[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$ReleaseKeystore,
    [Parameter(Mandatory)][string]$XKeystore,
    [string]$PythonPath = 'python'
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
if (!$env:ANDROID_HOME -or !$env:JAVA_HOME) {
    throw 'Set ANDROID_HOME and JAVA_HOME to Android SDK and JDK 17 directories.'
}
foreach ($name in 'KEYSTORE_PASSWORD', 'KEY_PASSWORD', 'KEY_ALIAS',
        'X_KEYSTORE_PASSWORD', 'X_KEY_PASSWORD', 'X_KEY_ALIAS') {
    if (![Environment]::GetEnvironmentVariable($name)) {
        throw "Set $name in the build process."
    }
}
if ($env:KEY_ALIAS -cne 'serans' -or $env:X_KEY_ALIAS -cne 'captureprobe') {
    throw 'Expected KEY_ALIAS=serans and X_KEY_ALIAS=captureprobe.'
}

$buildTools = Join-Path $env:ANDROID_HOME 'build-tools/34.0.0'
$sdkTools = if ([Environment]::OSVersion.Platform -eq [PlatformID]::Win32NT) {
    @{ Signer = 'apksigner.bat'; Aapt = 'aapt2.exe' }
} else {
    @{ Signer = 'apksigner'; Aapt = 'aapt2' }
}
$signer = Join-Path $buildTools $sdkTools.Signer
$aapt = Join-Path $buildTools $sdkTools.Aapt
foreach ($path in @($signer, $aapt, $ReleaseKeystore, $XKeystore)) {
    if (!(Test-Path -LiteralPath $path -PathType Leaf)) { throw "Required file missing: $path" }
}

$variants = @(
    @{
        Name = 'serans-ate-x.apk'; Package = 'local.seransate.b1qa'; X = $true
        VersionCode = 96; VersionName = '0.20.46.22'
        Keystore = $XKeystore; Alias = $env:X_KEY_ALIAS
        StorePasswordVariable = 'X_KEYSTORE_PASSWORD'; KeyPasswordVariable = 'X_KEY_PASSWORD'
    },
    @{
        Name = 'serans-ate.apk'; Package = 'local.seransate'; X = $false
        VersionCode = 92; VersionName = '0.20.55.9'
        Keystore = $ReleaseKeystore; Alias = $env:KEY_ALIAS
        StorePasswordVariable = 'KEYSTORE_PASSWORD'; KeyPasswordVariable = 'KEY_PASSWORD'
    }
)

$builder = Join-Path $root 'build.ps1'
$previousStorePassword = $env:SERANS_STORE_PASS
$previousKeyPassword = $env:SERANS_KEY_PASS
try {
    foreach ($variant in $variants) {
        Write-Host "Building $($variant.Name) $($variant.VersionName) ($($variant.VersionCode))"
        $env:SERANS_STORE_PASS = [Environment]::GetEnvironmentVariable($variant.StorePasswordVariable)
        $env:SERANS_KEY_PASS = [Environment]::GetEnvironmentVariable($variant.KeyPasswordVariable)
        $arguments = @{
            X = $variant.X
            VersionCode = $variant.VersionCode
            VersionName = $variant.VersionName
            Keystore = $variant.Keystore
            KeystoreAlias = $variant.Alias
            PythonPath = $PythonPath
        }
        & $builder @arguments
    }
} finally {
    $env:SERANS_STORE_PASS = $previousStorePassword
    $env:SERANS_KEY_PASS = $previousKeyPassword
}

foreach ($variant in $variants) {
    $apk = Join-Path $root "build/$($variant.Name)"
    Write-Host "Verifying $($variant.Name)"
    & $signer verify --print-certs $apk
    if ($LASTEXITCODE -ne 0) { throw "Signature verification failed for $($variant.Name)." }
    $packageLine = & $aapt dump badging $apk | Where-Object { $_ -like 'package: *' }
    if ($LASTEXITCODE -ne 0) { throw "Could not read the manifest of $($variant.Name)." }
    $expected = "package: name='$($variant.Package)' versionCode='$($variant.VersionCode)' versionName='$($variant.VersionName)'"
    if (!$packageLine -or !$packageLine.StartsWith($expected)) {
        throw "Unexpected package or version in $($variant.Name)."
    }
    Write-Output $packageLine
}

$dist = (New-Item -ItemType Directory -Force -Path (Join-Path $root 'dist')).FullName
$manifest = Join-Path $dist 'SHA256SUMS.txt'
if (Test-Path -LiteralPath $manifest) { Remove-Item -LiteralPath $manifest -Force }
$hashes = foreach ($variant in $variants) {
    $destination = Join-Path $dist $variant.Name
    Copy-Item -LiteralPath (Join-Path $root "build/$($variant.Name)") -Destination $destination -Force
    $hash = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $($variant.Name)"
}
[IO.File]::WriteAllText($manifest, ($hashes -join "`n") + "`n", [Text.Encoding]::ASCII)
$hashes
Write-Output "Artifacts: $dist"
