$ErrorActionPreference = 'Stop'
$res = Join-Path (Split-Path $PSScriptRoot) 'app/src/main/res'
$titles = [ordered]@{
    'values' = 'Traffic'
    'values-ru' = 'Трафик'
    'values-ja' = '通信量'
    'values-b+zh+Hans' = '流量'
}
$expected = @{}
foreach ($folder in $titles.Keys) {
    $strings = @{}
    foreach ($file in 'features.xml','recovery.xml','interface.xml') {
        $xml = [xml](Get-Content -LiteralPath "$res/$folder/$file" -Raw -Encoding utf8)
        foreach ($item in $xml.resources.string) {
            $key = [string]$item.name
            $value = $item.InnerText
            if ($strings.ContainsKey($key) -or [string]::IsNullOrWhiteSpace($value)) {
                throw "Duplicate or missing string in $folder/$file ($key)"
            }
            $strings[$key] = $value
            $argsList = ([regex]::Matches($value, '%\d+\$[ds]') | ForEach-Object Value | Sort-Object) -join ' '
            if ($folder -eq 'values') { $expected[$key] = $argsList }
            elseif (!$expected.ContainsKey($key) -or $expected[$key] -cne $argsList) {
                throw "Unexpected string or format arguments in $folder/$file ($key)"
            }
        }
    }
    if ($strings.usage_title -cne $titles[$folder] -or $strings.Count -ne $expected.Count) {
        throw "Check language or missing translations in $folder"
    }
    Write-Output "$folder OK ($($strings.Count))"
}
