param(
    [Parameter(Mandatory)][string]$BaselineApk,
    [Parameter(Mandatory)][string]$JavaBin,
    [Parameter(Mandatory)][string]$BuildTools,
    [Parameter(Mandatory)][string]$AndroidJar,
    [Parameter(Mandatory)][string]$AndroidNdk,
    [Parameter(Mandatory)][string]$GoExe,
    [Parameter(Mandatory)][string]$TorAar,
    [Parameter(Mandatory)][string]$Output,
    [string]$Keystore,
    [string]$KeystorePasswordFile,
    [switch]$SideBySide
)

$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
& "$PSScriptRoot/check-locales.ps1"
$baseline = (Resolve-Path -LiteralPath $BaselineApk).Path
$java = Join-Path (Resolve-Path -LiteralPath $JavaBin).Path 'java.exe'
$javac = Join-Path $JavaBin 'javac.exe'
$keytool = Join-Path $JavaBin 'keytool.exe'
$sdkTools = (Resolve-Path -LiteralPath $BuildTools).Path
$platform = (Resolve-Path -LiteralPath $AndroidJar).Path
$go = (Resolve-Path -LiteralPath $GoExe).Path
$clang = Join-Path (Resolve-Path -LiteralPath $AndroidNdk).Path 'toolchains/llvm/prebuilt/windows-x86_64/bin/clang.exe'
if (-not (Test-Path -LiteralPath $clang -PathType Leaf)) {
    throw 'Android NDK clang for Windows is missing.'
}
$torArchive = (Resolve-Path -LiteralPath $TorAar).Path
$verifiedTor = '74d007c4ed6b5ff4fdadf3e2c3113fe7d7b4026717e633230cd8936a141a9ac3'
if ((Get-FileHash -LiteralPath $torArchive -Algorithm SHA256).Hash -ne $verifiedTor) {
    throw 'Expected the pinned Tor Android 0.4.9.17.1 AAR.'
}
$outputPath = [IO.Path]::GetFullPath($Output)
$verifiedBaselines = @(
    '1BA1C0EB03D7F2B52896BBD567BE6E522352EAC6998F9C83D1F84A9DCF1F2F33'
    '60B87A02BEA4919B07E15DA11FA037F1FA4B538FB754A15BBFAE6D8BDD117C76'
    '850D780CAECBE18A3040D6DF69D2907C86E66C5E34EBDA78833AEA16F67A6D58'
)
if ((Get-FileHash -LiteralPath $baseline -Algorithm SHA256).Hash -notin $verifiedBaselines) {
    throw 'Expected TorRoutes-0.6.apk, Veil-1.2.1-Test.apk or Veil-1.2.3.apk.'
}

function Invoke-BuildStep {
    param([string]$Executable, [string[]]$Arguments)
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Executable exited with code $LASTEXITCODE" }
}

function Invoke-NativeBuild {
    param([string]$Directory, [hashtable]$Variables, [string[]]$Arguments)
    $saved = @{}
    Push-Location -LiteralPath $Directory
    try {
        foreach ($name in $Variables.Keys) {
            $saved[$name] = [Environment]::GetEnvironmentVariable($name)
            [Environment]::SetEnvironmentVariable($name, $Variables[$name])
        }
        Invoke-BuildStep $go (@('build', '-buildvcs=false', '-buildmode=pie', '-trimpath') + $Arguments)
    } finally {
        foreach ($name in $saved.Keys) {
            [Environment]::SetEnvironmentVariable($name, $saved[$name])
        }
        Pop-Location
    }
}

function Copy-ApkEntry {
    param($Entry, $Archive, [string]$Name)
    $source = $Entry.Open()
    try {
        $destination = $Archive.CreateEntry($Name).Open()
        try { $source.CopyTo($destination) } finally { $destination.Dispose() }
    } finally { $source.Dispose() }
}

$build = Join-Path $project '.build'
$work = Join-Path $build ([guid]::NewGuid().ToString('N'))
$generated = Join-Path $work 'generated'
$classes = Join-Path $work 'classes'
$dex = Join-Path $work 'dex'
$native = Join-Path $work 'native'
New-Item -ItemType Directory -Force -Path $generated, $classes, $dex, $native, (Split-Path $outputPath) | Out-Null

