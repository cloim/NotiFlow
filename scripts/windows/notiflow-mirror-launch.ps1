# 기기 한 대를 연결하고 scrcpy로 미러링하는 런처 함수 모음. wireless-mirror.ps1이 불러서 쓴다.
. (Join-Path $PSScriptRoot 'notiflow-mirror-port.ps1')

$adbPath = Join-Path $PSScriptRoot 'adb.exe'
$scrcpyPath = Join-Path $PSScriptRoot 'scrcpy.exe'

function Start-LocalProcess([string] $Path, [string] $Arguments) {
    $settings = New-Object System.Diagnostics.ProcessStartInfo
    $settings.FileName = $Path
    $settings.Arguments = $Arguments
    $settings.WorkingDirectory = $PSScriptRoot
    $settings.UseShellExecute = $false
    $settings.CreateNoWindow = $true
    $settings.RedirectStandardOutput = $true
    $settings.RedirectStandardError = $true
    return [Diagnostics.Process]::Start($settings)
}

$adbStatus = @{}
$lastAdbMessage = ''
$sawTargetService = $false

function Invoke-LocalAdb([string] $Arguments, [int] $TimeoutMs = 5000) {
    $verb = ($Arguments -split ' ')[0]
    $script:lastAdbMessage = ''
    $process = Start-LocalProcess $adbPath $Arguments
    try {
        $output = $process.StandardOutput.ReadToEndAsync()
        $errors = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit($TimeoutMs)) {
            $process.Kill()
            $adbStatus[$verb] = 'timeout'
            return
        }
        if (-not $output.Wait(500) -or -not $errors.Wait(500)) {
            $adbStatus[$verb] = 'timeout'
            return
        }
        $script:lastAdbMessage = "$($output.Result) $($errors.Result)"
        if ($process.ExitCode -ne 0) {
            $adbStatus[$verb] = 'failed'
            return
        }
        $adbStatus[$verb] = 'ok'
        $output.Result -split '\r?\n'
    }
    finally {
        $process.Dispose()
    }
}

function Get-WirelessDevices {
    foreach ($line in (Invoke-LocalAdb 'devices')) {
        if ($line -match '^(\S+)\s+device\s*$') {
            $serial = $Matches[1]
            if ($serial -match '^[A-Za-z0-9._-]+\._adb-tls-connect\._tcp\.?$|^(?:[0-9.]+|\[[0-9A-Fa-f:.%]+\]):[0-9]+$') {
                $serial
            }
        }
    }
}

function Get-ConnectServices {
    foreach ($line in (Invoke-LocalAdb 'mdns services')) {
        if ($line -notmatch '^\s*([A-Za-z0-9._-]+)\s+_adb-tls-connect\._tcp\.?\s+(\S+):([0-9]{1,5})\s*$') {
            continue
        }
        $name = $Matches[1]
        $address = $Matches[2].Trim('[', ']')
        $port = [int] $Matches[3]
        $ip = $null
        if ($port -lt 1 -or $port -gt 65535 -or -not [Net.IPAddress]::TryParse($address, [ref] $ip)) {
            continue
        }
        if ($ip.AddressFamily -eq [Net.Sockets.AddressFamily]::InterNetworkV6) {
            $address = "[$ip]"
        } else {
            $address = "$ip"
        }
        [pscustomobject] @{ Name = $name; Address = $address; Endpoint = "$($address):$port" }
    }
}

