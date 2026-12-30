# 전체 스크립트를 메모리에 읽은 뒤 실행한다. cmd도 한 블록으로 실행한다.
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$files = @(
    # PACKAGE_FILES
)
$core = @("manifest.json", "background.js", "panel.html", "update.cmd", "update.ps1")
$marker = ".dudu-backup-v2"

function Assert-Name([string]$name) {
    foreach ($part in $name.Split("/")) {
        if (!$part -or $part -match '[<>:"\\|?*\x00-\x1f]|[ .]\z|~[0-9]' -or
            $part -match '^(CON|PRN|AUX|NUL|CONIN\$|CONOUT\$|COM[0-9¹²³]|LPT[0-9¹²³]) *(?:\.|$)' -or
            $part -eq $marker) {
            throw "허용되지 않은 경로입니다."
        }
    }
}

function Assert-Plain($path) {
    # 원드라이브 파일도 ReparsePoint라서, 다른 곳을 가리키는 진짜 링크만 막는다.
    if (([IO.File]::GetAttributes($path) -band [IO.FileAttributes]::ReparsePoint) -and
        (Get-Item -LiteralPath $path -Force).LinkType -in @("Junction", "SymbolicLink")) {
        throw "연결된 파일이나 폴더에서는 업데이트할 수 없습니다."
    }
}

# 멈춘 이유에 맞는 할 일. 폴더를 옮기면 기기코드가 바뀔 수 있어 옮기라고 하지 않는다.
function Get-Todo($failure) {
    $text = $failure.Exception.Message
    for ($e = $failure.Exception; $e; $e = $e.InnerException) {
        if ($e -is [Net.Http.HttpRequestException] -or $e -is [Threading.Tasks.TaskCanceledException]) {
            return "인터넷 연결을 확인하고, 안 되면 한 시간 뒤에 다시 실행하세요."
        }
    }
    switch -Regex ($text) {
        "연결된 파일" { return "바로가기(링크)가 아닌 실제 폴더를 열어 그 안의 update.cmd를 실행하세요." }
        "다른 업데이트가" { return "먼저 연 업데이트 창이 끝난 뒤 다시 실행하세요." }
        "복구가 끝나지" { return "백업 폴더를 지우지 말고, 새 ZIP의 내용을 이 폴더에 덮어쓰세요." }
        "기존 버전을 유지" { return "크롬을 닫고 1분 뒤에 다시 실행하세요." }
        "기존 백업" { return "$root.dudu-backup 폴더의 이름을 바꾼 뒤 다시 실행하세요." }
        "사용자 파일이나 폴더" { return "위에 나온 파일을 다른 곳으로 옮긴 뒤 다시 실행하세요." }
        "받지 못했|받은 파일" { return "잠시 뒤 다시 실행하세요." }
    }
    return "새 ZIP을 받아 압축을 풀고, 안의 파일을 모두 이 폴더에 덮어쓰세요."
}

function Get-Parents($names) {
    $dirs = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    foreach ($name in $names) {
        Assert-Name $name
        while ($name.Contains("/")) {
            $name = $name.Substring(0, $name.LastIndexOf("/"))
            if (!$dirs.Add($name)) { break }
        }
    }
    $dirs | Sort-Object Length
}