try {
    $app = Join-Path $project 'app/src/main'
    $notices = Join-Path $work 'notices'
    Invoke-BuildStep $java @('-Dfile.encoding=UTF-8', (Join-Path $project 'tools/PrepareNotices.java'), $project, $notices)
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

    $goCache = @{
        GOCACHE = Join-Path $build 'go-cache'
        GOMODCACHE = Join-Path $build 'go-mod'
        GOTOOLCHAIN = 'local'
    }
    $arm = $goCache + @{
        GOOS = 'android'; GOARCH = 'arm'; GOARM = '7'; CGO_ENABLED = '1'
        CC = '"' + $clang + '" --target=armv7a-linux-androideabi29'
    }
    $arm64 = $goCache + @{ GOOS = 'android'; GOARCH = 'arm64'; CGO_ENABLED = '0' }
    $intel = $goCache + @{ GOOS = 'linux'; GOARCH = 'amd64'; CGO_ENABLED = '0' }
    $armPacket = Join-Path $native 'arm-packet.so'
    $arm64Packet = Join-Path $native 'arm64-packet.so'
    $armTransport = Join-Path $native 'arm-lyrebird.so'
    $intelPacket = Join-Path $native 'x64-packet.so'
    Invoke-NativeBuild (Join-Path $project 'native') $arm @('-ldflags', '-s -w', '-o', $armPacket, '.')
    Invoke-NativeBuild (Join-Path $project 'native') $arm64 @('-ldflags', '-s -w', '-o', $arm64Packet, '.')
    Invoke-NativeBuild (Join-Path $project 'transport') $arm @('-mod=vendor', '-ldflags',
        '-s -w -checklinkname=0 -X main.lyrebirdVersion=0332f937b740 -extldflags=-Wl,-z,max-page-size=16384',
        '-o', $armTransport, './cmd/lyrebird')
    Invoke-NativeBuild (Join-Path $project 'native') $intel @('-ldflags',
        '-s -w -I /system/bin/linker64 -R 16384', '-o', $intelPacket, '.')

    $replacements = @{
        'lib/armeabi-v7a/libpacket.so' = $armPacket
        'lib/armeabi-v7a/liblyrebird.so' = $armTransport
        'lib/arm64-v8a/libpacket.so' = $arm64Packet
        'lib/x86_64/libpacket.so' = $intelPacket
    }
    $armTor = 'lib/armeabi-v7a/libtor.so'
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $originalZip = [IO.Compression.ZipFile]::OpenRead($baseline)
    try {
        $apkZip = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
        try {
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, (Join-Path $dex 'classes.dex'), 'classes.dex') | Out-Null
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, (Join-Path $project 'CHANGELOG.md'), 'assets/CHANGELOG.md') | Out-Null
            foreach ($notice in Get-ChildItem -LiteralPath $notices -File) {
                [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, $notice.FullName, ('assets/notices/' + $notice.Name)) | Out-Null
            }
            foreach ($entry in $originalZip.Entries) {
                if ($entry.FullName -eq 'assets/CHANGELOG.md' -or $entry.FullName.StartsWith('assets/notices/')) { continue }
                if ($entry.Name -eq '' -or $entry.FullName -notmatch '^(lib/|assets/)') { continue }
                if ($replacements.ContainsKey($entry.FullName) -or $entry.FullName -eq $armTor) { continue }
                Copy-ApkEntry $entry $apkZip $entry.FullName
            }
            foreach ($name in $replacements.Keys) {
                [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkZip, $replacements[$name], $name) | Out-Null
            }
            $torZip = [IO.Compression.ZipFile]::OpenRead($torArchive)
            try {
                $entry = $torZip.GetEntry('jni/armeabi-v7a/libtor.so')
                if ($null -eq $entry) { throw 'The pinned Tor AAR is missing its ARMv7 binary.' }
                Copy-ApkEntry $entry $apkZip $armTor
            } finally { $torZip.Dispose() }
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
