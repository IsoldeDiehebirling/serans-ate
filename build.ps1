# Run with JDK 17, Android SDK Platform 34, Build Tools 34.0.0 and Python 3.
# Supply the release keystore for an official APK or a disposable test key with -Ci.
[CmdletBinding()]
param(
    [string]$AndroidSdk = $env:ANDROID_HOME,
    [string]$JdkPath = $env:JAVA_HOME,
    [string]$PythonPath = 'python',
    [string]$Keystore,
    [ValidateNotNullOrEmpty()][string]$KeystoreAlias = 'serans',
    [ValidateRange(1, 2100000000)][int]$VersionCode,
    [ValidateNotNullOrEmpty()][string]$VersionName,
    [switch]$Ci,
    [switch]$X
)

$ErrorActionPreference = 'Stop'
$manifestFile = Join-Path $PSScriptRoot 'AndroidManifest.xml'
$resourceRoot = Join-Path $PSScriptRoot 'res'
[xml]$manifest = Get-Content -LiteralPath $manifestFile -Raw
$packageName = $manifest.DocumentElement.GetAttribute('package')
$releasePackage = 'local.seransate'
$ciPackage = 'local.seransate.ci'
$xPackage = 'local.seransate.b1qa'
if ($Ci -and $X) {
    throw 'Choose either -Ci or -X, not both.'
}
if (($Ci -or $X) -and $packageName -ne $releasePackage) {
    throw 'Variant builds must start from the official SERANS-ATE manifest package.'
}
$isWindowsHost = [Environment]::OSVersion.Platform -eq [PlatformID]::Win32NT
$exeExtension = if ($isWindowsHost) { '.exe' } else { '' }
$scriptExtension = if ($isWindowsHost) { '.bat' } else { '' }
$releaseCertificateSha256 = '8e3aba822c14bf28f2786aaeb60ace233071a59763ba68ee1ed3fca4d774f027'
$xCertificateSha256 = '7483ea76712ad316812220b969ce16ebbd17009298ae3951a94b9e346dcefa09'
if (!$AndroidSdk) { $AndroidSdk = $env:ANDROID_SDK_ROOT }
if (!$AndroidSdk -and $isWindowsHost) { $AndroidSdk = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
if (!$AndroidSdk) { throw 'Specify -AndroidSdk or set ANDROID_HOME to the Android SDK directory.' }
$AndroidSdk = (Resolve-Path -LiteralPath $AndroidSdk).Path
$buildTools = Join-Path $AndroidSdk 'build-tools/34.0.0'
$androidJar = Join-Path $AndroidSdk 'platforms/android-34/android.jar'
if (!(Test-Path -LiteralPath $buildTools)) { $buildTools = Join-Path $AndroidSdk 'android-14' }
if (!(Test-Path -LiteralPath $androidJar)) { $androidJar = Join-Path $AndroidSdk 'android-34-ext12/android.jar' }
if (!$JdkPath) {
    $JdkPath = Get-ChildItem -LiteralPath $AndroidSdk -Directory -Filter 'jdk-17*' |
        Select-Object -First 1 -ExpandProperty FullName
}
if (!$JdkPath) { throw 'Specify -JdkPath or set JAVA_HOME to your JDK 17 directory.' }
$JdkPath = (Resolve-Path -LiteralPath $JdkPath).Path
$javac = Join-Path $JdkPath "bin/javac$exeExtension"
$jar = Join-Path $JdkPath "bin/jar$exeExtension"
$aapt2 = Join-Path $buildTools "aapt2$exeExtension"
$d8 = Join-Path $buildTools "d8$scriptExtension"
$zipalign = Join-Path $buildTools "zipalign$exeExtension"
$apksigner = Join-Path $buildTools "apksigner$scriptExtension"
foreach ($file in @($androidJar, $javac, $jar, $aapt2, $d8, $zipalign, $apksigner)) {
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Build tool or SDK file missing: $file" }
}

function Invoke-BuildTool($tool) {
    & $tool @args
    if ($LASTEXITCODE -ne 0) { throw "$(Split-Path -Leaf $tool) failed (exit $LASTEXITCODE)." }
}

if (!$Keystore) { throw 'Specify -Keystore with the signing key for this build.' }
if (!(Test-Path -LiteralPath $Keystore -PathType Leaf)) { throw "Signing keystore missing: $Keystore" }
$Keystore = (Resolve-Path -LiteralPath $Keystore).Path
if (!$env:SERANS_STORE_PASS) {
    throw 'Set SERANS_STORE_PASS in this build process.'
}
$keyPassOptions = @()
if ($env:SERANS_KEY_PASS) {
    $keyPassOptions = @('--key-pass', 'env:SERANS_KEY_PASS')
}

$output = (New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'build')).FullName
$stage = (New-Item -ItemType Directory -Path (Join-Path $output ([Guid]::NewGuid().ToString('N')))).FullName
$dependencyRoot = Join-Path $PSScriptRoot 'dependencies'
$jars = @(Get-ChildItem -LiteralPath $dependencyRoot -Recurse -File -Filter '*.jar' |
    Sort-Object FullName | Select-Object -ExpandProperty FullName)
