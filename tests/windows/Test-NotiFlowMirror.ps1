# NotiFlow PC 미러링 다중 기기 스크립트 테스트. 실제 휴대폰, adb, scrcpy 없이 가짜 실행 파일로 검증한다.
#   powershell.exe -NoProfile -STA -File tests\windows\Test-NotiFlowMirror.ps1
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$source = Join-Path $repo 'scripts\windows'
$work = Join-Path ([IO.Path]::GetTempPath()) ("notiflow-mirror-test-" + [Guid]::NewGuid().ToString('N'))
$null = New-Item -ItemType Directory -Path $work
$env:NOTIFLOW_MIRROR_HOME = Join-Path $work 'home'
$script:failures = 0
$script:checks = 0

function Assert([bool] $Condition, [string] $Message) {
    $script:checks++
    if ($Condition) { Write-Host "  ok   $Message" } else { $script:failures++; Write-Host "  FAIL $Message" -ForegroundColor Red }
}
function Section([string] $Title) { Write-Host "`n== $Title" }
function Assert-Throws([scriptblock] $Block, [string] $Message) {
    $threw = $false
    try { & $Block } catch { $threw = $true }
    Assert $threw $Message
}

. (Join-Path $source 'notiflow-mirror-registry.ps1')

$codeA = ('a1' * 24)
$codeB = ('b2' * 24)
$fixtureLegacyCode = ('c3' * 24)

