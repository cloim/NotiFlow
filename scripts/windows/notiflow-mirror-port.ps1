$NotiFlowMirrorConfig = Join-Path ([Environment]::GetFolderPath('LocalApplicationData')) 'NotiFlow\Mirror\pc.clixml'

function Test-TailnetAddress([string] $Value) {
    $ip = $null
    if (-not [Net.IPAddress]::TryParse($Value, [ref] $ip) -or $ip.ToString() -cne $Value) { return $false }
    $bytes = $ip.GetAddressBytes()
    $bytes.Length -eq 4 -and $bytes[0] -eq 100 -and $bytes[1] -ge 64 -and $bytes[1] -le 127
}

function Get-NotiFlowMirrorPort([string] $WifiAddress) {
    if (-not (Test-Path -LiteralPath $NotiFlowMirrorConfig -PathType Leaf)) { return }
    try {
        $credential = Import-Clixml -LiteralPath $NotiFlowMirrorConfig
        if ($credential -isnot [Management.Automation.PSCredential]) { return }
        $phone = $credential.UserName
        if (-not (Test-TailnetAddress $phone)) { return }
        $routeInfo = @(Find-NetRoute -RemoteIPAddress $phone -ErrorAction Stop)
        $source = $routeInfo | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_NetIPAddress' } | Select-Object -First 1
        $route = $routeInfo | Where-Object { $_.CimClass.CimClassName -eq 'MSFT_NetRoute' } | Select-Object -First 1
        if (-not $source -or -not $route -or $source.InterfaceIndex -ne $route.InterfaceIndex -or
            $route.NextHop -ne '0.0.0.0' -or -not (Test-TailnetAddress $source.IPAddress)) { return }
        $adapter = Get-NetAdapter -InterfaceIndex $route.InterfaceIndex -IncludeHidden -ErrorAction Stop
        if ($adapter.Status -ne 'Up' -or $adapter.InterfaceDescription -notmatch '^Tailscale(?: Tunnel)?$') { return }
        $code = $credential.GetNetworkCredential().Password
        if ($code -cnotmatch '^[a-f0-9]{48}$' -or $WifiAddress -cnotmatch '^(?:0|[1-9][0-9]{0,2})(?:\.(?:0|[1-9][0-9]{0,2})){3}$') { return }
        $curl = Join-Path $env:SystemRoot 'System32\curl.exe'
        if (-not (Test-Path -LiteralPath $curl -PathType Leaf)) { return }
        # The code travels through the child's environment, never its command line.
        $info = New-Object Diagnostics.ProcessStartInfo -Property @{
            FileName = $curl
            Arguments = ('--silent --noproxy * --interface {0} --connect-timeout 2 --max-time 6 --max-filesize 8 ' +
                '--variable %NOTIFLOW_MIRROR_CODE --expand-header "Authorization: Bearer {{{{NOTIFLOW_MIRROR_CODE}}}}" ' +
                '--header "X-NotiFlow-Wifi: {1}" --write-out \n%{{http_code}} http://{2}:8187/mirror/port') -f $source.IPAddress, $WifiAddress, $phone
            UseShellExecute = $false
            CreateNoWindow = $true
            RedirectStandardOutput = $true
        }
        $info.EnvironmentVariables['NOTIFLOW_MIRROR_CODE'] = $code
        $code = $null
        $process = [Diagnostics.Process]::Start($info)
        try {
            if (-not $process.WaitForExit(8000)) { $process.Kill(); return }
            $exitCode = $process.ExitCode
            $response = $process.StandardOutput.ReadToEnd() -split "`n"
        } finally {
            $process.Dispose()
        }
        $lines = @($response)
        if ($exitCode -eq 0 -and $lines.Count -eq 2 -and $lines[1] -ceq '200' -and $lines[0] -cmatch '^[0-9]{1,5}$') {
            $port = [int] $lines[0]
            if ($port -gt 0 -and $port -le 65535) { return $port }
        }
    }
    catch {
        # The bundled launcher retains the direct-connect path.
    }
}
