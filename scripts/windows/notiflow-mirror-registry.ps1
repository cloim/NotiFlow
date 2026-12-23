# NotiFlow PC 미러링 기기 레지스트리.
# 기기 한 대당 파일 하나(%LOCALAPPDATA%\NotiFlow\Mirror\devices\<id>.clixml)로 저장하며, 연결 코드는
# SecureString(Windows 사용자 DPAPI)으로만 보관한다. 코드는 명령줄, 로그, 화면에 출력하지 않는다.

function Get-MirrorRoot {
    if ($env:NOTIFLOW_MIRROR_HOME) { return $env:NOTIFLOW_MIRROR_HOME }
    Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'NotiFlow\Mirror'
}

function Test-TailnetAddress([string] $Value) {
    $ip = $null
    if (-not [Net.IPAddress]::TryParse($Value, [ref] $ip) -or $ip.ToString() -cne $Value) { return $false }
    $bytes = $ip.GetAddressBytes()
    $bytes.Length -eq 4 -and $bytes[0] -eq 100 -and $bytes[1] -ge 64 -and $bytes[1] -le 127
}

function Test-MirrorWifiAddress([string] $Value) {
    $ip = $null
    if (-not [Net.IPAddress]::TryParse($Value, [ref] $ip) -or $ip.ToString() -cne $Value) { return $false }
    if ($ip.AddressFamily -ne [Net.Sockets.AddressFamily]::InterNetwork) { return $false }
    $b = $ip.GetAddressBytes()
    -not ($b[0] -eq 0 -or $b[0] -eq 127 -or $b[0] -ge 224 -or ($b[0] -eq 169 -and $b[1] -eq 254)) -and
        -not (Test-TailnetAddress $Value)
}

function Test-MirrorDeviceId([string] $Value) { $Value -cmatch '^[a-z0-9][a-z0-9-]{0,31}$' }

function Test-MirrorDeviceName([string] $Value) {
    $Value -and $Value -ceq $Value.Trim() -and $Value.Length -le 40 -and $Value -notmatch '[\p{C}"''`$%&|<>^;\\/:*?]'
}

# scrcpy 기본 옵션. S24U는 기존 런처와 같은 8개를 그대로 쓰고 새 기기는 scrcpy 기본값으로 시작한다.
function Get-S24UMirrorOptions {
    @('--max-size=1024', '--video-bit-rate=2M', '--max-fps=45', '--no-audio', '--keyboard=uhid', '-S',
        '--screen-off-timeout=1800', '--power-off-on-close')
}

# 기기 선택이나 접속 방식을 바꾸는 옵션은 허용하지 않는다. 기기 고정은 런처가 --serial로 한다.
$script:MirrorForbiddenOption = '^(?:-s|-d|-e|--serial|--select-usb|--select-tcpip|--tcpip|--window-title|--otg|--list-.*|--version|-h|--help|--shortcut-mod|--push-target|--tunnel-.*|--force-adb-forward)(?:=.*)?$'

function ConvertTo-MirrorOptionList([string] $Text) {
    if ([string]::IsNullOrWhiteSpace($Text)) { return @() }
    $tokens = @($Text.Trim() -split '\s+' | Where-Object { $_ })
    if ($tokens.Count -gt 40) { throw '옵션이 너무 많습니다.' }
    foreach ($token in $tokens) {
        if ($token -cnotmatch '^--?[A-Za-z0-9][A-Za-z0-9-]*(?:=[A-Za-z0-9_.:,@+/-]{0,80})?$') {
            throw "옵션 형식이 올바르지 않습니다: $token"
        }
        if ($token -cmatch $script:MirrorForbiddenOption) { throw "사용할 수 없는 옵션입니다: $token" }
    }
    $tokens
}

function Get-MirrorDevicesDir { Join-Path (Get-MirrorRoot) 'devices' }
function Get-MirrorDevicePath([string] $Id) {
    if (-not (Test-MirrorDeviceId $Id)) { throw '기기 ID가 올바르지 않습니다.' }
    Join-Path (Get-MirrorDevicesDir) "$Id.clixml"
}

function ConvertTo-MirrorDeviceId([string] $Name) {
    $slug = ($Name.ToLowerInvariant() -replace '[^a-z0-9]+', '-').Trim('-')
    if ($slug.Length -gt 32) { $slug = $slug.Substring(0, 32).Trim('-') }
    if (-not $slug) { $slug = 'device' }
    $slug
}

