# 전체 스크립트를 메모리에 읽은 뒤 실행한다. cmd도 한 블록으로 실행한다.
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$files = @(
    "background.js", "icon.png", "offscreen.html", "offscreen.js",
    "page_reader.js", "panel.css", "panel.html", "panel.js",
    # READER_FILES
    "update.cmd", "update.ps1", "manifest.json"
)

function Assert-Plain($path) {
    if ([IO.File]::GetAttributes($path) -band [IO.FileAttributes]::ReparsePoint) {
        throw "연결된 파일이나 폴더에서는 업데이트할 수 없습니다."
    }
}

function Read-Version($folder) {
    Assert-Plain $folder
    Assert-Plain (Join-Path $folder "reader")
    Assert-Plain (Join-Path $folder "reader/tpl")
    foreach ($name in $files) {
        $path = Join-Path $folder $name
        if (![IO.File]::Exists($path) -or (Get-Item -LiteralPath $path -Force).Length -eq 0) {
            throw "두두 PC 매니저 파일이 부족합니다. 압축을 푼 폴더에서 실행하세요."
        }
        Assert-Plain $path
    }
    $manifest = [IO.File]::ReadAllText((Join-Path $folder "manifest.json")) | ConvertFrom-Json
    if ($manifest.name -cne "두두 PC 매니저" -or $manifest.manifest_version -ne 3 -or
        $manifest.version -notmatch '^\d+\.\d+\.\d+$') {
        throw "두두 PC 매니저의 이름이나 버전을 확인할 수 없습니다."
    }
    return [version]$manifest.version
}

function Get-Page($page) {
    $url = "https://api.github.com/repos/devdooooo/test/releases?per_page=100&page=$page"
    $json = $client.GetStringAsync($url).GetAwaiter().GetResult()
    return ($json | ConvertFrom-Json)
}

function Get-Package($version, $target) {
    $url = [uri]"https://github.com/devdooooo/test/releases/download/pc-manager-v$version/Dudu-PC-Manager-$version.zip"
    for ($i = 0; $i -lt 5; $i++) {
        if ($url.Scheme -ne "https" -or $url.Host -notin @("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")) {
            throw "파일을 받는 주소가 올바르지 않습니다."
        }
        $response = $client.GetAsync($url).GetAwaiter().GetResult()
        try {
            if ([int]$response.StatusCode -eq 200) {
                [IO.File]::WriteAllBytes($target, $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult())
                return
            }
            if (!$response.Headers.Location) { break }
            $url = [uri]::new($url, $response.Headers.Location)
        } finally {
            $response.Dispose()
        }
    }
    throw "업데이트 파일을 받지 못했습니다."
}

function Expand-Package($zip, $folder) {
    $archive = [IO.Compression.ZipFile]::OpenRead($zip)
    try {
        [void][IO.Directory]::CreateDirectory((Join-Path $folder "reader/tpl"))
        # 정확한 파일 목록으로 경로 이탈과 중복을 막는다.
        foreach ($entry in $archive.Entries) {
            $relative = $entry.FullName.Replace("\", "/")
            if ($relative -cin @("reader/", "reader/tpl/")) { continue }
            if ($relative -cnotin $files -or $entry.Length -gt 100MB) {
                throw "압축 파일에 허용되지 않은 경로나 파일이 있습니다."
            }
            $path = Join-Path $folder $relative
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $path, $false)
        }
    } finally {
        $archive.Dispose()
    }
}

