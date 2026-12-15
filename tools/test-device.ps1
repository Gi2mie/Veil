param(
    [Parameter(Mandatory)][string]$Adb,
    [Parameter(Mandatory)][string]$JavaBin,
    [Parameter(Mandatory)][string]$BuildTools,
    [Parameter(Mandatory)][string]$AndroidJar
)
$ErrorActionPreference = 'Stop'
$project = Split-Path $PSScriptRoot
$testId = 'veil-tests-' + [guid]::NewGuid().ToString('N')
$work = Join-Path $project ".build/$testId"
$remote = "/data/local/tmp/$testId.dex"
$classes = Join-Path $work 'classes'
$generated = Join-Path $work 'generated'
$main = Join-Path $project 'app/src/main'

function Invoke-DeviceTestStep([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with code $LASTEXITCODE" }
}

New-Item -ItemType Directory -Path $classes, $generated -Force | Out-Null
try {
    $aapt = Join-Path $BuildTools 'aapt2.exe'
    Invoke-DeviceTestStep $aapt @('compile', '--dir', "$main/res", '-o', "$work/res.zip")
    Invoke-DeviceTestStep $aapt @('link', '-I', $AndroidJar, '--manifest', "$main/AndroidManifest.xml",
        '--custom-package', 'net.torroutes', '--java', $generated, '-o', "$work/test.apk", "$work/res.zip")
    $sources = @(Get-ChildItem -Path "$main/java", "$project/app/src/test/java", $generated -Recurse -Filter '*.java' |
        ForEach-Object FullName)
    Invoke-DeviceTestStep "$JavaBin/javac.exe" (@('--release', '8', '-proc:none', '-encoding', 'UTF-8',
        '-classpath', $AndroidJar, '-d', $classes) + $sources)
    $compiled = @(Get-ChildItem -LiteralPath $classes -Filter '*.class' -Recurse | ForEach-Object FullName)
    Invoke-DeviceTestStep "$JavaBin/java.exe" (@('-cp', "$BuildTools/lib/d8.jar", 'com.android.tools.r8.D8',
        '--min-api', '29', '--lib', $AndroidJar, '--output', $work) + $compiled)
    Invoke-DeviceTestStep $Adb @('push', "$work/classes.dex", $remote)
    try {
        Invoke-DeviceTestStep $Adb @('shell', 'chmod', '444', $remote)
        Invoke-DeviceTestStep $Adb @('shell', "CLASSPATH=$remote", 'app_process', '/system/bin', 'net.torroutes.DeviceTests')
    } finally {
        & $Adb shell rm -f $remote
    }
} finally {
    $parent = (Resolve-Path -LiteralPath "$project/.build").Path
    if ((Resolve-Path -LiteralPath $work).Path -eq (Join-Path $parent $testId)) {
        Remove-Item -LiteralPath $work -Recurse -Force
    }
}