try {
    # ---------------------------------------------------------------- 레지스트리 이전
    Section '기존 단일 기기 설정을 s24u로 이전'
    $bundle = Join-Path $work 'bundle'
    $null = New-Item -ItemType Directory -Path $bundle, $env:NOTIFLOW_MIRROR_HOME
    [IO.File]::WriteAllText((Join-Path $bundle 'scrcpy-s24.ps1'), "`$defaultIp = '192.0.2.11'`r`n")
    $legacyPath = Join-Path $env:NOTIFLOW_MIRROR_HOME 'pc.clixml'
    [Management.Automation.PSCredential]::new('100.64.1.10', (ConvertTo-SecureString $fixtureLegacyCode -AsPlainText -Force)) |
        Export-Clixml -LiteralPath $legacyPath
    $legacyHash = (Get-FileHash $legacyPath).Hash
    Assert (@(Get-MirrorDevices).Count -eq 0) '이전 전에는 등록된 기기가 없다'
    Initialize-MirrorRegistry $bundle
    $s24u = Get-MirrorDevice 's24u'
    Assert ($null -ne $s24u) '이전 후 s24u 기기가 생긴다'
    Assert ($s24u.Name -ceq 'S24U' -and $s24u.TailscaleIp -ceq '100.64.1.10' -and $s24u.WifiIp -ceq '192.0.2.11') 'S24U 이름, Tailscale 주소, Wi-Fi 고정 IP를 옮긴다'
    Assert (($s24u.Options -join ' ') -ceq ((Get-S24UMirrorOptions) -join ' ') -and $s24u.Options.Count -eq 8) 'S24U 옵션 8개를 그대로 옮긴다'
    Assert ((Get-MirrorDeviceCode $s24u) -ceq $fixtureLegacyCode) '연결 코드를 그대로 옮긴다'
    Assert ((Get-FileHash $legacyPath).Hash -eq $legacyHash) '원본 pc.clixml은 변경하지 않는다'
    Assert (@(Get-ChildItem (Join-Path $env:NOTIFLOW_MIRROR_HOME 'backup') -Filter 'pc.*.clixml').Count -eq 1) '원본을 backup 폴더에 복사해 둔다'
    $raw = Get-Content (Get-MirrorDevicePath 's24u') -Raw
    Assert ($raw -notmatch [regex]::Escape($fixtureLegacyCode)) '기기 파일에 코드가 평문으로 남지 않는다'
    Assert ($raw -match '<SS N="Code">01000000d08c9ddf') '코드는 Windows 사용자 DPAPI로 보호된다'
    Initialize-MirrorRegistry $bundle
    Assert (@(Get-ChildItem (Join-Path $env:NOTIFLOW_MIRROR_HOME 'backup')).Count -eq 1) '이전은 한 번만 수행한다(멱등)'
    Remove-MirrorDevice 's24u'
    Initialize-MirrorRegistry $bundle
    Assert ($null -eq (Get-MirrorDevice 's24u')) '삭제한 s24u는 다시 살아나지 않는다'

    # ---------------------------------------------------------------- 기기별 설정 분리
    Section '기기별 설정 분리와 검증'
    $a = Save-MirrorDevice @{ Name = 'A90'; TailscaleIp = '100.64.2.20'; WifiIp = '192.0.2.12'; Code = $codeA; Options = @() }
    $b = Save-MirrorDevice @{ Name = 'Tab S9'; TailscaleIp = '100.64.3.30'; WifiIp = '192.0.2.13'; Code = $codeB; Options = @('--max-fps=30') }
    Assert ($a.Id -ceq 'a90' -and $b.Id -ceq 'tab-s9') '이름에서 기기 ID를 만든다'
    Assert ($a.Options.Count -eq 0) '새 기기는 옵션 없이(scrcpy 기본값) 시작한다'
    Assert ((Get-MirrorDeviceCode $a) -ceq $codeA -and (Get-MirrorDeviceCode $b) -ceq $codeB) '기기마다 독립된 코드를 저장한다'
    $a2 = Save-MirrorDevice @{ Id = 'a90'; Name = 'A90'; TailscaleIp = '100.64.2.20'; WifiIp = '192.0.2.12'; Options = @('--no-audio', '--max-size=1280') } -Update
    Assert (($a2.Options -join ' ') -ceq '--no-audio --max-size=1280') '기기 옵션을 수정할 수 있다'
    Assert ((Get-MirrorDeviceCode $a2) -ceq $codeA) '수정할 때 코드를 비우면 기존 코드를 유지한다'
    Assert (((Get-MirrorDevice 'tab-s9').Options -join ' ') -ceq '--max-fps=30') '한 기기의 수정이 다른 기기 옵션을 바꾸지 않는다'
    Assert ((Get-MirrorDeviceCode (Get-MirrorDevice 'tab-s9')) -ceq $codeB) '한 기기의 수정이 다른 기기 코드를 바꾸지 않는다'
    Assert (@(Get-MirrorDevices).Count -eq 2) '목록에는 등록한 두 기기만 있다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'A90'; TailscaleIp = '100.64.9.9'; WifiIp = '192.0.2.99'; Code = $codeA; Options = @() } } '같은 이름은 거부한다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'X'; TailscaleIp = '100.64.2.20'; WifiIp = '192.0.2.99'; Code = $codeA; Options = @() } } '같은 Tailscale 주소는 거부한다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'Y'; TailscaleIp = '100.64.9.9'; WifiIp = '192.0.2.12'; Code = $codeA; Options = @() } } '같은 Wi-Fi 주소는 거부한다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'Z'; TailscaleIp = '10.0.0.5'; WifiIp = '192.0.2.50'; Code = $codeA; Options = @() } } 'Tailscale 대역이 아닌 주소는 거부한다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'Z'; TailscaleIp = '100.64.9.9'; WifiIp = '127.0.0.1'; Code = $codeA; Options = @() } } '루프백 Wi-Fi 주소는 거부한다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'Z'; TailscaleIp = '100.64.9.9'; WifiIp = '192.0.2.50'; Code = 'short'; Options = @() } } '형식이 틀린 코드는 거부한다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'Z'; TailscaleIp = '100.64.9.9'; WifiIp = '192.0.2.50'; Options = @() } } '새 기기는 코드가 필수다'
    Assert-Throws { Save-MirrorDevice @{ Name = 'a"b'; TailscaleIp = '100.64.9.9'; WifiIp = '192.0.2.50'; Code = $codeA; Options = @() } } '따옴표가 든 이름은 거부한다'
    foreach ($bad in '--serial=abc', '-s', '--tcpip=1.2.3.4', '--window-title=x', '--select-usb', '--push-target=/x', 'notanoption', '--opt;calc') {
        Assert-Throws { ConvertTo-MirrorOptionList $bad } "기기 선택이나 위험한 옵션은 거부한다: $bad"
    }
    Assert ((ConvertTo-MirrorOptionList '--max-size=1024 -S --no-audio').Count -eq 3) '정상 옵션은 허용한다'
    Remove-MirrorDevice 'tab-s9'
    Assert ($null -eq (Get-MirrorDevice 'tab-s9') -and $null -ne (Get-MirrorDevice 'a90')) '한 기기를 삭제해도 다른 기기는 남는다'
    Assert-Throws { Get-MirrorDevicePath '..\evil' } '경로를 벗어나는 기기 ID는 거부한다'

    # ---------------------------------------------------------------- 중복 실행 방지 뮤텍스
    Section '같은 기기 중복 실행 방지'
    $holder = Start-Process powershell.exe -PassThru -WindowStyle Hidden -ArgumentList '-NoProfile', '-Command',
        ". '$source\notiflow-mirror-registry.ps1'; `$m = Enter-MirrorDeviceLock 'locktest-a'; Start-Sleep 6; Exit-MirrorDeviceLock `$m"
    Start-Sleep 2
    $lockA = Enter-MirrorDeviceLock 'locktest-a'
    Assert ($null -eq $lockA) '다른 프로세스가 쓰는 기기는 잠글 수 없다'
    $lockB = Enter-MirrorDeviceLock 'locktest-b'
    Assert ($null -ne $lockB) '다른 기기는 동시에 잠글 수 있다'
    Exit-MirrorDeviceLock $lockB
    $holder.WaitForExit()
    $lockA = Enter-MirrorDeviceLock 'locktest-a'
    Assert ($null -ne $lockA) '실행이 끝나면 같은 기기를 다시 잠글 수 있다'
    Exit-MirrorDeviceLock $lockA

    # ---------------------------------------------------------------- 포트 조회 요청
    Section '포트 조회 요청(기기별 코드, 응답 검증)'
    . (Join-Path $source 'notiflow-mirror-port.ps1')
    $listener = [Net.HttpListener]::new()
    $httpPort = Get-Random -Minimum 20000 -Maximum 40000
    $listener.Prefixes.Add("http://127.0.0.1:$httpPort/")
    $listener.Start()
    $replies = [Collections.Concurrent.ConcurrentQueue[string]]::new()
    $serverState = [hashtable]::Synchronized(@{ Code = $codeA; Wifi = '192.0.2.12'; Reply = '37021'; Seen = 0 })
    $pool = [runspacefactory]::CreateRunspace(); $pool.Open()
    $pool.SessionStateProxy.SetVariable('listener', $listener); $pool.SessionStateProxy.SetVariable('state', $serverState)
    $worker = [powershell]::Create(); $worker.Runspace = $pool
    $null = $worker.AddScript({
        while ($listener.IsListening) {
            try { $context = $listener.GetContext() } catch { break }
            $state.Seen++
            $auth = $context.Request.Headers['Authorization']; $wifi = $context.Request.Headers['X-NotiFlow-Wifi']
            if ($context.Request.Url.AbsolutePath -ne '/mirror/port') { $status = 404; $body = '' }
            elseif ($auth -ne "Bearer $($state.Code)") { $status = 401; $body = '' }
            elseif ($wifi -ne $state.Wifi) { $status = 400; $body = '' }
            else { $status = 200; $body = $state.Reply }
            $bytes = [Text.Encoding]::ASCII.GetBytes($body)
            $context.Response.StatusCode = $status; $context.Response.ContentLength64 = $bytes.Length
            $context.Response.OutputStream.Write($bytes, 0, $bytes.Length); $context.Response.Close()
        }
    }).BeginInvoke()
    $url = "http://127.0.0.1:$httpPort/mirror/port"
    Assert ((Invoke-MirrorPortRequest $url '' '192.0.2.12' $codeA) -eq 37021) '올바른 코드와 Wi-Fi 주소면 포트를 받는다'
    Assert ($null -eq (Invoke-MirrorPortRequest $url '' '192.0.2.12' $codeB)) '다른 기기의 코드로는 포트를 받지 못한다'
    Assert ($null -eq (Invoke-MirrorPortRequest $url '' '192.0.2.99' $codeA)) '다른 Wi-Fi 주소는 거부된다'
    $serverState.Reply = '99999999'; Assert ($null -eq (Invoke-MirrorPortRequest $url '' '192.0.2.12' $codeA)) '길이가 긴 응답은 버린다'
    $serverState.Reply = '70000'; Assert ($null -eq (Invoke-MirrorPortRequest $url '' '192.0.2.12' $codeA)) '범위를 넘는 포트는 버린다'
    $serverState.Reply = 'abc'; Assert ($null -eq (Invoke-MirrorPortRequest $url '' '192.0.2.12' $codeA)) '숫자가 아닌 응답은 버린다'
    $serverState.Reply = '37021'
    $serverState.Code = $codeB; $serverState.Wifi = '192.0.2.13'; $serverState.Reply = '41555'
    Assert ((Invoke-MirrorPortRequest $url '' '192.0.2.13' $codeB) -eq 41555) '두 번째 기기는 자기 코드와 주소로 자기 포트를 받는다'
    Assert ($null -eq (Invoke-MirrorPortRequest $url '' '192.0.2.13' $codeA)) '첫 번째 기기의 코드는 두 번째 기기에 통하지 않는다'
    $seen = $serverState.Seen
    Assert ($null -eq (Invoke-MirrorPortRequest 'http://example.com:80/mirror/port' '' '192.0.2.13' $codeB)) '호스트 이름 주소는 요청하지 않는다'
    Assert ($null -eq (Invoke-MirrorPortRequest 'http://127.0.0.1:1/other' '' '192.0.2.13' $codeB) -and $serverState.Seen -eq $seen) '다른 경로는 요청하지 않는다'
    Assert ($null -eq (Invoke-MirrorPortRequest $url '' '192.0.2.13' 'ZZ')) '형식이 틀린 코드로는 요청하지 않는다'
    $listener.Stop(); $listener.Close(); $worker.Stop(); $pool.Dispose()
    Assert ($null -eq (Get-NotiFlowMirrorPort '192.0.2.99' (Get-MirrorDevice 'a90'))) '기기 설정과 다른 Wi-Fi 주소로는 조회하지 않는다'

    # ---------------------------------------------------------------- 가짜 adb/scrcpy로 동시 실행
    Section '두 기기 동시 실행 경로(가짜 adb, scrcpy)'
    $stubBundle = Join-Path $work 'stub'
    $null = New-Item -ItemType Directory -Path $stubBundle
    $csc = Join-Path $env:windir 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
    $adbSource = @'