function Write-MirrorFile([string] $Path, [scriptblock] $Write) {
    $null = New-Item -ItemType Directory -Path (Split-Path -Parent $Path) -Force
    $temporary = "$Path.$([Guid]::NewGuid().ToString('N')).tmp"
    try {
        & $Write $temporary
        Move-Item -LiteralPath $temporary -Destination $Path -Force
    } finally {
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
    }
}

function Read-MirrorDeviceFile([string] $Path) {
    $data = Import-Clixml -LiteralPath $Path
    if ($data.Code -isnot [securestring] -or -not (Test-MirrorDeviceId $data.Id) -or
        -not (Test-MirrorDeviceName $data.Name) -or -not (Test-TailnetAddress $data.TailscaleIp) -or
        -not (Test-MirrorWifiAddress $data.WifiIp)) { throw '기기 설정이 올바르지 않습니다.' }
    [pscustomobject] @{
        Id = [string] $data.Id; Name = [string] $data.Name; TailscaleIp = [string] $data.TailscaleIp
        WifiIp = [string] $data.WifiIp; Options = @($data.Options | ForEach-Object { [string] $_ }); Code = $data.Code
    }
}

function Get-MirrorDevices {
    $dir = Get-MirrorDevicesDir
    if (-not (Test-Path -LiteralPath $dir -PathType Container)) { return @() }
    foreach ($file in Get-ChildItem -LiteralPath $dir -Filter '*.clixml' -File | Sort-Object Name) {
        try { Read-MirrorDeviceFile $file.FullName } catch { }
    }
}

function Get-MirrorDevice([string] $Id) {
    if (-not (Test-MirrorDeviceId $Id)) { return $null }
    $path = Get-MirrorDevicePath $Id
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { return $null }
    try { Read-MirrorDeviceFile $path } catch { $null }
}

function Get-MirrorDeviceCode($Device) {
    [Net.NetworkCredential]::new('', $Device.Code).Password
}

function Save-MirrorDevice([hashtable] $Values, [switch] $Update) {
    $name = [string] $Values.Name
    if (-not (Test-MirrorDeviceName $name)) { throw '기기 이름은 40자 이하이며 앞뒤 공백과 특수문자를 쓸 수 없습니다.' }
    if (-not (Test-TailnetAddress $Values.TailscaleIp)) { throw '휴대폰의 Tailscale IPv4 주소를 확인해 주세요.' }
    if (-not (Test-MirrorWifiAddress $Values.WifiIp)) { throw '휴대폰의 Wi-Fi 고정 IPv4 주소를 확인해 주세요.' }
    $options = @($Values.Options | Where-Object { $_ })
    $null = ConvertTo-MirrorOptionList ($options -join ' ')
    $existing = @(Get-MirrorDevices)
    if ($Update) {
        $id = [string] $Values.Id
        $current = $existing | Where-Object Id -ceq $id | Select-Object -First 1
        if (-not $current) { throw '수정할 기기를 찾지 못했습니다.' }
    } else {
        $id = if ($Values.Id) { [string] $Values.Id } else { ConvertTo-MirrorDeviceId $name }
        if (-not (Test-MirrorDeviceId $id)) { throw '기기 ID가 올바르지 않습니다.' }
        $base = $id; $n = 2
        while (-not $Values.Id -and (Test-Path -LiteralPath (Get-MirrorDevicePath $id))) {
            $suffix = "-$n"; $id = $base.Substring(0, [Math]::Min($base.Length, 32 - $suffix.Length)) + $suffix; $n++
        }
        if (Test-Path -LiteralPath (Get-MirrorDevicePath $id)) { throw '같은 ID의 기기가 이미 있습니다.' }
    }
    foreach ($other in ($existing | Where-Object Id -cne $id)) {
        if ($other.Name -eq $name) { throw '같은 이름의 기기가 이미 있습니다.' }
        if ($other.TailscaleIp -eq $Values.TailscaleIp) { throw '같은 Tailscale 주소의 기기가 이미 있습니다.' }
        if ($other.WifiIp -eq $Values.WifiIp) { throw '같은 Wi-Fi 주소의 기기가 이미 있습니다.' }
    }
    $code = $null
    if ($Values.Code) {
        if ([string] $Values.Code -cnotmatch '^[a-f0-9]{48}$') { throw '연결 코드는 소문자 16진수 48자여야 합니다.' }
        $code = ConvertTo-SecureString ([string] $Values.Code) -AsPlainText -Force
    } elseif ($Update) {
        $code = $current.Code
    } else {
        throw '연결 코드를 입력해 주세요.'
    }
    $record = [pscustomobject] @{
        Version = 1; Id = $id; Name = $name; TailscaleIp = [string] $Values.TailscaleIp
        WifiIp = [string] $Values.WifiIp; Options = [string[]] $options; Code = $code
    }
    Write-MirrorFile (Get-MirrorDevicePath $id) { param($target) $record | Export-Clixml -LiteralPath $target }
    Get-MirrorDevice $id
}

