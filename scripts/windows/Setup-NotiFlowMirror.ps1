$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'notiflow-mirror-port.ps1')
Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing

$dialog = New-Object Windows.Forms.Form -Property @{
    Text = 'NotiFlow PC 미러링 설정'
    StartPosition = 'CenterScreen'
    ClientSize = [Drawing.Size]::new(470, 236)
    FormBorderStyle = 'FixedDialog'
    MinimizeBox = $false
    MaximizeBox = $false
}
$phoneLabel = New-Object Windows.Forms.Label -Property @{ Text = '휴대폰의 Tailscale IPv4'; Bounds = [Drawing.Rectangle]::new(14, 15, 430, 24) }
$phone = New-Object Windows.Forms.TextBox -Property @{ Bounds = [Drawing.Rectangle]::new(14, 40, 430, 26); MaxLength = 15 }
$codeLabel = New-Object Windows.Forms.Label -Property @{ Text = '휴대폰 앱에서 발급한 PC 연결 코드'; Bounds = [Drawing.Rectangle]::new(14, 78, 430, 24) }
$code = New-Object Windows.Forms.TextBox -Property @{ Bounds = [Drawing.Rectangle]::new(14, 103, 430, 26); MaxLength = 48; UseSystemPasswordChar = $true }
$status = New-Object Windows.Forms.Label -Property @{ Bounds = [Drawing.Rectangle]::new(14, 139, 430, 38) }
$save = New-Object Windows.Forms.Button -Property @{ Text = '저장'; Bounds = [Drawing.Rectangle]::new(269, 186, 80, 30) }
$close = New-Object Windows.Forms.Button -Property @{ Text = '닫기'; Bounds = [Drawing.Rectangle]::new(364, 186, 80, 30); DialogResult = 'Cancel' }
$dialog.Controls.AddRange(@($phoneLabel, $phone, $codeLabel, $code, $status, $save, $close))
$dialog.AcceptButton = $save
$dialog.CancelButton = $close
$save.Add_Click({
    $hostAddress = $phone.Text.Trim()
    if (-not (Test-TailnetAddress $hostAddress) -or $code.Text.Trim() -cnotmatch '^[a-f0-9]{48}$') {
        $status.Text = '휴대폰 Tailscale IPv4와 연결 코드를 확인해 주세요.'
        return
    }
    try {
        $null = New-Item -ItemType Directory -Path (Split-Path -Parent $NotiFlowMirrorConfig) -Force
        $secure = ConvertTo-SecureString $code.Text.Trim() -AsPlainText -Force
        [Management.Automation.PSCredential]::new($hostAddress, $secure) |
            Export-Clixml -LiteralPath $NotiFlowMirrorConfig
        $code.Clear()
        $dialog.Close()
    } catch {
        $status.Text = 'Windows 사용자 저장소에 설정을 저장하지 못했어요.'
    }
})
try { $null = $dialog.ShowDialog() } finally { $dialog.Dispose() }
