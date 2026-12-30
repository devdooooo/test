# npm run build 뒤 Windows PowerShell 5.1에서 실행한다.
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$dist = (Resolve-Path "$PSScriptRoot/../dist").Path
# UPDATE_TEST_ROOT를 원드라이브 안의 폴더로 주면 그 안에서 시험한다.
$base = if ($env:UPDATE_TEST_ROOT) { $env:UPDATE_TEST_ROOT } else { Split-Path $dist }
$work = Join-Path $base ("한글 시험 " + [guid]::NewGuid())
$dir = Join-Path $work "확장 폴더"
$zip = Join-Path $work "release.zip"
$scriptPath = Join-Path $dir "update.ps1"
$manifest = Join-Path $dir "manifest.json"
$env:RELEASE = "0.6.29"
$env:TEMP = $work
$env:TMP = $work
$mock = {
    function Get-Page($page) {
        $zip = Join-Path $env:TEMP "release.zip"
        $asset = @{
            name = "Dudu-PC-Manager-$env:RELEASE.zip"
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
            @{tag_name="pc-manager-v$env:RELEASE"; assets=@($asset)}
        )
    }
    function Get-Package($version, $target) {
        [IO.File]::Copy((Join-Path $env:TEMP "release.zip"), $target)
    }
}

function New-Release($version) {
    $env:RELEASE = $version
    $release.version = $version
    [IO.File]::WriteAllText("$package/manifest.json", ($release | ConvertTo-Json -Depth 10))
    $names = @(Get-ChildItem $package -Recurse -File | ForEach-Object {
        $_.FullName.Substring($package.Length + 1).Replace("\", "/")
    })
    $list = ($names | ForEach-Object { "    '$_'" }) -join ("," + [Environment]::NewLine)
    $start = $template.IndexOf('$files = @(')
    $end = $template.IndexOf('$core =')
    $body = $template.Substring(0, $start) + '$files = @(' + [Environment]::NewLine +
        $list + [Environment]::NewLine + ")" + [Environment]::NewLine + $template.Substring($end)
    [IO.File]::WriteAllText("$package/update.ps1", $body, [Text.Encoding]::UTF8)
    [IO.File]::Delete($zip)
    $archive = [IO.Compression.ZipFile]::Open($zip, "Create")
    try {
        # 새 파일을 먼저 설치하고 마지막 파일에서 잠금 실패를 일으킨다.
        foreach ($name in (@($names | Where-Object { $_ -ne "manifest.json" }) + "manifest.json")) {
            [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, "$package/$name", $name)
        }
    } finally { $archive.Dispose() }
}

function Invoke-Step($expected) {
    $out = & powershell.exe -NoProfile -ExecutionPolicy Bypass -File $scriptPath
    if (($out -join " ") -notmatch $expected) { throw "$expected 실패 $out" }
    if ([IO.File]::ReadAllText("$dir/reader/tpl/개인.txt") -ne "keep") { throw "사용자 파일" }
}

function Test-Changes {
    $env:CASE = "changes"
    $template = [IO.File]::ReadAllText($scriptPath)
    [IO.File]::WriteAllText("$package/extra.js", "extra")
    New-Release "0.6.30"
    [IO.File]::WriteAllText("$dir/extra.js", "mine")
    Invoke-Step "같은 이름"
    if ([IO.File]::ReadAllText("$dir/extra.js") -ne "mine") { throw "충돌" }
    [IO.File]::Delete("$dir/extra.js")
    Write-Host "[통과] 충돌"
    Invoke-Step "업데이트 완료"
    if ([IO.File]::ReadAllText("$dir/extra.js") -ne "extra") { throw "추가" }
    Write-Host "[통과] 추가"

    [IO.File]::Delete("$package/extra.js")
    [IO.File]::Delete("$package/reader/place.pgm")
    New-Release "0.6.31"
    Invoke-Step "업데이트 완료"
    if ([IO.File]::Exists("$dir/extra.js") -or [IO.File]::Exists("$dir/reader/place.pgm") -or
        ![IO.File]::Exists("$dir.dudu-backup/extra.js")) { throw "축소" }
    Write-Host "[통과] 축소"

    # 원드라이브처럼 폴더를 읽기 전용으로 바꿔도 이전 백업을 지우고 교체한다.
    foreach ($path in @($dir, "$dir.dudu-backup")) {
        foreach ($item in (@(Get-Item $path) + @(Get-ChildItem $path -Recurse -Directory))) {
            $item.Attributes = "Directory, ReadOnly"
        }
    }
    [void][IO.Directory]::CreateDirectory("$package/new/sub")
    [IO.File]::WriteAllText("$package/new/sub/more.js", "more")
    [IO.File]::Delete("$package/page_reader.js")
    New-Release "0.6.32"
    $lock = [IO.File]::Open($manifest, "Open", "Read", "Read")
    try { Invoke-Step "기존 버전을 유지" } finally { $lock.Dispose() }
    if ([IO.Directory]::Exists("$dir/new") -or ![IO.File]::Exists("$dir/page_reader.js") -or
        ![IO.File]::Exists("$dir.dudu-backup/extra.js")) { throw "복구" }
    Write-Host "[통과] 추가와 삭제 복구"
    Invoke-Step "업데이트 완료"
    if ([IO.File]::ReadAllText("$dir/new/sub/more.js") -ne "more") { throw "하위 폴더" }
    Write-Host "[통과] 하위 폴더"
    New-Release "0.6.33"
    Invoke-Step "업데이트 완료"
    if (![IO.File]::Exists("$dir.dudu-backup/new/sub/more.js")) { throw "연속 설치" }
    Write-Host "[통과] 연속 설치"
}

function Test-Todo {
    # 멈추면 이유와 할 일을 따로 보여 준다.
    $env:CASE = "hash"
    $out = (& powershell.exe -NoProfile -ExecutionPolicy Bypass -File $scriptPath) -join "`n"
    if ($out -notmatch "이유: .*검증 값" -or $out -notmatch "할 일: 잠시 뒤") { throw "안내 $out" }
    Write-Host "[통과] 이유와 할 일"

    # 다른 곳을 가리키는 폴더는 계속 막는다.
    $link = Join-Path $work "연결"
    [void](New-Item -ItemType Junction -Path $link -Target $dir)
    try {
        $out = (& powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$link/update.ps1") -join "`n"
    } finally { [IO.Directory]::Delete($link) }
    if ($out -notmatch "연결된 파일" -or $out -notmatch "할 일: .*실제 폴더") { throw "연결 폴더 $out" }
    Write-Host "[통과] 연결 폴더 차단"

    # ZIP 안에서 실행하면 update.cmd만 따로 풀린다.
    $alone = Join-Path $work "혼자"
    [void][IO.Directory]::CreateDirectory($alone)
    Copy-Item "$dist/update.cmd" $alone
    Push-Location -LiteralPath $alone
    $before = [Console]::OutputEncoding
    try {
        [Console]::OutputEncoding = [Text.Encoding]::UTF8
        $out = (" " | & cmd.exe /d /c .\update.cmd) -join "`n"
    } finally {
        [Console]::OutputEncoding = $before
        Pop-Location
    }
    if ($out -notmatch "이유: update.ps1 파일이 없습니다" -or $out -notmatch "할 일: 압축을 푼 뒤") { throw "ZIP 안 $out" }
    Write-Host "[통과] ZIP 안에서 실행"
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
    Test-Todo
    Test-Update missing "검증 정보"
    Test-Update size "검증 값"
    Test-Update rollback "기존 버전을 유지"
    Test-Update success "업데이트 완료"
    Test-Update cmd "업데이트 완료"
    [IO.File]::WriteAllText("$dir.dudu-backup/개인.txt", "keep")
    Test-Update backup "다른 파일"
    $archive = [IO.Compression.ZipFile]::Open($zip, "Update")
    $archive.GetEntry("background.js").Delete()
    $archive.Dispose()
    Test-Update incomplete "파일이 부족"
    $archive = [IO.Compression.ZipFile]::Open($zip, "Update")
    [void]$archive.CreateEntry("../outside")
    $archive.Dispose()
    Test-Update path "허용되지 않은"
    [IO.File]::Delete("$dir.dudu-backup/개인.txt")
    Test-Changes
    foreach ($bad in @("/abs", "C:/drive", "a//b", "aux.txt", "a:b", "file.", "a /b", "PANEL.HTML", "..\bad")) {
        $archive = [IO.Compression.ZipFile]::Open($zip, "Update")
        try { [void]$archive.CreateEntry($bad) } finally { $archive.Dispose() }
        $env:RELEASE = "0.6.34"
        Invoke-Step "허용되지 않은"
        $archive = [IO.Compression.ZipFile]::Open($zip, "Update")
        try { $archive.GetEntry($bad).Delete() } finally { $archive.Dispose() }
        Write-Host "[통과] 경로 $bad"
    }
    $archive = [IO.Compression.ZipFile]::Open($zip, "Update")
    try {
        for ($i = 0; $i -lt 4097; $i++) { [void]$archive.CreateEntry("many/$i") }
    } finally { $archive.Dispose() }
    Invoke-Step "항목이 너무 많습니다"
    Write-Host "[통과] 항목 상한"
} finally {
    if ([IO.Directory]::Exists($work)) {
        foreach ($item in @(Get-ChildItem $work -Recurse -Force -Directory)) { $item.Attributes = "Directory" }
        [IO.Directory]::Delete($work, $true)
    }
}