function Get-Stamp($folder) {
    $hashes = foreach ($name in $files) {
        $path = Join-Path $folder $name
        Assert-Plain $path
        (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    }
    return "Dudu-PC-Manager|$root|" + ($hashes -join "|")
}

function Install-Package($folder, $current) {
    $backup = "$root.dudu-backup"
    $marker = ".dudu-backup-v1"
    $hasOld = Test-Path -LiteralPath $backup
    if ($hasOld) {
        Assert-Plain $backup
        Assert-Plain (Join-Path $backup "reader")
        Assert-Plain (Join-Path $backup "reader/tpl")
        $stamp = Join-Path $backup $marker
        if (![IO.File]::Exists($stamp) -or
            (@(Get-ChildItem -LiteralPath $backup -Force).Count +
                @(Get-ChildItem -LiteralPath (Join-Path $backup "reader") -Force).Count +
                @(Get-ChildItem -LiteralPath (Join-Path $backup "reader/tpl") -Force).Count) -ne ($files.Count + 3)) {
            throw "기존 백업 위치에 다른 파일이 있습니다. 다른 곳에 옮긴 뒤 다시 실행하세요."
        }
        Assert-Plain $stamp
        if ([IO.File]::ReadAllText($stamp) -cne (Get-Stamp $backup)) {
            throw "기존 백업이 바뀌었습니다. 다른 곳에 옮긴 뒤 다시 실행하세요."
        }
    }

    $next = "$backup.$([guid]::NewGuid())"
    [void][IO.Directory]::CreateDirectory((Join-Path $next "reader/tpl"))
    $changed = @()
    try {
        foreach ($name in $files) {
            [IO.File]::Copy((Join-Path $root $name), (Join-Path $next $name))
        }
        [IO.File]::WriteAllText((Join-Path $next $marker), (Get-Stamp $next))
        if ((Read-Version $root) -ne $current) { throw "설치 버전이 바뀌었습니다." }
        foreach ($name in $files) {
            $dest = Join-Path $root $name
            [IO.File]::Delete($dest)
            $changed += $name
            [IO.File]::Copy((Join-Path $folder $name), $dest)
        }
        if ((Get-Stamp $root) -cne (Get-Stamp $folder)) { throw "복사 확인 실패" }
        if ($hasOld) {
            foreach ($name in ($files + $marker)) {
                [IO.File]::Delete((Join-Path $backup $name))
            }
            [IO.Directory]::Delete((Join-Path $backup "reader/tpl"))
            [IO.Directory]::Delete((Join-Path $backup "reader"))
            [IO.Directory]::Delete($backup)
        }
        [IO.Directory]::Move($next, $backup)
    } catch {
        $failed = $false
        foreach ($name in $changed) {
            try {
                $dest = Join-Path $root $name
                [IO.File]::Delete($dest)
                [IO.File]::Copy((Join-Path $next $name), $dest)
            } catch { $failed = $true }
        }
        if ($failed) { throw "복구가 끝나지 않았습니다. 백업을 보관하세요. $next" }
        foreach ($name in ($files + $marker)) {
            [IO.File]::Delete((Join-Path $next $name))
        }
        [IO.Directory]::Delete((Join-Path $next "reader/tpl"))
        [IO.Directory]::Delete((Join-Path $next "reader"))
        [IO.Directory]::Delete($next)
        throw "교체하지 못해 기존 버전을 유지했습니다. 파일을 닫고 다시 실행하세요."
    }
}

function Update-Extension {
    $current = Read-Version $root
    Write-Host "현재 버전 $current • 새 버전을 확인하고 있습니다."
    $best = $current
    for ($page = 1; ; $page++) {
        $rows = @(Get-Page $page)
        foreach ($row in $rows) {
            if (!$row.draft -and !$row.prerelease -and
                $row.tag_name -cmatch '^pc-manager-v(\d+\.\d+\.\d+)$') {
                $v = [version]$Matches[1]
                if ($v -gt $best) {
                    $best = $v
                    $release = $row
                }
            }
        }
        if ($rows.Count -lt 100) { break }
    }
    if ($best -eq $current) {
        Write-Host "이미 최신 버전입니다."
        return
    }
    $asset = @($release.assets | Where-Object { $_.name -ceq "Dudu-PC-Manager-$best.zip" })
    if ($asset.Count -ne 1 -or $asset[0].digest -notmatch '^sha256:[a-f0-9]{64}$' -or !$asset[0].size) {
        throw "배포 파일이나 검증 정보가 없습니다."
    }
    $temp = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid())
    [void][IO.Directory]::CreateDirectory($temp)
    try {
        $zip = Join-Path $temp "package.zip"
        Get-Package $best $zip
        if ((Get-Item -LiteralPath $zip).Length -ne $asset[0].size -or
            "sha256:$((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash)" -ne $asset[0].digest) {
            throw "받은 파일의 크기나 검증 값이 다릅니다."
        }
        Expand-Package $zip $temp
        if ((Read-Version $temp) -ne $best) { throw "받은 파일의 버전이 다릅니다." }
        Install-Package $temp $current
        Write-Host "$best 업데이트 완료! 확장에서 [다시 불러오기]를 누르세요."
    } finally {
        [IO.Directory]::Delete($temp, $true)
    }
}

try {
    Add-Type -AssemblyName System.Net.Http
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $handler = [Net.Http.HttpClientHandler]::new()
    $handler.AllowAutoRedirect = $false
    $handler.UseCookies = $false
    $client = [Net.Http.HttpClient]::new($handler)
    $client.DefaultRequestHeaders.UserAgent.ParseAdd("Dudu-PC-Manager")
    $mutex = [Threading.Mutex]::new($false, "Local\DuduPcManagerUpdate")
    if (!$mutex.WaitOne(0)) { throw "다른 업데이트가 끝난 뒤 다시 실행하세요." }
    try { Update-Extension } finally { $mutex.ReleaseMutex() }
} catch {
    Write-Host "업데이트 중단. $($_.Exception.Message)"
    Write-Host "폴더와 인터넷 연결을 확인하고 다시 시도하세요."
    exit 1
} finally {
    if ($mutex) { $mutex.Dispose() }
    if ($client) { $client.Dispose() }
}
