$ErrorActionPreference = 'Stop'

$scriptRoot = $PSScriptRoot
Set-Location -LiteralPath $scriptRoot
$root = Split-Path -Parent $scriptRoot
$project = '.'
if ($env:ANDROID_SDK_ROOT) { $sdk = $env:ANDROID_SDK_ROOT }
elseif ($env:ANDROID_HOME) { $sdk = $env:ANDROID_HOME }
else { $sdk = 'D:\项目\A-工具\android-sdk-picora' }
if ($env:JAVA_HOME) { $javaHome = $env:JAVA_HOME } else { $javaHome = 'D:\项目\A-工具\jdk-21.0.3' }
$env:JAVA_HOME = $javaHome
$buildTools = Join-Path $sdk 'build-tools\36.0.0'
$androidJar = Join-Path $sdk 'platforms\android-36\android.jar'
$javac = Join-Path $javaHome 'bin\javac.exe'
$jar = Join-Path $javaHome 'bin\jar.exe'
$keytool = Join-Path $javaHome 'bin\keytool.exe'
$output = Join-Path $root 'build'
$classes = Join-Path $output 'classes'
$dexDir = Join-Path $output 'dex'
$stubs = Join-Path $output 'stubs'
$gen = Join-Path $output 'gen'
$stubsJar = Join-Path $output 'xposed-api-stubs.jar'
$aligned = Join-Path $output 'lyricpatch-aligned.apk'
$unsigned = Join-Path $output 'lyricpatch-unsigned.apk'
$signed = Join-Path $root 'dist\lyricpatch-0.2.11.apk'
$keystore = Join-Path $root 'app\signing\probe-debug.keystore'

Remove-Item -LiteralPath $classes, $dexDir, $gen -Recurse -Force -ErrorAction SilentlyContinue
Remove-Item -LiteralPath $stubs -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $classes, $dexDir, $stubs, $gen, (Split-Path -Parent $signed), (Split-Path -Parent $keystore) | Out-Null

& $javac `
    -encoding UTF-8 `
    -source 17 `
    -target 17 `
    -Xlint:-options `
    -classpath $androidJar `
    -d $stubs `
    (Get-ChildItem -LiteralPath (Join-Path $project 'src\stubs') -Recurse -Filter '*.java' |
        Select-Object -ExpandProperty FullName)
if ($LASTEXITCODE -ne 0) { throw "stub javac failed: $LASTEXITCODE" }

& $jar cf $stubsJar -C $stubs .

$aapt2 = Join-Path $buildTools 'aapt2.exe'

& $aapt2 compile `
    --dir (Join-Path $project 'res') `
    -o (Join-Path $output 'compiled.zip')
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed: $LASTEXITCODE" }

# Link resources before javac so the generated R.java can be compiled in.
& $aapt2 link `
    -I $androidJar `
    --manifest (Join-Path $project 'AndroidManifest.xml') `
    --rename-manifest-package dev.lyricpatch.probe `
    --min-sdk-version 28 `
    --target-sdk-version 36 `
  --version-code 13 `
  --version-name 0.2.11 `
    --auto-add-overlay `
    --java $gen `
    -A (Join-Path $project 'assets') `
    -R (Join-Path $output 'compiled.zip') `
    -o $unsigned
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed: $LASTEXITCODE" }

$stubRoot = (Resolve-Path -LiteralPath (Join-Path $project 'src\stubs')).Path
$sources = @(
    Get-ChildItem -LiteralPath (Join-Path $project 'src') -Recurse -Filter '*.java' |
        Where-Object { -not $_.FullName.StartsWith($stubRoot + [IO.Path]::DirectorySeparatorChar) } |
        Select-Object -ExpandProperty FullName
    Get-ChildItem -LiteralPath $gen -Recurse -Filter '*.java' |
        Select-Object -ExpandProperty FullName
)

& $javac `
    -encoding UTF-8 `
    -source 17 `
    -target 17 `
    -Xlint:-options `
    -classpath "$androidJar;$stubsJar" `
    -d $classes `
    $sources
if ($LASTEXITCODE -ne 0) { throw "module javac failed: $LASTEXITCODE" }

$moduleClasses = @(
    Get-ChildItem -LiteralPath (Join-Path $classes 'dev\lyricpatch\probe') -Recurse -Filter '*.class' |
        Select-Object -ExpandProperty FullName
)

& (Join-Path $buildTools 'd8.bat') `
    --release `
    --min-api 28 `
    --lib $androidJar `
    --lib $stubsJar `
    --output $dexDir `
    $moduleClasses
if ($LASTEXITCODE -ne 0) { throw "d8 failed: $LASTEXITCODE" }

& $jar uf $unsigned -C $dexDir classes.dex

& (Join-Path $buildTools 'zipalign.exe') -f -p 4 $unsigned $aligned

if (-not (Test-Path -LiteralPath $keystore)) {
    & $keytool -genkeypair `
        -keystore $keystore `
        -storepass lyricpatch `
        -keypass lyricpatch `
        -alias lyricpatch-probe `
        -keyalg RSA `
        -keysize 2048 `
        -validity 3650 `
        -dname 'CN=LyricPatch Probe, OU=Development, O=LyricPatch, C=CN' `
        -noprompt
}

& (Join-Path $buildTools 'apksigner.bat') sign `
    --ks $keystore `
    --ks-key-alias lyricpatch-probe `
    --ks-pass pass:lyricpatch `
    --key-pass pass:lyricpatch `
    --out $signed `
    $aligned

& (Join-Path $buildTools 'apksigner.bat') verify --verbose $signed
Get-FileHash -Algorithm SHA256 -LiteralPath $signed
