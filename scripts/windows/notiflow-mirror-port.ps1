. (Join-Path $PSScriptRoot 'notiflow-mirror-registry.ps1')

# 단일 기기 시절 설정. 레지스트리로 옮기기 전의 호환 경로로만 남겨 둔다.
$NotiFlowMirrorConfig = Join-Path (Get-MirrorRoot) 'pc.clixml'

# 휴대폰의 Tailscale 주소로 가는 경로가 실행 중인 Tailscale 인터페이스인지 확인하고, 그 인터페이스의 PC 주소를 반환한다.
function Get-MirrorTailnetSource([string] $Phone) {
    $routeInfo = @(Find-NetRoute -RemoteIPAddress $Phone -ErrorAction Stop)
    $source = $routeInfo | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_NetIPAddress' } | Select-Object -First 1
    $route = $routeInfo | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_NetRoute' } | Select-Object -First 1
    if (-not $source -or -not $route -or $source.InterfaceIndex -ne $route.InterfaceIndex -or
        $route.NextHop -ne '0.0.0.0' -or -not (Test-TailnetAddress $source.IPAddress)) { return }
    $adapter = Get-NetAdapter -InterfaceIndex $route.InterfaceIndex -IncludeHidden -ErrorAction Stop
    if ($adapter.Status -ne 'Up' -or $adapter.InterfaceDescription -notmatch '^Tailscale(?: Tunnel)?$') { return }
    $source.IPAddress
}

# 연결 코드는 자식 프로세스 환경변수로만 넘기고 명령줄에는 남기지 않는다. 응답은 200과 1~5자리 숫자만 받는다.
function Invoke-MirrorPortRequest([string] $Url, [string] $Source, [string] $WifiAddress, [string] $Code) {
    if ($Code -cnotmatch '^[a-f0-9]{48}$' -or $WifiAddress -cnotmatch '^(?:0|[1-9][0-9]{0,2})(?:\.(?:0|[1-9][0-9]{0,2})){3}$') { return }
    if ($Url -cnotmatch '^http://(?:0|[1-9][0-9]{0,2})(?:\.(?:0|[1-9][0-9]{0,2})){3}:[0-9]{1,5}/mirror/port$') { return }
    if ($Source -and $Source -cnotmatch '^(?:0|[1-9][0-9]{0,2})(?:\.(?:0|[1-9][0-9]{0,2})){3}$') { return }
    $curl = Join-Path $env:SystemRoot 'System32\curl.exe'
    if (-not (Test-Path -LiteralPath $curl -PathType Leaf)) { return }
    $interface = if ($Source) { "--interface $Source " } else { '' }
    $info = New-Object Diagnostics.ProcessStartInfo -Property @{
        FileName = $curl
        Arguments = ('--silent --noproxy * {0}--connect-timeout 2 --max-time 6 --max-filesize 8 ' +
            '--variable %NOTIFLOW_MIRROR_CODE --expand-header "Authorization: Bearer {{{{NOTIFLOW_MIRROR_CODE}}}}" ' +
            '--header "X-NotiFlow-Wifi: {1}" --write-out \n%{{http_code}} {2}') -f $interface, $WifiAddress, $Url
        UseShellExecute = $false
        CreateNoWindow = $true
        RedirectStandardOutput = $true
    }
    $info.EnvironmentVariables['NOTIFLOW_MIRROR_CODE'] = $Code
    $process = [Diagnostics.Process]::Start($info)
    try {
        if (-not $process.WaitForExit(8000)) { $process.Kill(); return }
        $exitCode = $process.ExitCode
        $lines = @($process.StandardOutput.ReadToEnd() -split "`n")
    } finally {
        $process.Dispose()
    }
    if ($exitCode -eq 0 -and $lines.Count -eq 2 -and $lines[1] -ceq '200' -and $lines[0] -cmatch '^[0-9]{1,5}$') {
        $port = [int] $lines[0]
        if ($port -gt 0 -and $port -le 65535) { return $port }
    }
}

# 기기 하나의 현재 무선 디버깅 포트를 조회한다. 실패하면 아무것도 반환하지 않고 런처가 기존 경로로 이어 간다.
function Get-NotiFlowMirrorPort([string] $WifiAddress, $Device = $null) {
    try {
        if ($Device) {
            $phone = $Device.TailscaleIp
            $code = Get-MirrorDeviceCode $Device
            if ($WifiAddress -cne $Device.WifiIp) { return }
        } else {
            if (-not (Test-Path -LiteralPath $NotiFlowMirrorConfig -PathType Leaf)) { return }
            $credential = Import-Clixml -LiteralPath $NotiFlowMirrorConfig
            if ($credential -isnot [Management.Automation.PSCredential]) { return }
            $phone = $credential.UserName
            $code = $credential.GetNetworkCredential().Password
        }
        if (-not (Test-TailnetAddress $phone)) { return }
        $source = Get-MirrorTailnetSource $phone
        if (-not $source) { return }
        Invoke-MirrorPortRequest "http://${phone}:8187/mirror/port" $source $WifiAddress $code
    }
    catch {
        # 실패하면 기존 연결 경로가 이어진다.
    }
}