function Select-Target([object[]] $Options, [string] $Prompt) {
    if ($Options.Count -eq 1) {
        return $Options[0]
    }
    Add-Type -AssemblyName System.Windows.Forms
    $dialog = New-Object Windows.Forms.Form -Property @{
        Text = '휴대폰 미러링'
        StartPosition = 'CenterScreen'
        FormBorderStyle = 'FixedDialog'
        ClientSize = [Drawing.Size]::new(460, 245)
        MaximizeBox = $false
        MinimizeBox = $false
    }
    $label = New-Object Windows.Forms.Label -Property @{
        Text = $Prompt
        Location = [Drawing.Point]::new(12, 12)
        Size = [Drawing.Size]::new(436, 54)
    }
    $list = New-Object Windows.Forms.ListBox -Property @{
        Location = [Drawing.Point]::new(12, 70)
        Size = [Drawing.Size]::new(436, 120)
    }
    foreach ($option in $Options) {
        $null = $list.Items.Add($option.Label)
    }
    $connect = New-Object Windows.Forms.Button -Property @{
        Text = '연결'
        Location = [Drawing.Point]::new(282, 205)
        DialogResult = 'OK'
        Enabled = $false
    }
    $cancel = New-Object Windows.Forms.Button -Property @{
        Text = '취소'
        Location = [Drawing.Point]::new(363, 205)
        DialogResult = 'Cancel'
    }
    $list.Add_SelectedIndexChanged({ $connect.Enabled = $list.SelectedIndex -ge 0 })
    $dialog.Controls.AddRange(@($label, $list, $connect, $cancel))
    $dialog.AcceptButton = $connect
    $dialog.CancelButton = $cancel
    try {
        if ($dialog.ShowDialog() -eq [Windows.Forms.DialogResult]::OK -and $list.SelectedIndex -ge 0) {
            return $Options[$list.SelectedIndex]
        }
    }
    finally {
        $dialog.Dispose()
    }
}

function Read-DirectPort([string] $Status, [string] $CurrentValue) {
    Add-Type -AssemblyName System.Windows.Forms
    $dialog = New-Object Windows.Forms.Form -Property @{
        Text = "휴대폰 미러링 | $($script:deviceName) 포트 직접 입력"
        StartPosition = 'CenterScreen'
        FormBorderStyle = 'FixedDialog'
        ClientSize = [Drawing.Size]::new(520, 200)
        MinimizeBox = $false
        MaximizeBox = $false
    }
    $label = New-Object Windows.Forms.Label -Property @{
        Text = $Status + [Environment]::NewLine + [Environment]::NewLine +
            '휴대폰의 설정 → 개발자 옵션 → 무선 디버깅 기본 화면에서 [IP 주소 및 포트]의 콜론 뒤 숫자만 입력하세요. 페어링 화면의 포트는 별도입니다.'
        Location = [Drawing.Point]::new(12, 12)
        Size = [Drawing.Size]::new(496, 96)
    }
    $portBox = New-Object Windows.Forms.TextBox -Property @{
        Text = $CurrentValue
        Location = [Drawing.Point]::new(12, 115)
        Size = [Drawing.Size]::new(140, 25)
        MaxLength = 5
    }
    $connect = New-Object Windows.Forms.Button -Property @{
        Text = '직접 연결'
        Location = [Drawing.Point]::new(345, 154)
        DialogResult = 'OK'
        Enabled = -not [string]::IsNullOrWhiteSpace($CurrentValue)
    }
    $cancel = New-Object Windows.Forms.Button -Property @{
        Text = '닫기'
        Location = [Drawing.Point]::new(432, 154)
        DialogResult = 'Cancel'
    }
    $portBox.Add_TextChanged({ $connect.Enabled = -not [string]::IsNullOrWhiteSpace($portBox.Text) })
    $dialog.Controls.AddRange(@($label, $portBox, $connect, $cancel))
    $dialog.AcceptButton = $connect
    $dialog.CancelButton = $cancel
    $dialog.ActiveControl = $portBox
    try {
        if ($dialog.ShowDialog() -eq [Windows.Forms.DialogResult]::OK) {
            return $portBox.Text.Trim()
        }
    }
    finally {
        $dialog.Dispose()
    }
}

