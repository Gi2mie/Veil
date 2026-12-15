param([Parameter(Mandatory)][string]$Apk)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$apkFile = Get-Item -LiteralPath $Apk
$manifest = [xml](Get-Content -LiteralPath "$root/app/src/main/AndroidManifest.xml" -Raw)
$notes = (Get-Content -LiteralPath "$root/CHANGELOG.md" -Encoding utf8 -Raw).TrimEnd()
$version = $manifest.manifest.versionName
$build = $manifest.manifest.versionCode
if (-not $notes.StartsWith("# Veil $version") -or -not $notes.Contains("сборки $build.")) {
    throw 'Update CHANGELOG.md to match the version and build in AndroidManifest.xml'
}
$hash = (Get-FileHash -LiteralPath $apkFile.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
$filename = $apkFile.Name
$output = Join-Path $apkFile.DirectoryName 'Список изменений.md'
$notes + "`n`n## SHA-256 файла $filename`n`n" + $hash | Set-Content -LiteralPath $output -Encoding utf8
"$hash  $filename" | Set-Content -LiteralPath ($apkFile.FullName + '.sha256') -Encoding ascii
Write-Output $output