using System; using System.IO; using System.Threading;
static class P { static int Main(string[] a) {
  string dir = AppDomain.CurrentDomain.BaseDirectory, state = Path.Combine(dir, "adb-state.txt");
  if (a.Length > 0 && a[0] == "devices") { Console.WriteLine("List of devices attached");
    for (int i = 0; i < 20; i++) { try { if (File.Exists(state)) foreach (var l in File.ReadAllLines(state)) Console.WriteLine(l + "\tdevice"); break; } catch { Thread.Sleep(20); } }
    return 0; }
  if (a.Length > 1 && a[0] == "connect") { for (int i = 0; i < 50; i++) { try { using (var f = new FileStream(state, FileMode.Append, FileAccess.Write, FileShare.Read)) using (var w = new StreamWriter(f)) w.WriteLine(a[1]); break; } catch { Thread.Sleep(20); } }
    Console.WriteLine("connected to " + a[1]); return 0; }
  if (a.Length > 1 && a[0] == "mdns") { string m = Path.Combine(dir, "mdns.txt"); Console.WriteLine("List of discovered mdns services"); if (File.Exists(m)) foreach (var l in File.ReadAllLines(m)) Console.WriteLine(l); return 0; }
  return 0; } }
'@
    $scrcpySource = @'
using System; using System.IO; using System.Threading; using System.Diagnostics;
static class P { static int Main(string[] a) {
  string dir = AppDomain.CurrentDomain.BaseDirectory; int pid = Process.GetCurrentProcess().Id;
  string log = Path.Combine(dir, "scrcpy-" + pid + ".log"); var start = DateTime.UtcNow;
  File.WriteAllText(log, "CMD=" + Environment.CommandLine + "\nADB=" + Environment.GetEnvironmentVariable("ADB") + "\nSTART=" + start.Ticks + "\n");
  Thread.Sleep(3500); File.AppendAllText(log, "END=" + DateTime.UtcNow.Ticks + "\n"); return 0; } }
