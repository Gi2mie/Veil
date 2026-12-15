param(
    [Parameter(Mandatory)][string]$JavaBin,
    [Parameter(Mandatory)][string]$BuildTools,
    [Parameter(Mandatory)][string]$AndroidJar,
    [Parameter(Mandatory)][string]$Keystore,
    [Parameter(Mandatory)][string]$KeystorePasswordFile,
    [Parameter(Mandatory)][string]$Output
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
$main = Join-Path $project 'app/src/main'
$test = Join-Path $project 'app/src/androidTest'
$name = 'probe-' + [guid]::NewGuid().ToString('N')
$work = Join-Path $project ".build/$name"
$aapt = "$BuildTools/aapt2.exe"
$signer = "$BuildTools/lib/apksigner.jar"
function Invoke-ProbeBuild([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program exited with $LASTEXITCODE" }
}
New-Item -ItemType Directory -Force -Path "$work/gen", "$work/main", "$work/test", "$work/dex" | Out-Null
try {
    Invoke-ProbeBuild $aapt @('compile', '--dir', "$main/res", '-o', "$work/res.zip")
    Invoke-ProbeBuild $aapt @('link', '-I', $AndroidJar, '--manifest', "$main/AndroidManifest.xml",
        '--custom-package', 'net.torroutes', '--java', "$work/gen", '-o', "$work/resources.apk", "$work/res.zip")
    $args8 = @('--release', '8', '-proc:none', '-encoding', 'UTF-8')
    $sources = @(Get-ChildItem -Path "$main/java", "$work/gen" -Recurse -Filter '*.java' | ForEach-Object FullName)
    Invoke-ProbeBuild "$JavaBin/javac.exe" ($args8 + @('-classpath', $AndroidJar, '-d', "$work/main") + $sources)
    $tests = @(Get-ChildItem -Path "$test/java" -Recurse -Filter '*.java' | ForEach-Object FullName)
    Invoke-ProbeBuild "$JavaBin/javac.exe" ($args8 + @('-classpath', "$AndroidJar;$work/main", '-d', "$work/test") + $tests)
    $compiled = @(Get-ChildItem -LiteralPath "$work/test" -Filter '*.class' -Recurse | ForEach-Object FullName)
    Invoke-ProbeBuild "$JavaBin/java.exe" (@('-cp', "$BuildTools/lib/d8.jar", 'com.android.tools.r8.D8',
        '--min-api', '29', '--lib', $AndroidJar, '--classpath', "$work/main", '--output', "$work/dex") + $compiled)
    Invoke-ProbeBuild $aapt @('link', '-I', $AndroidJar, '--manifest', "$test/AndroidManifest.xml", '-o', "$work/test.apk")
    $zip = [IO.Compression.ZipFile]::Open("$work/test.apk", [IO.Compression.ZipArchiveMode]::Update)
    try {
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$work/dex/classes.dex", 'classes.dex') | Out-Null
    } finally { $zip.Dispose() }
    Invoke-ProbeBuild "$BuildTools/zipalign.exe" @('-f', '4', "$work/test.apk", "$work/aligned.apk")
    Invoke-ProbeBuild "$JavaBin/java.exe" @('-jar', $signer, 'sign', '--ks', $Keystore,
        '--ks-pass', "file:$KeystorePasswordFile", '--ks-key-alias', 'androiddebugkey',
        '--v4-signing-enabled', 'false', '--out', $Output, "$work/aligned.apk")
    Invoke-ProbeBuild "$JavaBin/java.exe" @('-jar', $signer, 'verify', $Output)
} finally {
    $parent = (Resolve-Path -LiteralPath "$project/.build").Path
    if ((Resolve-Path -LiteralPath $work).Path -eq (Join-Path $parent $name)) {
        Remove-Item -LiteralPath $work -Recurse -Force
    }
}
