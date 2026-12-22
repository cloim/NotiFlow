$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'notiflow-mirror-registry.ps1')

# 기기 한 대를 저장하고 바로가기를 만든다. 연결 코드는 새 기기에서만 필수이고, 수정 때 비워 두면 기존 코드를 유지한다.
function Invoke-MirrorSetupSave([string] $BundleDir, [hashtable] $Values, [switch] $Update, [string[]] $Folders = (Get-MirrorShortcutFolders)) {
    $Values.Options = @(ConvertTo-MirrorOptionList ([string] $Values.OptionsText))
    $device = Save-MirrorDevice $Values -Update:$Update
    $null = Build-MirrorLauncher $BundleDir
    # 기존 S24U 바로가기(휴대폰 미러링.exe)는 건드리지 않는다.
    if ($device.Id -cne 's24u') { $null = New-MirrorShortcuts $BundleDir $device $Folders }
    $device
}

function Invoke-MirrorSetupRemove([string] $BundleDir, [string] $Id, [string[]] $Folders = (Get-MirrorShortcutFolders)) {
    $device = Get-MirrorDevice $Id
    if (-not $device) { return }
    $null = Remove-MirrorShortcuts $BundleDir $device $Folders
    Remove-MirrorDevice $Id
}

function New-MirrorSetupForm([string] $BundleDir) {
    Add-Type -AssemblyName System.Windows.Forms
    Add-Type -AssemblyName System.Drawing
    $ui = @{}
    $form = New-Object Windows.Forms.Form -Property @{
        Text = 'NotiFlow PC 미러링 기기'; StartPosition = 'CenterScreen'; FormBorderStyle = 'FixedDialog'
        MinimizeBox = $false; MaximizeBox = $false; ClientSize = [Drawing.Size]::new(640, 400)
    }
    $list = New-Object Windows.Forms.ListBox -Property @{ Bounds = [Drawing.Rectangle]::new(14, 14, 190, 330) }
    $newButton = New-Object Windows.Forms.Button -Property @{ Text = '새 기기'; Bounds = [Drawing.Rectangle]::new(14, 352, 90, 30) }
    $removeButton = New-Object Windows.Forms.Button -Property @{ Text = '삭제'; Bounds = [Drawing.Rectangle]::new(114, 352, 90, 30) }
    $labels = @('기기 이름', '휴대폰의 Tailscale IPv4', '휴대폰의 Wi-Fi 고정 IPv4',
        '휴대폰 앱에서 발급한 연결 코드 (수정할 때 비우면 유지)', 'scrcpy 옵션 (공백으로 구분, 비우면 기본값)')
    $y = 14
    $boxes = @()
    foreach ($text in $labels) {
        $label = New-Object Windows.Forms.Label -Property @{ Text = $text; Bounds = [Drawing.Rectangle]::new(222, $y, 404, 20) }
        $box = New-Object Windows.Forms.TextBox -Property @{ Bounds = [Drawing.Rectangle]::new(222, $y + 21, 404, 26) }
        $form.Controls.AddRange(@($label, $box))
        $boxes += $box
        $y += 62
    }
    $boxes[0].MaxLength = 40; $boxes[1].MaxLength = 15; $boxes[2].MaxLength = 15; $boxes[3].MaxLength = 48
    $boxes[3].UseSystemPasswordChar = $true
    $status = New-Object Windows.Forms.Label -Property @{ Bounds = [Drawing.Rectangle]::new(222, 326, 404, 20) }
    $save = New-Object Windows.Forms.Button -Property @{ Text = '저장'; Bounds = [Drawing.Rectangle]::new(446, 352, 85, 30) }
    $close = New-Object Windows.Forms.Button -Property @{ Text = '닫기'; Bounds = [Drawing.Rectangle]::new(541, 352, 85, 30); DialogResult = 'Cancel' }
    $form.Controls.AddRange(@($list, $newButton, $removeButton, $status, $save, $close))
    $form.CancelButton = $close
    $ui.Form = $form; $ui.List = $list; $ui.Name = $boxes[0]; $ui.Tailscale = $boxes[1]; $ui.Wifi = $boxes[2]
    $ui.Code = $boxes[3]; $ui.Options = $boxes[4]; $ui.Status = $status; $ui.Save = $save; $ui.Remove = $removeButton; $ui.New = $newButton
    $ui.BundleDir = $BundleDir
    $ui.Devices = @()
    $reload = {
        param($selectId)
        $ui.Devices = @(Get-MirrorDevices)
        $ui.List.Items.Clear()
        foreach ($d in $ui.Devices) { $null = $ui.List.Items.Add($d.Name) }
        $index = [Array]::FindIndex([object[]] $ui.Devices, [Predicate[object]] { param($d) $d.Id -ceq $selectId })
        if ($index -ge 0) { $ui.List.SelectedIndex = $index }
    }
    $clear = {
        $ui.List.ClearSelected()
        foreach ($c in @($ui.Name, $ui.Tailscale, $ui.Wifi, $ui.Code, $ui.Options)) { $c.Clear() }
        $ui.Remove.Enabled = $false
    }
    $ui.Reload = $reload; $ui.Clear = $clear
    $list.Add_SelectedIndexChanged({
        $device = if ($ui.List.SelectedIndex -ge 0) { $ui.Devices[$ui.List.SelectedIndex] } else { $null }
        $ui.Remove.Enabled = [bool] $device
        if ($device) {
            $ui.Name.Text = $device.Name; $ui.Tailscale.Text = $device.TailscaleIp; $ui.Wifi.Text = $device.WifiIp
            $ui.Options.Text = $device.Options -join ' '; $ui.Code.Clear()
        }
    })
    $newButton.Add_Click({ & $ui.Clear; $ui.Status.Text = '' })
    $save.Add_Click({
        try {
            $selected = if ($ui.List.SelectedIndex -ge 0) { $ui.Devices[$ui.List.SelectedIndex] } else { $null }
            $values = @{ Name = $ui.Name.Text.Trim(); TailscaleIp = $ui.Tailscale.Text.Trim(); WifiIp = $ui.Wifi.Text.Trim()
                Code = $ui.Code.Text.Trim(); OptionsText = $ui.Options.Text }
            if ($selected) { $values.Id = $selected.Id }
            $saved = Invoke-MirrorSetupSave $ui.BundleDir $values -Update:([bool] $selected)
            $ui.Code.Clear()
            & $ui.Reload $saved.Id
            $ui.Status.Text = if ($saved.Id -ceq 's24u') { '저장했어요.' } else { '저장하고 바탕화면과 시작 메뉴에 바로가기를 만들었어요. 작업표시줄에는 바로가기를 오른쪽 클릭해 고정해 주세요.' }
        } catch {
            $ui.Status.Text = $_.Exception.Message
        }
    })
    $removeButton.Add_Click({
        try {
            if ($ui.List.SelectedIndex -ge 0) {
                Invoke-MirrorSetupRemove $ui.BundleDir $ui.Devices[$ui.List.SelectedIndex].Id
                & $ui.Clear; & $ui.Reload $null
                $ui.Status.Text = '삭제했어요. 작업표시줄에 고정한 바로가기는 직접 제거해 주세요.'
            }
        } catch { $ui.Status.Text = $_.Exception.Message }
    })
    & $reload $null
    & $clear
    $ui
}

# 다른 스크립트나 테스트에서 불러 쓸 때는 창을 띄우지 않는다.
if ($MyInvocation.InvocationName -ne '.') {
    Initialize-MirrorRegistry $PSScriptRoot
    $null = Build-MirrorLauncher $PSScriptRoot
    $ui = New-MirrorSetupForm $PSScriptRoot
    try { $null = $ui.Form.ShowDialog() } finally { $ui.Form.Dispose() }
}