function Find-DirectTarget {
    $status = if ($adbStatus['devices'] -ne 'ok') {
        'ADB 기기 목록을 읽지 못했습니다. 포트를 입력해 연결을 다시 시도하세요.'
    } elseif ($adbStatus['mdns'] -ne 'ok') {
        'ADB 자동 검색이 응답하지 않았습니다. 현재 연결 포트로 직접 연결하세요.'
    } elseif ($script:sawTargetService) {
        "자동 검색으로 $($script:deviceName)을(를) 찾았으나 연결이 성립하지 않았습니다."
    } else {
        "이 PC에서 $($script:deviceName)의 자동 검색 신호를 받지 못했습니다. PC와 휴대폰이 같은 네트워크인지 확인하세요."
    }
    $value = ''
    while ($true) {
        $value = Read-DirectPort $status $value
        if (-not $value) {
            return
        }
        if ($value -notmatch '^[0-9]{1,5}$' -or [int] $value -lt 1 -or [int] $value -gt 65535) {
            $status = '포트 번호를 1부터 65535 사이의 숫자로 입력하세요.'
            continue
        }
        $endpoint = "$($script:targetIp):$([int] $value)"
        $null = Invoke-LocalAdb "connect $endpoint" 8000
        $connectStatus = $adbStatus['connect']
        $connectMessage = $script:lastAdbMessage
        for ($attempt = 0; $attempt -lt 3; $attempt++) {
            $connected = Get-WirelessDevices | Where-Object { $_ -eq $endpoint } | Select-Object -First 1
            if ($connected) {
                return $connected
            }
            if ($attempt -lt 2) {
                Start-Sleep -Milliseconds 450
            }
        }
        $status = if ($connectMessage -match 'authenticat|unauthorized|pairing') {
            '휴대폰이 이 PC를 인증하지 못했습니다. 무선 디버깅의 페어링된 기기 목록에서 이 PC를 확인하세요.'
        } elseif ($connectMessage -match 'refused|10061') {
            '연결이 거부됐습니다. 휴대폰의 무선 디버깅 기본 화면에서 현재 포트를 다시 확인하세요.'
        } elseif ($connectStatus -eq 'timeout' -or $connectMessage -match 'timed out|10060|unreachable') {
            "연결 응답 시간이 초과됐습니다. PC와 휴대폰의 Wi-Fi가 같은지, 휴대폰 IP가 $($script:deviceName)에 설정한 주소와 같은지 확인하세요."
        } else {
            "입력한 포트에서 $($script:deviceName) 연결을 확인하지 못했습니다. 현재 포트와 페어링 상태를 확인하세요."
        }
    }
}

function Find-WirelessTarget {
    $selectedName = $null
    for ($attempt = 1; $attempt -le 4; $attempt++) {
        $services = @(Get-ConnectServices | Where-Object Address -eq $script:targetIp | Sort-Object Name, Endpoint -Unique)
        if ($services.Count) {
            $script:sawTargetService = $true
        }
        $serviceSerials = @($services | ForEach-Object { "$($_.Name)._adb-tls-connect._tcp" })
        $connected = @(Get-WirelessDevices | Where-Object {
            $_.StartsWith("$($script:targetIp):", [StringComparison]::Ordinal) -or
                $_.TrimEnd('.') -in $serviceSerials
        })
        $discoveredCount = 0
        $options = @(
            if (-not $selectedName) {
                for ($index = 0; $index -lt $connected.Count; $index++) {
                    [pscustomobject] @{ Serial = $connected[$index]; Label = "연결된 기기 $($index + 1)" }
                }
            }
            foreach ($service in $services) {
                $serviceSerial = "$($service.Name)._adb-tls-connect._tcp"
                $existing = $connected | Where-Object {
                    $_ -eq $service.Endpoint -or $_.TrimEnd('.') -eq $serviceSerial
                } | Select-Object -First 1
                if ($selectedName) {
                    if ($service.Name -eq $selectedName) {
                        [pscustomobject] @{ Serial = $existing; Service = $service }
                    }
                } elseif (-not $existing) {
                    $discoveredCount++
                    [pscustomobject] @{ Serial = $null; Service = $service; Label = "발견된 기기 $discoveredCount" }
                }
            }
        )

        if ($options.Count -gt 0) {
            if ($selectedName -and $options.Count -gt 1) {
                throw '선택한 무선 기기에 여러 주소가 응답했습니다. 휴대폰의 무선 디버깅 상태를 확인한 후 다시 실행하세요.'
            }
            $target = Select-Target $options '무선 기기가 여러 대입니다. 대상이 불확실하면 취소하고 다른 휴대폰에서 무선 디버깅을 끈 뒤 다시 실행하세요.'
            if (-not $target) {
                return $null
            }
            if ($target.Serial) {
                return $target.Serial
            }
            $selectedName = $target.Service.Name
            $serviceSerial = "$selectedName._adb-tls-connect._tcp"
            $null = Invoke-LocalAdb "connect $($target.Service.Endpoint)"
            foreach ($serial in (Get-WirelessDevices)) {
                if ($serial -eq $target.Service.Endpoint -or $serial.TrimEnd('.') -eq $serviceSerial) {
                    return $serial
                }
            }
        }
        if ($attempt -lt 4) {
            Start-Sleep -Seconds 2
        }
    }
    Find-DirectTarget
}


