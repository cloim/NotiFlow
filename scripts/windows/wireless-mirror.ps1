param([string] $Device = '')
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'notiflow-mirror-launch.ps1')

try {
    $null = Invoke-MirrorLaunch $Device
}
catch {
    $message = $_.Exception.Message
    if ($message -notmatch '^(S24U 설정의|선택한 무선 기기에|미러링이 종료되었습니다|기기 설정을)') {
        $message = '실행 중 오류가 발생했습니다. 설치 폴더의 adb.exe와 scrcpy.exe를 확인한 뒤 다시 실행하세요.'
    }
    Add-Type -AssemblyName System.Windows.Forms
    $null = [Windows.Forms.MessageBox]::Show(
        $message, '휴대폰 미러링', [Windows.Forms.MessageBoxButtons]::OK,
        [Windows.Forms.MessageBoxIcon]::Error
    )
    exit 1
}