'@
    [IO.File]::WriteAllText("$work\adb.cs", $adbSource); [IO.File]::WriteAllText("$work\scrcpy.cs", $scrcpySource)
    & $csc /nologo /target:exe "/out:$stubBundle\adb.exe" "$work\adb.cs" | Out-Null
    & $csc /nologo /target:exe "/out:$stubBundle\scrcpy.exe" "$work\scrcpy.cs" | Out-Null
    foreach ($f in 'notiflow-mirror-registry.ps1', 'notiflow-mirror-port.ps1', 'notiflow-mirror-launch.ps1', 'wireless-mirror.ps1') { Copy-Item (Join-Path $source $f) $stubBundle }
    [IO.File]::WriteAllText("$stubBundle\scrcpy-s24.ps1", "`$defaultIp = '192.0.2.11'`r`n")
    # 등록: S24U(이전 설정, 옵션 8개)와 A90(옵션 2개). 별도 홈을 쓴다.
    $env:NOTIFLOW_MIRROR_HOME = Join-Path $work 'home2'
    $null = New-Item -ItemType Directory -Path $env:NOTIFLOW_MIRROR_HOME
    [Management.Automation.PSCredential]::new('100.64.1.10', (ConvertTo-SecureString $fixtureLegacyCode -AsPlainText -Force)) |
        Export-Clixml -LiteralPath (Join-Path $env:NOTIFLOW_MIRROR_HOME 'pc.clixml')
    Initialize-MirrorRegistry $stubBundle
    $null = Save-MirrorDevice @{ Name = 'A90'; TailscaleIp = '100.64.2.20'; WifiIp = '192.0.2.12'; Code = $codeA; Options = @('--no-audio', '--max-size=1280') }
    function Start-Launch([string] $Body) {
        Start-Process powershell.exe -PassThru -WindowStyle Hidden -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command',
            ". '$stubBundle\notiflow-mirror-launch.ps1'; $Body"
    }
    function Reset-Stub { Get-ChildItem $stubBundle -Filter 'scrcpy-*.log' | Remove-Item -Force; Remove-Item "$stubBundle\adb-state.txt", "$stubBundle\mdns.txt" -Force -ErrorAction SilentlyContinue }
    function Get-ScrcpyLogs {
        foreach ($file in Get-ChildItem $stubBundle -Filter 'scrcpy-*.log') {
            $text = Get-Content $file.FullName -Raw -Encoding UTF8
            [pscustomobject] @{ Text = $text; Start = [long] ([regex]::Match($text, 'START=(\d+)').Groups[1].Value)
                End = [long] ([regex]::Match($text, 'END=(\d+)').Groups[1].Value) }
        }
    }
    # 1) 두 기기를 거의 동시에 연다. 각자 자기 포트를 받는다.
    Reset-Stub
    $p1 = Start-Launch "Invoke-MirrorLaunch 's24u' { param(`$w, `$d) 40001 }"
    $p2 = Start-Launch "Invoke-MirrorLaunch 'a90' { param(`$w, `$d) 40002 }"
    $p1.WaitForExit(); $p2.WaitForExit()
    $logs = @(Get-ScrcpyLogs)
    Assert ($logs.Count -eq 2) '두 기기가 각각 scrcpy를 한 번씩 실행한다'
    $s = $logs | Where-Object { $_.Text -match '--serial=192\.0\.2\.11:40001' }
    $x = $logs | Where-Object { $_.Text -match '--serial=192\.0\.2\.12:40002' }
    Assert ($s -and $x) '각 기기가 자기 Wi-Fi 주소와 자기 포트로 시리얼을 고정한다'
    Assert ($s -and $s.Text -notmatch '192\.0\.2\.12' -and $x -and $x.Text -notmatch '192\.0\.2\.11') '한 기기의 실행에 다른 기기의 주소가 섞이지 않는다'
    Assert ($s -and $s.Text -match '--max-size=1024 --video-bit-rate=2M --max-fps=45 --no-audio --keyboard=uhid -S --screen-off-timeout=1800 --power-off-on-close') 'S24U는 기존 옵션 8개를 같은 순서로 쓴다'
    Assert ($x -and $x.Text -match '--no-audio --max-size=1280' -and $x.Text -notmatch '--max-fps=45') 'A90은 자기 옵션만 쓴다'
    Assert ($s -and $s.Text -match '--window-title="휴대폰 미러링 - S24U"' -and $x.Text -match '--window-title="휴대폰 미러링 - A90"') '창 제목에 기기 이름이 들어간다'
    Assert ($s -and $x -and $s.Start -lt $x.End -and $x.Start -lt $s.End) '두 scrcpy가 시간상 겹쳐 동시에 실행된다'
    $state = @(Get-Content "$stubBundle\adb-state.txt")
    Assert ($state.Count -eq 2 -and $state -contains '192.0.2.11:40001' -and $state -contains '192.0.2.12:40002') '각 기기가 자기 endpoint만 adb connect 한다'
    # 2) 같은 기기를 동시에 두 번 연다.
    Reset-Stub
    $p1 = Start-Launch "Invoke-MirrorLaunch 'a90' { param(`$w, `$d) 40002 }"
    Start-Sleep -Milliseconds 1200
    $p2 = Start-Launch "Invoke-MirrorLaunch 'a90' { param(`$w, `$d) 40002 }"
    $p1.WaitForExit(); $p2.WaitForExit()
    Assert (@(Get-ScrcpyLogs).Count -eq 1) '같은 기기 아이콘을 두 번 눌러도 scrcpy는 하나만 실행한다'
    Assert (@(Get-Content "$stubBundle\adb-state.txt").Count -eq 1) '두 번째 실행은 adb connect도 하지 않는다'
    # 3) 한 기기만 포트 조회에 실패: 그 기기만 수동 포트 입력, 다른 기기는 자동
    Reset-Stub
    $p1 = Start-Launch "function Read-DirectPort { '40077' }; Invoke-MirrorLaunch 'a90' { param(`$w, `$d) `$null }"
    $p2 = Start-Launch "Invoke-MirrorLaunch 's24u' { param(`$w, `$d) 40001 }"
    $p1.WaitForExit(); $p2.WaitForExit()
    $logs = @(Get-ScrcpyLogs)
    Assert ($logs.Count -eq 2) '한 기기의 조회 실패가 다른 기기를 막지 않는다'
    Assert (@($logs | Where-Object { $_.Text -match '--serial=192\.0\.2\.12:40077' }).Count -eq 1) '조회에 실패한 기기만 수동 포트 입력 경로를 쓴다'
    Assert (@($logs | Where-Object { $_.Text -match '--serial=192\.0\.2\.11:40001' }).Count -eq 1) '조회에 성공한 기기는 자동 포트로 연결한다'
    # 4) 조회 실패 시 기존 자동 검색(mdns)으로 이어진다. 다른 기기의 서비스는 무시한다.
    Reset-Stub
    [IO.File]::WriteAllText("$stubBundle\mdns.txt", "adb-A90 _adb-tls-connect._tcp 192.0.2.12:40088`nadb-OTHER _adb-tls-connect._tcp 192.0.2.77:40099`n")
    $p1 = Start-Launch "Invoke-MirrorLaunch 'a90' { param(`$w, `$d) `$null }"
    $p1.WaitForExit()
    $logs = @(Get-ScrcpyLogs)
    Assert ($logs.Count -eq 1 -and $logs[0].Text -match '--serial=192\.0\.2\.12:40088') '조회 실패 시 자기 Wi-Fi 주소의 mdns 서비스로 이어진다'
    # 5) 기기를 지정하지 않으면 기존 S24U 아이콘과 같다
    Reset-Stub
    $p1 = Start-Launch "Invoke-MirrorLaunch '' { param(`$w, `$d) 40001 }"
    $p1.WaitForExit()
    $logs = @(Get-ScrcpyLogs)
    Assert ($logs.Count -eq 1 -and $logs[0].Text -match '--serial=192\.0\.2\.11:40001' -and $logs[0].Text -match 'S24U') '기기를 지정하지 않으면 s24u로 실행한다(기존 아이콘 호환)'
    # 6) 레지스트리가 없는 기존 번들도 동작한다
    $legacyHome = Join-Path $work 'home3'; $null = New-Item -ItemType Directory -Path $legacyHome
    $env:NOTIFLOW_MIRROR_HOME = $legacyHome
    Reset-Stub
    $p1 = Start-Launch "Invoke-MirrorLaunch '' { param(`$w, `$d) 40001 }"
    $p1.WaitForExit()
    $logs = @(Get-ScrcpyLogs)
    Assert ($logs.Count -eq 1 -and $logs[0].Text -match '--serial=192\.0\.2\.11:40001' -and $logs[0].Text -match '--max-fps=45') '레지스트리가 없으면 기존 S24U 설정 파일로 실행한다'
    Reset-Stub
    $p1 = Start-Launch "Invoke-MirrorLaunch 'nope' { param(`$w, `$d) 1 }"
    $p1.WaitForExit()
    Assert (@(Get-ScrcpyLogs).Count -eq 0 -and $p1.ExitCode -ne 0) '등록되지 않은 기기 ID는 실행하지 않는다'
    $env:NOTIFLOW_MIRROR_HOME = Join-Path $work 'home2'

    # ---------------------------------------------------------------- 등록 도구와 바로가기
    Section '등록 도구와 바로가기'
    Copy-Item (Join-Path $source 'launcher\NotiFlowMirror.cs') $stubBundle
    $folders = @((Join-Path $work 'desktop'), (Join-Path $work 'programs'), (Join-Path $work 'TaskBar'))
    $null = New-Item -ItemType Directory -Path $folders[0], $folders[2]
    . (Join-Path $source 'Setup-NotiFlowMirror.ps1')
    $saved = Invoke-MirrorSetupSave $stubBundle @{ Name = 'Tab S9'; TailscaleIp = '100.64.3.30'; WifiIp = '192.0.2.13'; Code = $codeB; OptionsText = '--max-fps=30' } -Folders $folders
    Assert (Test-Path "$stubBundle\NotiFlowMirror.exe") '등록할 때 숨김 런처를 만든다'
    $lnkName = Get-MirrorShortcutName 'Tab S9'
    $shell = New-Object -ComObject WScript.Shell
    $made = @($folders | Where-Object { Test-Path (Join-Path $_ $lnkName) })
    Assert ($made.Count -eq 3) '바탕화면, 시작 메뉴, 작업표시줄 폴더에 바로가기를 만든다'
    $link = $shell.CreateShortcut((Join-Path $folders[0] $lnkName))
    Assert ($link.TargetPath -ieq "$stubBundle\NotiFlowMirror.exe" -and $link.Arguments -ceq '--device tab-s9') '바로가기는 런처와 기기 ID만 가리킨다'
    Assert ($link.Arguments -notmatch $codeB -and ([Text.Encoding]::GetEncoding(28591).GetString([IO.File]::ReadAllBytes((Join-Path $folders[0] $lnkName)))) -notmatch $codeB) '바로가기에 연결 코드가 들어가지 않는다'
    $null = [Runtime.InteropServices.Marshal]::ReleaseComObject($link)
    $foreign = $shell.CreateShortcut((Join-Path $folders[1] (Get-MirrorShortcutName 'Other'))); $foreign.TargetPath = 'C:\Windows\notepad.exe'; $foreign.Save()
    $null = [Runtime.InteropServices.Marshal]::ReleaseComObject($foreign)
    $edited = Invoke-MirrorSetupSave $stubBundle @{ Id = 'tab-s9'; Name = 'Tab S9'; TailscaleIp = '100.64.3.30'; WifiIp = '192.0.2.13'; Code = ''; OptionsText = '--max-fps=24 --no-audio' } -Update -Folders $folders
    Assert (($edited.Options -join ' ') -ceq '--max-fps=24 --no-audio' -and (Get-MirrorDeviceCode $edited) -ceq $codeB) '등록 도구로 옵션만 바꿔도 코드는 유지된다'
    Assert ((Get-MirrorDevice 's24u').Options.Count -eq 8) '다른 기기를 수정해도 S24U 옵션 8개는 그대로다'
    Assert (-not (Test-Path (Join-Path $folders[0] (Get-MirrorShortcutName 'S24U')))) 'S24U 기존 바로가기는 만들지도 지우지도 않는다'
    Invoke-MirrorSetupRemove $stubBundle 'tab-s9' $folders
    Assert (@($folders | Where-Object { Test-Path (Join-Path $_ $lnkName) }).Count -eq 0) '삭제하면 이 기기의 바로가기만 모두 지운다'
    Assert ($null -eq (Get-MirrorDevice 'tab-s9') -and (Test-Path (Join-Path $folders[1] (Get-MirrorShortcutName 'Other')))) '다른 프로그램의 바로가기는 지우지 않는다'
    $ui = New-MirrorSetupForm $stubBundle
    Assert ($ui.List.Items.Count -eq 2 -and $ui.List.Items[0] -ceq 'A90' -or $ui.List.Items[0] -ceq 'S24U') '등록 창이 등록된 기기 목록을 보여 준다'
    $ui.Form.Dispose()
    $exe = Start-Process "$stubBundle\NotiFlowMirror.exe" -ArgumentList '--device', 'bad;id' -PassThru -Wait
    Assert ($exe.ExitCode -eq 2) '런처는 형식이 틀린 기기 ID를 거부한다'
}
finally {
    Get-Process adb, scrcpy -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "$work*" } | Stop-Process -Force -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $work -Recurse -Force -ErrorAction SilentlyContinue
}
Write-Host "`n$($script:checks - $script:failures)/$($script:checks) checks passed"
exit $script:failures
