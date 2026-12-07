param(
    [Parameter(Mandatory)][string]$BaselineApk,
    [Parameter(Mandatory)][string]$JavaBin,
    [Parameter(Mandatory)][string]$BuildTools,
    [Parameter(Mandatory)][string]$AndroidJar,
    [Parameter(Mandatory)][string]$Output,
    [string]$Keystore,
    [string]$KeystorePasswordFile,
    [switch]$SideBySide
)

$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
$baseline = (Resolve-Path -LiteralPath $BaselineApk).Path
$java = Join-Path (Resolve-Path -LiteralPath $JavaBin).Path 'java.exe'
$javac = Join-Path $JavaBin 'javac.exe'
$keytool = Join-Path $JavaBin 'keytool.exe'
$sdkTools = (Resolve-Path -LiteralPath $BuildTools).Path
$platform = (Resolve-Path -LiteralPath $AndroidJar).Path
$outputPath = [IO.Path]::GetFullPath($Output)
$verifiedBaseline = '1BA1C0EB03D7F2B52896BBD567BE6E522352EAC6998F9C83D1F84A9DCF1F2F33'
if ((Get-FileHash -LiteralPath $baseline -Algorithm SHA256).Hash -ne $verifiedBaseline) {
    throw 'Expected the original TorRoutes-0.6.apk for its native executables and packaged assets.'
}

function Invoke-BuildStep {
    param([string]$Executable, [string[]]$Arguments)
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Executable exited with code $LASTEXITCODE" }
}

$build = Join-Path $project '.build'
$work = Join-Path $build ([guid]::NewGuid().ToString('N'))
$generated = Join-Path $work 'generated'
$classes = Join-Path $work 'classes'
$dex = Join-Path $work 'dex'
New-Item -ItemType Directory -Force -Path $generated, $classes, $dex, (Split-Path $outputPath) | Out-Null

try {
    $app = Join-Path $project 'app/src/main'
    $manifest = Join-Path $app 'AndroidManifest.xml'
    if ($SideBySide) {
        $testManifest = (Get-Content -LiteralPath $manifest -Raw).Replace('package="net.torroutes.app"', 'package="net.torroutes.app.test"')
        $testManifest | Set-Content -LiteralPath (Join-Path $work 'AndroidManifest.xml') -Encoding utf8
        $manifest = Join-Path $work 'AndroidManifest.xml'
    }
    $resources = Join-Path $work 'resources.zip'
    $unsigned = Join-Path $work 'unsigned.apk'
    $aligned = Join-Path $work 'aligned.apk'
    Invoke-BuildStep (Join-Path $sdkTools 'aapt2.exe') @('compile', '--dir', (Join-Path $app 'res'), '-o', $resources)
    Invoke-BuildStep (Join-Path $sdkTools 'aapt2.exe') @('link', '-I', $platform, '--manifest', $manifest,
        '--custom-package', 'net.torroutes', '--java', $generated, '-o', $unsigned, $resources)

    $sources = @(Get-ChildItem -Path (Join-Path $app 'java'), $generated -Recurse -Filter '*.java' | ForEach-Object FullName)
    Invoke-BuildStep $javac (@('--release', '8', '-proc:none', '-encoding', 'UTF-8', '-classpath', $platform, '-d', $classes) + $sources)
    $classFiles = @(Get-ChildItem -LiteralPath $classes -Recurse -Filter '*.class' | ForEach-Object FullName)
    Invoke-BuildStep $java (@('-cp', (Join-Path $sdkTools 'lib/d8.jar'), 'com.android.tools.r8.D8',
        '--min-api', '29', '--lib', $platform, '--output', $dex) + $classFiles)

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $originalZip = [IO.Compression.ZipFile]::OpenRead($baseline)
    try {
        $apkZip = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
        try {
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, (Join-Path $dex 'classes.dex'), 'classes.dex') | Out-Null
            foreach ($entry in $originalZip.Entries) {
                if ($entry.Name -eq '' -or $entry.FullName -notmatch '^(lib/|assets/)') { continue }
                $inputStream = $entry.Open()
                try {
                    $targetStream = $apkZip.CreateEntry($entry.FullName).Open()
                    try { $inputStream.CopyTo($targetStream) } finally { $targetStream.Dispose() }
                } finally { $inputStream.Dispose() }
            }
        } finally { $apkZip.Dispose() }
    } finally { $originalZip.Dispose() }

    Invoke-BuildStep (Join-Path $sdkTools 'zipalign.exe') @('-f', '-P', '16', '4', $unsigned, $aligned)
    $password = 'pass:android'
    if ($KeystorePasswordFile) { $password = 'file:' + (Resolve-Path -LiteralPath $KeystorePasswordFile).Path }
    if ($Keystore) {
        $Keystore = (Resolve-Path -LiteralPath $Keystore).Path
    } elseif ($SideBySide) {
        $Keystore = Join-Path $build 'debug.keystore'
        if (-not (Test-Path -LiteralPath $Keystore)) {
            Invoke-BuildStep $keytool @('-genkeypair', '-keystore', $Keystore, '-storepass', 'android', '-keypass', 'android',
                '-alias', 'androiddebugkey', '-dname', 'CN=Tor Routes Test', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '3650')
        }
    } else {
        throw 'An upgrade requires the original signing keystore. For a parallel installation use -SideBySide.'
    }
    $signer = Join-Path $sdkTools 'lib/apksigner.jar'
    Invoke-BuildStep $java @('-jar', $signer, 'sign', '--ks', $Keystore, '--ks-key-alias', 'androiddebugkey',
        '--ks-pass', $password, '--v4-signing-enabled', 'false', '--out', $outputPath, $aligned)
    Invoke-BuildStep $java @('-jar', $signer, 'verify', '--verbose', $outputPath)
} finally {
    $resolvedWork = (Resolve-Path -LiteralPath $work).Path
    $resolvedBuild = (Resolve-Path -LiteralPath $build).Path + [IO.Path]::DirectorySeparatorChar
    if (-not $resolvedWork.StartsWith($resolvedBuild, [StringComparison]::OrdinalIgnoreCase)) {
        throw "Unexpected temporary directory $resolvedWork"
    }
    Remove-Item -LiteralPath $resolvedWork -Recurse -Force
}