function Show-ExistingMirrorWindow([string] $Title) {
    try {
        Add-Type -AssemblyName Microsoft.VisualBasic
        [Microsoft.VisualBasic.Interaction]::AppActivate($Title)
    } catch { }
}

# 레지스트리에서 기기를 찾는다. 기기를 지정하지 않으면 기존 아이콘과 같이 S24U를 쓰고,
# 레지스트리에 없으면 기존 S24U 설정 파일(scrcpy-s24.ps1)로 돌아간다.
function Resolve-MirrorTarget([string] $DeviceId, [string] $BundleDir) {
    Initialize-MirrorRegistry $BundleDir
    if ($DeviceId) {
        if (-not (Test-MirrorDeviceId $DeviceId)) { throw '기기 설정을 찾지 못했습니다. 기기 등록을 확인하세요.' }
        $device = Get-MirrorDevice $DeviceId
        if (-not $device) { throw '기기 설정을 찾지 못했습니다. 기기 등록을 확인하세요.' }
    } else {
        $device = Get-MirrorDevice 's24u'
    }
    if ($device) {
        return [pscustomobject] @{ Id = $device.Id; Name = $device.Name; WifiIp = $device.WifiIp
            Options = @($device.Options); Device = $device }
    }
    $profile = [IO.File]::ReadAllText((Join-Path $BundleDir 'scrcpy-s24.ps1'))
    $field = [regex]::Match($profile, '(?m)^\$defaultIp\s*=\s*''((?:[0-9]{1,3}\.){3}[0-9]{1,3})''\s*$')
    $ip = $null
    if (-not $field.Success -or -not [Net.IPAddress]::TryParse($field.Groups[1].Value, [ref] $ip)) {
        throw 'S24U 설정의 고정 IPv4 주소를 읽지 못했습니다. 기존 S24U 설정을 확인하세요.'
    }
    [pscustomobject] @{ Id = 's24u'; Name = 'S24U'; WifiIp = $ip.ToString(); Options = @(Get-S24UMirrorOptions); Device = $null }
}

function Invoke-MirrorLaunch([string] $DeviceId = '', [scriptblock] $PortLookup = $null) {
    $script:adbPath = Join-Path $PSScriptRoot 'adb.exe'
    $script:scrcpyPath = Join-Path $PSScriptRoot 'scrcpy.exe'
    $script:adbStatus = @{}
    $script:lastAdbMessage = ''
    $script:sawTargetService = $false
    if (-not $PortLookup) { $PortLookup = { param($wifi, $device) Get-NotiFlowMirrorPort $wifi $device } }
    $target = Resolve-MirrorTarget $DeviceId $PSScriptRoot
    $script:deviceName = $target.Name
    $script:targetIp = $target.WifiIp
    $title = "휴대폰 미러링 - $($target.Name)"
    $lock = Enter-MirrorDeviceLock $target.Id
    if (-not $lock) {
        Show-ExistingMirrorWindow $title
        return 0
    }
    try {
        $serial = $null
        $port = & $PortLookup $script:targetIp $target.Device
        if ($port) {
            $endpoint = "$($script:targetIp):$port"
            $serial = Get-WirelessDevices | Where-Object { $_ -ceq $endpoint } | Select-Object -First 1
            if (-not $serial) {
                $null = Invoke-LocalAdb "connect $endpoint" 8000
                $serial = Get-WirelessDevices | Where-Object { $_ -ceq $endpoint } | Select-Object -First 1
            }
        }
        if (-not $serial) { $serial = Find-WirelessTarget }
        if (-not $serial) { return 0 }
        $env:ADB = $script:adbPath
        $arguments = @("--serial=$serial", "--window-title=`"$title`"") + @($target.Options)
        $mirror = Start-LocalProcess $script:scrcpyPath ($arguments -join ' ')
        try {
            $stdout = $mirror.StandardOutput.BaseStream.CopyToAsync([IO.Stream]::Null)
            $stderr = $mirror.StandardError.BaseStream.CopyToAsync([IO.Stream]::Null)
            $mirror.WaitForExit()
            if ($mirror.ExitCode -ne 0) {
                throw '미러링이 종료되었습니다. 휴대폰 잠금을 풀고 무선 디버깅과 네트워크 연결 상태를 확인한 뒤 다시 실행하세요.'
            }
        }
        finally {
            $mirror.Dispose()
        }
        return 0
    }
    finally {
        Exit-MirrorDeviceLock $lock
    }
}
