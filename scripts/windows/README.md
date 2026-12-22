# NotiFlow PC 미러링

Android 14 이상 휴대폰과 Windows PC에서 Tailscale을 연결합니다. 두 기기가 다른 서브넷에 있어도 포트 조회는 Tailscale에서 수행합니다. 실제 미러링은 기존 고정 Wi-Fi IPv4와 이미 페어링된 ADB로 연결합니다. Tailscale 정책에서 등록할 PC에서 휴대폰으로 TCP 8187을 허용해 주세요.

## 처음 한 번 설정하기

1. PC에서 Tailscale IPv4를 확인합니다. 휴대폰 NotiFlow 설정의 `PC 미러링 설정`에서 그 주소로 PC를 등록합니다. 휴대폰에 표시되는 Tailscale IPv4와 연결 코드를 확인합니다.
2. 스크립트가 있는 폴더에서 아래 명령을 실행합니다. 창에 휴대폰의 Tailscale IPv4와 연결 코드를 입력합니다. Windows의 현재 사용자 계정으로 암호화해 저장합니다.

   ```powershell
   powershell.exe -NoProfile -WindowStyle Hidden -File .\Setup-NotiFlowMirror.ps1
   ```

3. 휴대폰에서 `미러링 대기 시작`을 누르고 무선 디버깅을 켭니다. PC에서 기존 `휴대폰 미러링` 바로가기를 누릅니다. 종료할 때는 앱 화면이나 미러링 대기 알림에서 중지할 수 있습니다. 휴대폰을 재부팅하거나 Tailscale 연결이 끊기면 앱에서 대기를 다시 시작합니다.

연결 코드를 바꾸려면 휴대폰에서 대기를 멈추고 PC를 다시 등록합니다. 새 코드를 Windows 설정에 입력합니다. PC 사용을 해제하려면 휴대폰 앱에서 대기를 멈추고 `PC 등록 해제`를 누릅니다.

## 기존 번들에 적용하기

원본 `휴대폰 미러링.exe`와 작업표시줄 및 바탕화면 바로가기는 유지합니다. 이 실행 파일은 같은 폴더에 있는 `wireless-mirror.ps1`을 창 없이 실행합니다. 그 스크립트를 먼저 별도 위치에 백업합니다. 그런 다음 이 폴더의 `wireless-mirror.ps1`, `notiflow-mirror-port.ps1`, `Setup-NotiFlowMirror.ps1`을 번들 폴더에 복사합니다. Windows PowerShell 5.1에서 한글을 읽을 수 있도록 스크립트를 UTF-8 BOM으로 복사합니다. 원복할 때는 백업한 `wireless-mirror.ps1`을 되돌립니다.

자동 조회는 Windows에 기본 포함된 `curl.exe`를 사용합니다. 연결 코드는 명령줄이 아니라 자식 프로세스의 환경변수로만 전달하고, 응답 크기와 형식을 제한합니다. Windows PowerShell 5.1과 PowerShell 7 모두에서 확인했습니다. `curl.exe`가 없거나 응답이 없으면 아래 대체 경로로 이어집니다.

자동 조회는 사설 Tailscale 인터페이스에서 등록한 PC로만 응답합니다. 현재 요청에서 Wi-Fi의 자기 주소와 연결 서비스가 일치하는 포트만 반환하고, 조회 결과는 저장하지 않습니다. 응답을 얻지 못하면 기존 연결과 자동 검색을 확인한 뒤 수동 포트 입력을 표시합니다. 수동 연결과 ADB 페어링은 기존 방식으로 사용할 수 있습니다.
