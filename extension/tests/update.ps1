# npm run build 뒤 Windows PowerShell 5.1에서 실행한다.
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$dist = (Resolve-Path "$PSScriptRoot/../dist").Path
$work = Join-Path (Split-Path $dist) ("한글 시험 " + [guid]::NewGuid())
$dir = Join-Path $work "확장 폴더"
$zip = Join-Path $work "release.zip"
$scriptPath = Join-Path $dir "update.ps1"
$manifest = Join-Path $dir "manifest.json"
$env:TEMP = $work
$env:TMP = $work
$mock = {
    function Get-Page($page) {
        $zip = Join-Path $env:TEMP "release.zip"
        $asset = @{
            name = "Dudu-PC-Manager-0.6.29.zip"
            size = (Get-Item $zip).Length
            digest = "sha256:$((Get-FileHash $zip).Hash)"
        }
        if ($env:CASE -eq "hash") { $asset.digest = "sha256:" + ("0" * 64) }
        if ($env:CASE -eq "missing") { $asset.digest = $null }
        if ($env:CASE -eq "size") { $asset.size++ }
        return @(
            @{tag_name="pc-manager-v0.6.9"},
            @{tag_name="pc-manager-v1.0.0"; draft=$true},
            @{tag_name="pc-manager-v2.0.0"; prerelease=$true},
            @{tag_name="hunt-v3.0.0"},
            @{tag_name="pc-manager-v0.6.29"; assets=@($asset)}
        )
    }
    function Get-Package($version, $target) {
        [IO.File]::Copy((Join-Path $env:TEMP "release.zip"), $target)
    }
}

function Test-Update($case, $expected, $version = "0.6.28") {
    $env:CASE = $case
    Copy-Item "$dist/*" $dir -Recurse -Force
    $body = [IO.File]::ReadAllText("$dist/update.ps1")
    $body = $body.Substring(0, $body.IndexOf("function Get-Page")) + $mock.ToString() +
        [Environment]::NewLine + $body.Substring($body.IndexOf("function Expand-Package"))
    [IO.File]::WriteAllText($scriptPath, $body, [Text.Encoding]::UTF8)
    $json = [IO.File]::ReadAllText("$package/manifest.json").Replace("0.6.29", $version)
    if ($case -eq "other") { $json = $json.Replace("두두 PC 매니저", "다른 확장") }
    [IO.File]::WriteAllText($manifest, $json)
    [IO.File]::WriteAllText("$dir/background.js", "old")
    [IO.File]::WriteAllText("$dir/reader/tpl/개인.txt", "keep")
    try {
        if ($case -eq "rollback") {
            $lock = [IO.File]::Open("$dir/panel.js", "Open", "Read", "Read")
        }
        if ($case -eq "cmd") {
            Push-Location -LiteralPath $dir
            try { $out = " " | & cmd.exe /d /c .\update.cmd } finally { Pop-Location }
        } else {
            $out = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $scriptPath
        }
        if (($out -join " ") -notmatch $expected) { throw "$case $out" }
    } finally {
        if ($lock) { $lock.Dispose() }
    }
    if ([IO.File]::ReadAllText("$dir/reader/tpl/개인.txt") -ne "keep") { throw "사용자 파일" }
    if ($case -in @("success", "cmd")) {
        if ([IO.File]::ReadAllText("$dir.dudu-backup/background.js") -ne "old" -or
            (Get-FileHash $scriptPath).Hash -ne (Get-FileHash "$dist/update.ps1").Hash -or
            (Get-FileHash $manifest).Hash -ne (Get-FileHash "$package/manifest.json").Hash) { throw "백업 또는 교체" }
    } elseif ([IO.File]::ReadAllText("$dir/background.js") -ne "old" -or
        [IO.File]::ReadAllText($manifest) -ne $json) { throw "원본 변경" }
    Write-Host "[통과] $case"
}

try {
    [void][IO.Directory]::CreateDirectory($dir)
    $package = Join-Path $work "package"
    Copy-Item $dist $package -Recurse
    $release = [IO.File]::ReadAllText("$package/manifest.json") | ConvertFrom-Json
    $release.version = "0.6.29"
    [IO.File]::WriteAllText("$package/manifest.json", ($release | ConvertTo-Json -Depth 10))
    [IO.Compression.ZipFile]::CreateFromDirectory($package, $zip)
    Test-Update other "이름이나 버전"
    Test-Update latest "이미 최신" "0.6.29"
    Test-Update newer "이미 최신" "0.7.0"
    Test-Update hash "검증 값"
    Test-Update missing "검증 정보"
    Test-Update size "검증 값"
    Test-Update rollback "기존 버전을 유지"
    Test-Update success "업데이트 완료"
    Test-Update cmd "업데이트 완료"
    [IO.File]::WriteAllText("$dir.dudu-backup/개인.txt", "keep")
    Test-Update backup "다른 파일"
    $archive = [IO.Compression.ZipFile]::Open($zip, "Update")
    $archive.GetEntry("panel.js").Delete()
    $archive.Dispose()
    Test-Update incomplete "파일이 부족"
    $archive = [IO.Compression.ZipFile]::Open($zip, "Update")
    [void]$archive.CreateEntry("../outside")
    $archive.Dispose()
    Test-Update path "허용되지 않은"
} finally {
    if ([IO.Directory]::Exists($work)) { [IO.Directory]::Delete($work, $true) }
}