function Remove-MirrorDevice([string] $Id) {
    $path = Get-MirrorDevicePath $Id
    if (Test-Path -LiteralPath $path -PathType Leaf) { Remove-Item -LiteralPath $path -Force }
}

# 단일 기기 시절의 pc.clixml과 S24U 고정 IP를 s24u 기기로 한 번만 옮긴다. 원본 파일은 그대로 두고 백업도 만든다.
function Initialize-MirrorRegistry([string] $BundleDir) {
    $root = Get-MirrorRoot
    $legacy = Join-Path $root 'pc.clixml'
    $marker = Join-Path $root 'devices\.migrated-pc'
    if ((Test-Path -LiteralPath $marker) -or -not (Test-Path -LiteralPath $legacy -PathType Leaf)) { return }
    try {
        if (Test-Path -LiteralPath (Get-MirrorDevicePath 's24u')) { return }
        $credential = Import-Clixml -LiteralPath $legacy
        if ($credential -isnot [Management.Automation.PSCredential] -or -not (Test-TailnetAddress $credential.UserName)) { return }
        $profile = Join-Path $BundleDir 'scrcpy-s24.ps1'
        if (-not (Test-Path -LiteralPath $profile -PathType Leaf)) { return }
        $field = [regex]::Match([IO.File]::ReadAllText($profile), '(?m)^\$defaultIp\s*=\s*''((?:[0-9]{1,3}\.){3}[0-9]{1,3})''\s*$')
        if (-not $field.Success -or -not (Test-MirrorWifiAddress $field.Groups[1].Value)) { return }
        $backup = Join-Path $root 'backup'
        $null = New-Item -ItemType Directory -Path $backup -Force
        Copy-Item -LiteralPath $legacy -Destination (Join-Path $backup ('pc.{0}.clixml' -f (Get-Date -Format 'yyyyMMddHHmmss'))) -Force
        $record = [pscustomobject] @{
            Version = 1; Id = 's24u'; Name = 'S24U'; TailscaleIp = $credential.UserName
            WifiIp = $field.Groups[1].Value; Options = [string[]] (Get-S24UMirrorOptions); Code = $credential.Password
        }
        Write-MirrorFile (Get-MirrorDevicePath 's24u') { param($target) $record | Export-Clixml -LiteralPath $target }
        Write-MirrorFile $marker { param($target) [IO.File]::WriteAllText($target, 'pc.clixml migrated') }
    } catch { }
}

# 같은 기기의 중복 실행을 막는 이름 있는 뮤텍스. 다른 기기는 서로 막지 않는다. 소유권을 얻으면 뮤텍스를 반환한다.
function Enter-MirrorDeviceLock([string] $Id) {
    if (-not (Test-MirrorDeviceId $Id)) { throw '기기 ID가 올바르지 않습니다.' }
    $created = $false
    # NOTIFLOW_MIRROR_HOME으로 저장소를 바꿔 쓰는 시험 환경은 실제 실행 중인 기기와 잠금 이름이 겹치지 않게 한다.
    $scope = ''
    if ($env:NOTIFLOW_MIRROR_HOME) {
        $sha = [Security.Cryptography.SHA256]::Create()
        try { $scope = '.' + (([BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes((Get-MirrorRoot).ToLowerInvariant()))) -replace '-', '').Substring(0, 12)) } finally { $sha.Dispose() }
    }
    $mutex = New-Object Threading.Mutex($true, "Local\NotiFlowMirror.$Id$scope", [ref] $created)
    if ($created) { return $mutex }
    $mutex.Dispose()
    return $null
}

function Exit-MirrorDeviceLock($Mutex) {
    if ($Mutex) {
        try { $Mutex.ReleaseMutex() } catch { }
        $Mutex.Dispose()
    }
}

# 바로가기. 대상 런처와 기기 ID가 일치하는 바로가기만 이 도구가 만들고 지운다.
function Get-MirrorShortcutName([string] $Name) { "휴대폰 미러링 - $Name.lnk" }