$nativeLibraries = Join-Path $dependencyRoot 'wireless/lib'
if (!$jars.Count -or !(Test-Path -LiteralPath $nativeLibraries -PathType Container)) {
    throw 'Missing bundled wireless debugging or Shizuku dependencies.'
}
$classpath = (@($androidJar) + $jars) -join [IO.Path]::PathSeparator
$previousJavaHome = $env:JAVA_HOME
try {
    $env:JAVA_HOME = $JdkPath
    $variantPackage = if ($Ci) { $ciPackage } elseif ($X) { $xPackage } else { $null }
    if ($variantPackage) {
        $androidNamespace = 'http://schemas.android.com/apk/res/android'
        $manifest.DocumentElement.SetAttribute('package', $variantPackage)
        $application = $manifest.SelectSingleNode('/manifest/application')
        if ($Ci) {
            [void]$application.SetAttribute('debuggable', $androidNamespace, 'true')
            [void]$application.SetAttribute('label', $androidNamespace, 'Serans-ATE CI')
        }
        if ($X) {
            [void]$application.SetAttribute('label', $androidNamespace, 'serans-ate X')
        }
        $components = $manifest.SelectNodes('/manifest/instrumentation | /manifest/application/*')
        foreach ($component in $components) {
            if ($component.LocalName -in @('activity', 'activity-alias', 'service', 'receiver', 'provider', 'instrumentation')) {
                $classAttributes = @('name')
                if ($component.LocalName -eq 'activity-alias') { $classAttributes += 'targetActivity' }
                foreach ($attribute in $classAttributes) {
                    $className = $component.GetAttribute($attribute, $androidNamespace)
                    if ($className.StartsWith('.')) {
                        [void]$component.SetAttribute($attribute, $androidNamespace, "$releasePackage$className")
                    } elseif ($className -and !$className.Contains('.')) {
                        [void]$component.SetAttribute($attribute, $androidNamespace, "$releasePackage.$className")
                    }
                }
            }
            if ($component.LocalName -eq 'provider') {
                $authorities = $component.GetAttribute('authorities', $androidNamespace).Split(';')
                $variantAuthorities = foreach ($authority in $authorities) {
                    if (!$authority.StartsWith("$releasePackage.")) { throw "Unknown provider authority: $authority" }
                    $variantPackage + $authority.Substring($releasePackage.Length)
                }
                [void]$component.SetAttribute('authorities', $androidNamespace, ($variantAuthorities -join ';'))
            }
            $taskAffinity = $component.GetAttribute('taskAffinity', $androidNamespace)
            if ($taskAffinity -eq $releasePackage -or $taskAffinity.StartsWith("$releasePackage.")) {
                [void]$component.SetAttribute('taskAffinity', $androidNamespace,
                    ($variantPackage + $taskAffinity.Substring($releasePackage.Length)))
            }
            if ($component.LocalName -eq 'instrumentation') {
                [void]$component.SetAttribute('targetPackage', $androidNamespace, $variantPackage)
            }
        }
        $manifestFile = Join-Path $stage 'AndroidManifest.xml'
        $manifest.Save($manifestFile)

        $ciResources = Join-Path $stage 'res'
        Copy-Item -LiteralPath $resourceRoot -Destination $ciResources -Recurse
        $resourceRoot = $ciResources
        $shortcutFile = Join-Path $resourceRoot 'xml/shortcuts.xml'
        [xml]$shortcuts = Get-Content -LiteralPath $shortcutFile -Raw
        foreach ($intent in $shortcuts.SelectNodes('//intent')) {
            if ($intent.GetAttribute('targetPackage', $androidNamespace) -eq $releasePackage) {
                [void]$intent.SetAttribute('targetPackage', $androidNamespace, $variantPackage)
            }
        }
        $shortcuts.Save($shortcutFile)
    }

    $classes = (New-Item -ItemType Directory -Path "$stage/classes").FullName
    $dex = (New-Item -ItemType Directory -Path "$stage/dex").FullName
    $generated = (New-Item -ItemType Directory -Path "$stage/generated").FullName
    Invoke-BuildTool $aapt2 compile --dir $resourceRoot -o "$stage/resources.zip"
    $unsigned = "$stage/unsigned.apk"
    $versionOptions = @()
    if ($PSBoundParameters.ContainsKey('VersionCode')) {
        $versionOptions += @('--version-code', $VersionCode)
    }
    if ($PSBoundParameters.ContainsKey('VersionName')) {
        $versionOptions += @('--version-name', $VersionName)
    }
    if ($versionOptions.Count) { $versionOptions += '--replace-version' }
    $policyAssets = Join-Path $stage 'policy-assets'
    $policyWeb = (New-Item -ItemType Directory -Path (Join-Path $policyAssets 'web') -Force).FullName
    $policyText = [IO.File]::ReadAllText("$PSScriptRoot/RESPONSIBLE_USE.md")
    $policySections = [regex]::Split($policyText, '(?m)^## (?:\u7b80\u4f53\u4e2d\u6587|English)[^\S\r\n]*\r?$')
    if ($policySections.Count -ne 3) { throw 'Responsible use document must contain Chinese and English sections.' }
    $policyJson = [ordered]@{ 'zh-CN' = $policySections[1].Trim(); en = $policySections[2].Trim() } | ConvertTo-Json -Compress
    [IO.File]::WriteAllText((Join-Path $policyWeb 'responsible-use.js'), "window.SeransResponsibleUse = $policyJson;", [Text.UTF8Encoding]::new($false))
    Invoke-BuildTool $aapt2 link -I $androidJar --manifest $manifestFile `
        -o $unsigned "$stage/resources.zip" -A "$PSScriptRoot/assets" -A $policyAssets `
        --java $generated --custom-package local.seransate @versionOptions
    $sources = @(Get-ChildItem -LiteralPath "$PSScriptRoot/src",$generated -Recurse -File -Filter '*.java' |
        Sort-Object FullName | Select-Object -ExpandProperty FullName)
    Invoke-BuildTool $javac -encoding UTF-8 --release 8 -cp $classpath -d $classes @sources
    Invoke-BuildTool $jar cf "$stage/classes.jar" -C $classes .
    Invoke-BuildTool $d8 --lib $androidJar --min-api 31 --output $dex "$stage/classes.jar" @jars
    foreach ($file in Get-ChildItem -LiteralPath $dex -File -Filter '*.dex') {
        Invoke-BuildTool $jar uf $unsigned -C $dex $file.Name
    }
    Invoke-BuildTool $jar uf $unsigned -C (Split-Path -Parent $nativeLibraries) lib
    # AAPT2 on Windows can put backslashes in nested asset paths.
    Invoke-BuildTool $PythonPath "$PSScriptRoot/fixzip.py" $unsigned
    $aligned = "$stage/aligned.apk"
    Invoke-BuildTool $zipalign -p -f 4 $unsigned $aligned
    $signed = "$stage/serans-ate.apk"
    Invoke-BuildTool $apksigner sign --ks $Keystore --ks-key-alias $KeystoreAlias `
        --ks-pass env:SERANS_STORE_PASS @keyPassOptions --out $signed $aligned
    $verification = @(Invoke-BuildTool $apksigner verify --print-certs $signed)
    $fingerprints = @($verification | ForEach-Object {
        if ($_ -match '^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})$') {
            $Matches[1].ToLowerInvariant()
        }
    })
    if ($Ci) {
        if ($fingerprints.Count -lt 1) {
            throw 'CI APK is not signed.'
        }
    } elseif ($X) {
        if ($fingerprints.Count -ne 1 -or $fingerprints[0] -ne $xCertificateSha256) {
            throw 'X test signing certificate mismatch. Use probe.jks (CN=Local Capture Probe).'
        }
    } elseif ($packageName -eq $releasePackage) {
        if ($fingerprints.Count -ne 1 -or $fingerprints[0] -ne $releaseCertificateSha256) {
            throw 'Release signing certificate mismatch. Use the existing SERANS-ATE release keystore.'
        }
    }
    $apkName = if ($Ci) { 'serans-ate-ci.apk' } elseif ($X) { 'serans-ate-x.apk' } else { 'serans-ate.apk' }
    $apk = Join-Path $output $apkName
    Move-Item -LiteralPath $signed -Destination $apk -Force
    Write-Output $apk
} finally {
    $env:JAVA_HOME = $previousJavaHome
    $resolvedStage = (Resolve-Path -LiteralPath $stage).Path
    if ((Split-Path -Parent $resolvedStage) -eq $output) {
        Remove-Item -LiteralPath $resolvedStage -Recurse -Force
    }
}