function Read-Version($folder, $names) {
    Assert-Plain $folder
    foreach ($dir in (Get-Parents $names)) { Assert-Plain (Join-Path $folder $dir) }
    $unique = [Collections.Generic.HashSet[string]]::new([string[]]$names, [StringComparer]::OrdinalIgnoreCase)
    if ($unique.Count -ne $names.Count) { throw "중복된 파일 목록입니다." }
    foreach ($name in $core) {
        if (!$names.Contains($name)) { throw "두두 PC 매니저 파일이 부족합니다." }
    }
    foreach ($name in $names) {
        $path = Join-Path $folder $name
        if (![IO.File]::Exists($path) -or ($name -in $core -and [IO.FileInfo]::new($path).Length -eq 0)) {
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
        $seen = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
        if ($archive.Entries.Count -gt 4096) { throw "압축 항목이 너무 많습니다." }
        $total = 0L
        $buffer = [byte[]]::new(65536)
        foreach ($entry in $archive.Entries) {
            $name = $entry.FullName.Replace("\", "/")
            $dir = $name.EndsWith("/")
            if ($dir) { $name = $name.Substring(0, $name.Length - 1) }
            Assert-Name $name
            if (!$seen.Add($name)) { throw "허용되지 않은 중복 경로입니다." }
            $total += $entry.Length
            if ($entry.Length -gt 100MB -or $total -gt 256MB) { throw "압축 파일이 너무 큽니다." }
            if ($dir) {
                if ($entry.Length) { throw "허용되지 않은 폴더입니다." }
                continue
            }
            $path = Join-Path $folder $name
            [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path))
            $source = $entry.Open()
            try {
                $target = [IO.File]::Open($path, "CreateNew", "Write")
                try {
                    while (($n = $source.Read($buffer, 0, $buffer.Length)) -gt 0) {
                        if ($target.Length + $n -gt $entry.Length) { throw "압축 크기 오류" }
                        $target.Write($buffer, 0, $n)
                    }
                    if ($target.Length -ne $entry.Length) { throw "압축 크기 오류" }
                } finally { $target.Dispose() }
            } finally { $source.Dispose() }
            $name
        }
    } finally { $archive.Dispose() }
}

function Get-Stamp($folder, $names) {
    $hashes = foreach ($name in $names) {
        $path = Join-Path $folder $name
        Assert-Plain $path
        (Get-FileHash -LiteralPath $path -Algorithm SHA256 -ErrorAction Stop).Hash
    }
    return (ConvertTo-Json -Compress -InputObject ([ordered]@{
        root = $root
        files = @($names)
        hashes = @($hashes)
    }))
}

function Read-Backup($folder) {
    Assert-Plain $folder
    $stamp = Join-Path $folder $marker
    if (![IO.File]::Exists($stamp)) { throw "기존 백업 위치에 다른 파일이 있습니다." }
    Assert-Plain $stamp
    $raw = [IO.File]::ReadAllText($stamp)
    $names = @(($raw | ConvertFrom-Json).files)
    [void](Read-Version $folder $names)
    $dirs = @(Get-Parents $names)
    $count = 0
    foreach ($dir in (@("") + $dirs)) {
        $count += [IO.Directory]::GetFileSystemEntries((Join-Path $folder $dir)).Length
    }
    if ($count -ne $names.Count + $dirs.Count + 1) {
        throw "기존 백업 위치에 다른 파일이 있습니다. 다른 곳에 옮긴 뒤 다시 실행하세요."
    }
    if ($raw -cne (Get-Stamp $folder $names)) { throw "기존 백업이 바뀌었습니다." }
    return $names
}

# 원드라이브가 폴더를 잠깐 잡고 있을 수 있어 몇 번 더 해 본다.
function Invoke-Retry($action) {
    for ($i = 0; ; $i++) {
        try { & $action; return } catch { if ($i -ge 5) { throw } }
        Start-Sleep -Seconds 1
    }
}

# 원드라이브는 폴더에 읽기 전용을 붙여서, 풀지 않으면 지울 수 없다.
function Remove-Folder($path) {
    Invoke-Retry {
        [IO.File]::SetAttributes($path, [IO.FileAttributes]::Directory)
        [IO.Directory]::Delete($path)
    }
}

function Remove-Backup($folder, $names) {
    foreach ($name in ($names + $marker)) { [IO.File]::Delete((Join-Path $folder $name)) }
    foreach ($dir in (Get-Parents $names | Sort-Object Length -Descending)) {
        $path = Join-Path $folder $dir
        if ([IO.Directory]::Exists($path)) { Remove-Folder $path }
    }
    Remove-Folder $folder
}

function Install-Package($folder, $current, $incoming) {
    $backup = "$root.dudu-backup"
    $hasOld = Test-Path -LiteralPath $backup
    if ($hasOld) { $old = @(Read-Backup $backup) }
    $dirs = @(Get-Parents $incoming)
    # 사용자 파일 삭제를 막기 위해 언어별 문자열 비교를 쓰지 않는다.
    $installed = [Collections.Generic.HashSet[string]]::new([string[]]$files, [StringComparer]::OrdinalIgnoreCase)
    $wanted = [Collections.Generic.HashSet[string]]::new([string[]]$incoming, [StringComparer]::OrdinalIgnoreCase)
    foreach ($name in ($dirs + $incoming)) {
        $path = Join-Path $root $name
        if (Test-Path -LiteralPath $path) {
            Assert-Plain $path
            if (!$wanted.Contains($name) -and [IO.Directory]::Exists($path)) { continue }
            if (!$installed.Contains($name) -or !$wanted.Contains($name)) {
                throw "같은 이름의 사용자 파일이나 폴더가 있습니다. 옮긴 뒤 다시 실행하세요. $name"
            }
        }
    }

    $next = "$backup.$([guid]::NewGuid())"
    [void][IO.Directory]::CreateDirectory($next)
    $removed = @()
    $added = @()
    $created = @()
    try {
        foreach ($name in $files) {
            $dest = Join-Path $next $name
            [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($dest))
            [IO.File]::Copy((Join-Path $root $name), $dest)
        }
        [IO.File]::WriteAllText((Join-Path $next $marker), (Get-Stamp $next $files))
        if ((Read-Version $root $files) -ne $current) { throw "설치 버전이 바뀌었습니다." }
        foreach ($dir in $dirs) {
            $path = Join-Path $root $dir
            if (![IO.Directory]::Exists($path)) {
                [void][IO.Directory]::CreateDirectory($path)
                $created = @($path) + $created
            }
        }
        foreach ($name in $files) {
            if (!$wanted.Contains($name)) {
                [IO.File]::Delete((Join-Path $root $name))
                $removed += $name
            }
        }
        foreach ($name in $incoming) {
            $dest = Join-Path $root $name
            if ($installed.Contains($name)) {
                [IO.File]::Delete($dest)
                $removed += $name
            }
            $stream = [IO.File]::Open($dest, "CreateNew", "Write")
            try {
                $added += $dest
                $source = [IO.File]::OpenRead((Join-Path $folder $name))
                try { $source.CopyTo($stream) } finally { $source.Dispose() }
            } finally { $stream.Dispose() }
        }
        if ((Get-Stamp $root $incoming) -cne (Get-Stamp $folder $incoming)) { throw "복사 확인 실패" }
        if ($hasOld) { Remove-Backup $backup $old }
        Invoke-Retry { [IO.Directory]::Move($next, $backup) }
    } catch {
        $failed = $false
        foreach ($path in $added) {
            try { [IO.File]::Delete($path) } catch { $failed = $true }
        }
        foreach ($name in $removed) {
            try {
                [IO.File]::Copy((Join-Path $next $name), (Join-Path $root $name))
            } catch { $failed = $true }
        }
        foreach ($path in $created) {
            try { Remove-Folder $path } catch { $failed = $true }
        }
        if ($failed) { throw "복구가 끝나지 않았습니다. 백업을 보관하세요. $next" }
        Remove-Backup $next $files
        throw "교체하지 못해 기존 버전을 유지했습니다. 파일을 닫고 다시 실행하세요."
    }
}

function Update-Extension {
    $current = Read-Version $root $files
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
        $payload = Join-Path $temp "payload"
        $incoming = @(Expand-Package $zip $payload)
        if ((Read-Version $payload $incoming) -ne $best) { throw "받은 파일의 버전이 다릅니다." }
        Install-Package $payload $current $incoming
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
    $line = "=" * 50
    Write-Host ""
    Write-Host $line -ForegroundColor Yellow
    Write-Host "  업데이트 중단" -ForegroundColor Yellow
    Write-Host $line -ForegroundColor Yellow
    Write-Host ""
    Write-Host "  이유: $($_.Exception.Message)" -ForegroundColor Red
    Write-Host ""
    Write-Host "  할 일: $(Get-Todo $_)" -ForegroundColor Green
    Write-Host ""
    Write-Host "  폴더: $root"
    Write-Host "  새 ZIP: https://github.com/devdooooo/test/releases"
    Write-Host $line -ForegroundColor Yellow
    exit 1
} finally {
    if ($mutex) { $mutex.Dispose() }
    if ($client) { $client.Dispose() }
}