function Get-MirrorShortcutFolders {
    $shell = [Environment]::GetFolderPath('Desktop')
    $programs = Join-Path ([Environment]::GetFolderPath('Programs')) 'NotiFlow'
    $taskbar = Join-Path $env:APPDATA 'Microsoft\Internet Explorer\Quick Launch\User Pinned\TaskBar'
    @($shell, $programs, $taskbar)
}

function New-MirrorShortcuts([string] $BundleDir, $Device, [string[]] $Folders = (Get-MirrorShortcutFolders)) {
    $launcher = Join-Path $BundleDir 'NotiFlowMirror.exe'
    if (-not (Test-Path -LiteralPath $launcher -PathType Leaf)) { throw '런처(NotiFlowMirror.exe)가 필요합니다.' }
    $shell = New-Object -ComObject WScript.Shell
    $made = @()
    foreach ($folder in $Folders) {
        if (-not $folder) { continue }
        if (-not (Test-Path -LiteralPath $folder -PathType Container)) {
            if ((Split-Path -Leaf $folder) -eq 'TaskBar') { continue }
            $null = New-Item -ItemType Directory -Path $folder -Force
        }
        $path = Join-Path $folder (Get-MirrorShortcutName $Device.Name)
        $link = $shell.CreateShortcut($path)
        $link.TargetPath = $launcher
        $link.Arguments = "--device $($Device.Id)"
        $link.WorkingDirectory = $BundleDir
        $link.Description = "$($Device.Name) 휴대폰 미러링"
        $icon = Join-Path $BundleDir 'scrcpy.ico'
        if (Test-Path -LiteralPath $icon) { $link.IconLocation = $icon }
        $link.Save()
        $null = [Runtime.InteropServices.Marshal]::ReleaseComObject($link)
        $made += $path
    }
    $null = [Runtime.InteropServices.Marshal]::ReleaseComObject($shell)
    $made
}

function Remove-MirrorShortcuts([string] $BundleDir, $Device, [string[]] $Folders = (Get-MirrorShortcutFolders)) {
    $launcher = Join-Path $BundleDir 'NotiFlowMirror.exe'
    $shell = New-Object -ComObject WScript.Shell
    $removed = @()
    foreach ($folder in $Folders) {
        if (-not $folder) { continue }
        $path = Join-Path $folder (Get-MirrorShortcutName $Device.Name)
        if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { continue }
        $link = $shell.CreateShortcut($path)
        $ours = $link.TargetPath -ieq $launcher -and $link.Arguments -ceq "--device $($Device.Id)"
        $null = [Runtime.InteropServices.Marshal]::ReleaseComObject($link)
        if ($ours) {
            # 방금 만든 바로가기를 백신이나 탐색기가 잠깐 잡고 있을 수 있어 짧게 다시 시도한다.
            for ($attempt = 1; $attempt -le 20; $attempt++) {
                try { Remove-Item -LiteralPath $path -Force -ErrorAction Stop; break }
                catch { if ($attempt -eq 20) { throw }; Start-Sleep -Milliseconds 150 }
            }
            $removed += $path
        }
    }
    $null = [Runtime.InteropServices.Marshal]::ReleaseComObject($shell)
    $removed
}

# 설치 폴더의 NotiFlowMirror.cs로 숨김 런처를 만든다. 이미 최신이면 그대로 둔다.
function Build-MirrorLauncher([string] $BundleDir) {
    $source = Join-Path $BundleDir 'NotiFlowMirror.cs'
    $output = Join-Path $BundleDir 'NotiFlowMirror.exe'
    if (-not (Test-Path -LiteralPath $source -PathType Leaf)) { throw 'NotiFlowMirror.cs가 설치 폴더에 없습니다.' }
    if ((Test-Path -LiteralPath $output -PathType Leaf) -and
        (Get-Item -LiteralPath $output).LastWriteTimeUtc -ge (Get-Item -LiteralPath $source).LastWriteTimeUtc) { return $output }
    $csc = Join-Path $env:windir 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
    if (-not (Test-Path -LiteralPath $csc)) { $csc = Join-Path $env:windir 'Microsoft.NET\Framework\v4.0.30319\csc.exe' }
    if (-not (Test-Path -LiteralPath $csc)) { throw '.NET Framework 컴파일러를 찾지 못했습니다.' }
    $arguments = @('/nologo', '/target:winexe', '/optimize', "/out:$output")
    $icon = Join-Path $BundleDir 'scrcpy.ico'
    if (Test-Path -LiteralPath $icon) { $arguments += "/win32icon:$icon" }
    $arguments += $source
    $result = & $csc @arguments 2>&1
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $output)) { throw "런처를 만들지 못했습니다. $($result -join ' ')" }
    $output
}
