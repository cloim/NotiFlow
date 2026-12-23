# NotiFlow PC 미러링

Android 12 이상 휴대폰 여러 대를 Windows PC 한 대에서 각각 미러링합니다. 휴대폰과 PC를 Tailscale로 연결합니다. Android 14 이상은 서비스 변화 콜백으로, Android 12~13은 요청마다 새로 탐색하는 방식으로 무선 디버깅 포트를 찾습니다. 두 기기가 다른 서브넷에 있어도 포트 조회는 Tailscale에서 수행합니다. 실제 미러링은 기존 고정 Wi-Fi IPv4와 이미 페어링된 ADB로 연결합니다. Tailscale 정책에서 등록할 PC에서 휴대폰으로 TCP 8187을 허용해 주세요.

## 처음 한 번 설정하기

1. PC에서 Tailscale IPv4를 확인합니다. 휴대폰 NotiFlow 설정의 `PC 미러링 설정`에서 그 주소로 PC를 등록합니다. 휴대폰에 표시되는 Tailscale IPv4와 연결 코드를 확인합니다.
2. 기기 등록 창을 엽니다. 설치 폴더에서 `NotiFlowMirror.exe --setup`을 실행하거나, 터미널에서 `Setup-NotiFlowMirror.ps1`을 실행합니다. `새 기기`를 눌러 이름, 휴대폰의 Tailscale IPv4, 휴대폰의 Wi-Fi 고정 IPv4, 연결 코드, scrcpy 옵션을 입력하고 저장합니다. 연결 코드는 Windows의 현재 사용자 계정(DPAPI)으로 암호화해 저장하고, 명령줄과 로그에는 남기지 않습니다.

3. 휴대폰에서 `미러링 대기 시작`을 누르고 무선 디버깅을 켭니다. PC에서 기존 `휴대폰 미러링` 바로가기를 누릅니다. 종료할 때는 앱 화면이나 미러링 대기 알림에서 중지할 수 있습니다. 휴대폰을 재부팅하거나 Tailscale 연결이 끊기면 앱에서 대기를 다시 시작합니다.

연결 코드를 바꾸려면 휴대폰에서 대기를 멈추고 PC를 다시 등록합니다. 새 코드를 Windows 설정에 입력합니다. PC 사용을 해제하려면 휴대폰 앱에서 대기를 멈추고 `PC 등록 해제`를 누릅니다.

## 여러 기기

- 기기마다 바탕화면, 시작 메뉴 `NotiFlow` 폴더, 작업표시줄 폴더에 `휴대폰 미러링 - 이름` 바로가기가 생깁니다. 바로가기 하나는 기기 하나만 연결합니다. 여러 개를 눌러 동시에 미러링할 수 있습니다.
- 휴대폰마다 연결 코드가 따로입니다. 휴대폰 앱은 각자 이 PC 한 대만 등록하면 되고, 휴대폰 앱을 바꿀 필요가 없습니다.
- 창 제목에 기기 이름이 표시됩니다. 같은 기기의 아이콘을 다시 누르면 새로 열지 않고 열려 있는 창을 앞으로 가져옵니다. 서로 다른 기기는 서로를 막지 않습니다.
- 한 기기의 포트 조회가 실패하면 그 기기만 기존 자동 검색과 수동 포트 입력으로 넘어갑니다.
- scrcpy 옵션은 기기마다 따로 저장합니다. 새 기기는 scrcpy 기본값으로 시작합니다. 기기를 고르는 옵션(`--serial`, `-s`, `-d`, `-e`, `--tcpip` 등)과 창 제목 옵션은 허용하지 않습니다. 기기 지정은 항상 런처가 `--serial`로 고정합니다.
- Windows 11은 프로그램이 작업표시줄에 직접 고정하는 것을 막습니다. 등록 후 바탕화면이나 시작 메뉴의 바로가기를 오른쪽 클릭해 `작업표시줄에 고정`을 누르세요. 삭제할 때는 작업표시줄에 고정한 바로가기를 직접 제거해야 합니다.
- 기존 S24U 설정은 처음 실행할 때 자동으로 `s24u` 기기로 옮깁니다. 원본 `pc.clixml`은 그대로 두고 `backup` 폴더에 복사본을 남깁니다. S24U의 기존 바로가기와 옵션 8개는 그대로 동작합니다.

등록 정보는 `%LOCALAPPDATA%\NotiFlow\Mirror\devices\<id>.clixml`에 기기당 파일 하나로 저장합니다.

## 알려진 제한

- 휴대폰의 Wi-Fi가 끊겼다 다시 붙으면 Android가 무선 디버깅을 자동으로 끌 수 있습니다. Galaxy A90 5G(Android 12)에서 Wi-Fi를 껐다 켜자 `adb_wifi_enabled`가 0이 되고 TLS 포트가 모두 닫히는 것을 확인했습니다. 이때는 앱이 포트를 찾지 못해 PC가 수동 포트 입력을 표시합니다. 휴대폰에서 무선 디버깅을 다시 켜면 입력 없이 연결됩니다. 앱은 이 동작을 우회하지 않습니다. 확인한 범위는 A90(Android 12)이며, 다른 기종이나 Android 버전에서도 같은지는 확인하지 못했습니다.
- 작업표시줄 고정은 Windows 11 정책 때문에 직접 해야 합니다.
- 휴대폰에서 앱을 갱신하거나 재시작하면 미러링 대기가 꺼지므로 다시 시작해야 합니다.

## 기존 번들에 적용하기

원본 `휴대폰 미러링.exe`와 기존 바로가기는 그대로 둡니다. 이 실행 파일은 같은 폴더의 `wireless-mirror.ps1`을 창 없이 실행하며, 기기를 지정하지 않으면 S24U로 동작합니다. 먼저 번들의 기존 스크립트를 백업하고 해시를 기록합니다. 그런 다음 이 폴더의 `wireless-mirror.ps1`, `notiflow-mirror-registry.ps1`, `notiflow-mirror-port.ps1`, `notiflow-mirror-launch.ps1`, `Setup-NotiFlowMirror.ps1`과 `launcher\NotiFlowMirror.cs`를 번들 폴더에 복사합니다. 스크립트는 Windows PowerShell 5.1에서 한글을 읽도록 UTF-8 BOM으로 복사합니다. `NotiFlowMirror.exe`는 기기를 등록할 때 `NotiFlowMirror.cs`로 자동 생성합니다(.NET Framework 4의 `csc.exe` 사용). 원복할 때는 백업한 스크립트를 되돌리고 새 파일을 지웁니다.

자동 조회는 Windows에 기본 포함된 `curl.exe`(8.3 이상)를 사용합니다. 연결 코드는 명령줄이 아니라 자식 프로세스의 환경변수로만 전달하고, 응답 크기와 형식을 제한합니다. 자동 조회는 사설 Tailscale 인터페이스에서 등록한 PC로만 응답합니다. 현재 요청에서 Wi-Fi의 자기 주소와 연결 서비스가 일치하는 포트만 반환하고, 조회 결과는 저장하지 않습니다. 응답을 얻지 못하면 기존 연결과 자동 검색을 확인한 뒤 수동 포트 입력을 표시합니다.

## 테스트

```powershell
powershell.exe -NoProfile -STA -ExecutionPolicy Bypass -File tests\windows\Test-NotiFlowMirror.ps1
pwsh -NoProfile -File tests\windows\Test-NotiFlowMirror.ps1
```

실제 휴대폰 없이 가짜 `adb.exe`와 `scrcpy.exe`로 이전, 기기별 설정 분리, 동시 실행, 중복 실행 방지, 포트 조회 요청을 검증합니다.
