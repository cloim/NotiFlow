# NotiFlow

Android에서 공유 콘텐츠와 알림을 규칙에 따라 웹훅이나 내 다른 기기로 연결합니다.

- Google 계정 로그인
- 앱 공유 수신: 텍스트, 링크, 이미지, PDF, 동영상, 오디오와 파일
- 공유 시 앱 화면 없이 백그라운드 처리, 맞는 규칙이 여럿이면 실행할 규칙 선택, 실행한 규칙과 결과를 토스트로 안내
- 단일 공유와 여러 파일 공유, 콘텐츠 MIME 타입 조건
- 제목, 본문, 정규식, AND/OR와 괄호 조건
- 웹훅 POST, PUT, PATCH, 사용자 헤더와 JSON 템플릿
- 내 다른 기기로 보내기: 같은 Google 계정으로 로그인한 NotiFlow 기기에 푸시 전송
- 받은 알림: 다른 기기에서 받은 푸시를 검색, 삭제하고 기본으로 보관
- 규칙 활성화, 수정, 삭제와 실행 기록
- 규칙 JSON 내보내기와 가져오기
- 아바타에서 설정과 로그아웃, 헤더 아이콘에서 알림 접근 상태 확인과 권한 화면 열기
- 설정에서 Tailscale 원격 편집 서버 실행과 중지, PC에서 규칙 편집과 실행 기록 조회
- 앱 시작 시 업데이트 확인, 변경 내용 안내와 브라우저 APK 다운로드

파일은 최대 20개, 합계 10MB까지 지원합니다. 파일 이름, MIME 타입, 크기와 Base64 본문을 JSON으로 전송합니다. 규칙, 기록과 받은 알림은 기기에 저장합니다. 규칙은 클라우드로 동기화하지 않으며, 다른 기기로 옮길 때는 규칙 내보내기와 가져오기를 사용합니다.

공유 전에 앱에서 로그인하고 규칙을 활성화합니다. 공유 메뉴에서 NotiFlow를 선택하면 투명한 전용 수신기가 파일 권한이 유효할 때 콘텐츠를 보관한 뒤 종료하고, 백그라운드 작업이 규칙을 실행합니다. 원래 앱에 머무르면서 실행한 규칙 이름과 실제 실행 결과를 시스템 토스트로 확인합니다. 일부가 실패하면 성공과 실패 건수를 함께 안내합니다.

맞는 공유 규칙이 1개면 바로 실행합니다. 2개 이상이면 원래 앱 위에 작은 선택창을 띄우고, 실행할 규칙만 남기고 `실행`을 누릅니다. 선택창은 마지막으로 `실행`했을 때의 선택 상태로 열리고, 처음 나오는 규칙은 선택되어 있습니다. 이전에 모두 해제한 규칙만 맞으면 전부 선택된 상태로 엽니다. `취소`하거나 창을 닫으면 아무 규칙도 실행하지 않고 공유를 버립니다. 고르지 않은 규칙은 실행 기록에 남기지 않습니다. 일치하는 규칙이 없거나 로그인하지 않은 경우에도 실패 이유를 토스트로 표시합니다. 상세 결과는 앱 또는 원격 서버의 실행 기록에서 조회합니다.

## 개발 환경

Node.js 22.12 이상, JDK 17 이상, Android SDK 35가 필요합니다. 기존 React와 Android WebView 구성을 유지합니다.

1. `web`에서 `npm ci`를 실행합니다.
2. 루트 `local.properties`에 Android SDK 경로를 설정합니다.
3. Firebase Android 설정을 `app/google-services.json`에 둡니다. Firebase Authentication에서 Google 제공자를 활성화하고 패키지와 빌드 인증서 SHA 지문을 등록합니다. 설정 파일은 Git에서 제외합니다.
4. `web`에서 `npm run dev`를 실행합니다. 브라우저는 로그인 화면과 명시적 미리보기를 제공합니다. 실제 Google 로그인, 공유 수신과 웹훅 실행은 Android 앱에서 동작합니다.

## Tailscale 원격 편집

PC에서 휴대폰 화면을 보고 조작하려면 별도 프로젝트인 슈웅(Shuung)을 사용합니다. NotiFlow의 PC 미러링은 슈웅으로 옮기면서 제거했습니다.

1. Android와 접속할 PC에 Tailscale을 설치하고 같은 tailnet에 연결합니다. 기기 간 접근 정책에서 휴대폰의 TCP 8186 포트를 허용합니다.
2. Android 앱에서 Google 로그인 후 아바타 메뉴의 `설정`을 엽니다. 원하는 접속 코드를 입력하고 저장할 수 있습니다. `Tailscale 열기`로 VPN 연결을 켜고 앱으로 돌아와 `서버 실행`을 누릅니다.
3. PC 브라우저에서 설정에 표시된 접속 주소를 열고 접속 코드를 입력합니다. 같은 웹 화면에서 규칙 생성, 수정, 활성화, 삭제와 실행 기록 조회가 가능합니다. 변경은 휴대폰의 기존 데이터 저장소에 바로 반영됩니다.
4. `서버 중지` 또는 실행 알림의 중지 버튼으로 종료합니다. Google 로그아웃, 로그인 계정 변경 또는 VPN 주소 소실 시에도 종료합니다. 서버는 재부팅이나 프로세스 종료 후 자동 재개하지 않습니다.

서버는 VPN 인터페이스의 Tailscale IPv4 주소(100.64.0.0/10)에만 바인딩하며 일반 Wi-Fi 주소와 모든 인터페이스에서는 열지 않습니다. 현재 연결에 맞는 IPv4 주소가 없으면 실행 안내를 표시합니다. HTTP 트래픽은 Tailscale 터널을 통해 전달합니다. 인증된 API 요청만 규칙과 기록에 접근합니다. 접속 코드는 공백 없이 영문, 숫자와 기호 8~128자로 지정할 수 있으며 계정별로 암호화해 저장하고 재실행 시 유지합니다. 코드를 비워 저장하면 실행마다 새 코드를 자동 생성합니다. 실행 중 코드를 변경하려면 서버를 먼저 중지합니다. 코드는 URL에 포함하지 않으며 브라우저에서는 탭의 세션 저장소에만 보관합니다. Tailscale의 앱별 분할 터널링을 사용한다면 NotiFlow를 VPN에 포함합니다.

원격 JSON 요청은 브라우저가 문자셋을 생략해도 UTF-8로 해석하며 잘못된 UTF-8 바이트는 저장 전에 거부합니다. 이전 버전에서 이미 깨져 저장된 이름은 규칙 수정에서 다시 입력해야 합니다.

원격 서버는 사용자 시작 전경 서비스로 실행됩니다. Android의 서버 실행 알림에서 설정을 열거나 서버를 중지할 수 있습니다. 브라우저의 `연결 해제`는 해당 탭의 인증을 해제하며 휴대폰 서버는 유지합니다.

참고: [Tailscale 서버 접속](https://tailscale.com/docs/how-to/set-up-servers), [Tailscale Android 클라이언트 구현](https://github.com/tailscale/tailscale-android/blob/main/libtailscale/backend.go), [Android 전경 서비스 유형](https://developer.android.com/develop/background-work/services/fgs/service-types#special-use)

## 내 다른 기기로 보내기

규칙의 실행 동작에서 `내 다른 기기로`를 고르면 일치한 알림이나 공유의 제목, 본문과 알림이 온 앱 이름을 같은 Google 계정의 다른 NotiFlow 기기로 보냅니다. 받을 기기를 고르지 않으면 나중에 로그인한 기기를 포함해 다른 모든 기기에 보냅니다. 공유한 파일은 보내지 않고 파일 이름만 알립니다.

받은 푸시는 `받은 알림` 화면과 시스템 알림으로 표시합니다. 받은 알림 보관은 기본으로 켜져 있고 기기당 최대 500건, 30일까지 보관합니다. 설정에서 끄면 새 푸시는 시스템 알림으로만 표시합니다. 입력 유형 `다른 기기 푸시`로 받은 푸시에도 규칙을 만들 수 있으며, 받은 푸시를 다시 다른 기기로 보내는 규칙은 만들 수 없습니다. 설정의 `내 기기`에서 이 기기 이름을 바꾸고 다른 기기를 목록에서 뺄 수 있습니다. 로그아웃하면 이 기기의 등록을 해제합니다.

기기 사이의 전달은 `relay/`의 Cloudflare Worker가 맡습니다. Worker는 Firebase ID 토큰으로 계정을 확인하고, D1에 기기 이름과 FCM 토큰만 저장한 뒤 FCM HTTP v1로 데이터 메시지를 보냅니다. 알림 내용은 저장하지 않습니다. 계정당 기기 20대, 시간당 300건까지 보냅니다. 기본 주소는 `app/build.gradle.kts`에 있고 `-PnotiflowRelayUrl=https://...`로 바꿀 수 있습니다.

중계 서버를 새로 배포할 때는 `relay`에서 아래 순서를 따릅니다.

1. `npm ci`를 실행하고 `cf auth`로 Cloudflare에 로그인합니다.
2. `cf d1 create --name notiflow-relay`로 데이터베이스를 만들고 ID를 `cloudflare.config.ts`에 넣거나 `NOTIFLOW_RELAY_D1_ID`로 지정합니다. `cf d1 migrations apply <ID> --dir migrations`로 스키마를 적용합니다.
3. Firebase 콘솔의 `프로젝트 설정 > 서비스 계정`에서 새 비공개 키를 만듭니다. `node scripts/deploy.mjs --service-account <키.json>`으로 배포하면 키를 Worker 시크릿으로 올리고 임시 파일을 지웁니다. 업로드 후 내려받은 키 파일은 삭제합니다. 키 없이 처음 배포할 때만 `--without-key`를 사용하며, 이때 기기 등록은 동작하고 푸시 전송은 키를 올릴 때까지 거부합니다.
4. 이후 코드만 바꿀 때는 `node scripts/deploy.mjs`로 배포합니다. 기존 시크릿은 유지됩니다. `npm test`와 `npm run check`로 검증합니다.

## 규칙 내보내기와 가져오기

설정의 `규칙 내보내기`에서 규칙을 골라 `notiflow-rules-YYYYMMDD-HHmmss.json` 파일로 저장합니다. 웹훅 인증 토큰은 기본으로 제외하며, `웹훅 인증 토큰 포함`을 고르면 파일에 평문으로 들어갑니다. `규칙 가져오기`는 파일의 모든 규칙을 먼저 검사하고, 하나라도 잘못되면 아무것도 저장하지 않습니다. 가져온 규칙은 기존 규칙을 바꾸지 않고 새 규칙으로 추가합니다. 파일은 1MB, 규칙 200개까지 지원하며 원격 편집에서는 240KB까지 가져올 수 있습니다.

## 검증과 APK 빌드

규칙, 공유 수신 또는 화면을 변경한 뒤 아래 순서로 검증합니다. Windows의 긴 명령은 `~/.agents/skills/balance/scripts/run_job.py`에 제출하고 최종 종료 상태를 확인합니다.

Windows에서는 `uv run python scripts/verify-template-regex.py`도 실행합니다. 실제 Kotlin 템플릿 정규식을 Windows ICU로 컴파일하고 변수 매칭을 검사합니다. JVM과 Android ICU의 중괄호 해석 차이로 발생한 저장 오류를 재현하고, 수정된 패턴의 호환성을 확인하는 검사입니다. 앱 데이터나 외부 서버에 접근하지 않습니다.

```text
cd web
npm test
npx playwright install chromium --only-shell
npm run test:ui
npm run build:android
cd ..
gradlew.bat testProdDebugUnitTest assembleProdDebug lintProdDebug
```

`test:ui`는 포트 4186에 임시 서버를 열고 종료 후 닫습니다. 테스트는 브라우저 미리보기와 모의 네이티브 이벤트로 생성, 조회, 수정, 삭제, Google 로그인 상태 전환, 공유 안내와 업데이트 창을 검증합니다. 실제 OAuth 인증을 대체하지 않습니다. 레이아웃 검사는 `ego-browser`와 `~/.agents/skills/balance-ui-ux-rules`의 검사 스크립트를 사용하므로 둘 다 설치되어 있어야 합니다.

Android 단위 테스트에는 Robolectric의 실제 Intent와 리소스로 공유 전용 수신기 선택, 투명 테마, 콘텐츠 보관, 메인 화면 미실행과 로그인 실패 토스트를 확인하는 검사가 포함됩니다. 원격 HTTP 검사는 브라우저와 같이 `application/json`에 charset을 붙이지 않은 UTF-8 요청으로 한글 이름, 이모지와 조건 값의 생성과 수정을 확인합니다.

로컬 balance 스킬이 있으면 UI 테스트의 레이아웃 검사도 실행됩니다. 검사는 `~/.agents/skills/balance-ui-ux-rules/scripts/ui-audit.mjs`를 호출하고 1440px, 390px와 325px 화면을 측정합니다. 단독 실행은 임시 서버가 실행 중일 때 `npm run test:layout`을 사용합니다. `PLAYWRIGHT_CHROMIUM_EXECUTABLE`로 검사 브라우저를 지정할 수 있습니다. balance 스킬이 없는 환경은 `npx playwright test --grep-invert "balance layout"`로 화면 시나리오만 실행합니다.

화면 이미지, 검사 결과와 HTML 보고서는 Git에서 제외한 `docs/validation/`에 저장됩니다. 테스트와 빌드의 종료 코드 0이 자동 검증 통과 기준입니다. 오류가 있으면 해당 로그를 확인하고 수정한 뒤 다시 실행합니다. 실제 Google 계정 선택과 외부 앱의 URI 권한은 Android 기기에서 확인합니다.

디버그 APK는 `app/build/outputs/apk/prod/debug/app-prod-debug.apk`에 생성됩니다. 기존 배포 APK를 업데이트하려면 동일한 키로 서명한 release APK가 필요합니다.

## 로컬 배포 절차

GitHub Actions 대신 로컬에서 빌드, 서명 검증, APK 보관과 릴리스 업로드를 수행합니다. 런타임 업데이트 확인은 GitHub 최신 릴리스를 조회합니다. flavor가 일치하는 APK가 있으면 내려받고, 없으면 릴리스 페이지를 엽니다.

1. `app/build.gradle.kts`의 기본 버전과 버전 코드를 올립니다.
2. 기존 release 키의 서명 속성을 로컬 Gradle 사용자 설정에 준비합니다. 키와 비밀번호는 Git에 저장하지 않습니다.
3. `ANDROID_HOME` 또는 `ANDROID_SDK_ROOT`를 설정합니다.
4. 루트에서 `node scripts/release-android.mjs --plan`으로 절차를 확인합니다.
5. 루트에서 `node scripts/release-android.mjs`를 실행해 웹 빌드, 동기화, 테스트, signed APK와 AAB 빌드, lint와 서명 검증을 수행합니다. 공용 서명 설정 파일을 사용할 때는 `--signing-properties <설정.properties> --keystore <서명.jks>`를 지정합니다. 설정 파일의 정확한 키는 `KEY_ALIAS`와 `PASSWORD`이며 비밀번호는 프로세스 환경으로만 전달됩니다. 기존 앱 업데이트용으로 빌드할 때는 `--expected-cert <기존 인증서 SHA-256>`도 지정합니다. SDK 경로는 환경 변수 또는 `local.properties`의 `sdk.dir`에서 읽습니다.
6. `release/NotiFlow-prod-v<버전>.apk`를 확인합니다. 서명 실패나 빌드 실패 시 업로드를 보류하고 원인을 수정합니다.
7. 릴리스 발행을 지시받은 경우 커밋과 푸시를 마친 뒤 `node scripts/release-android.mjs --publish --notes-file <변경내역.md>`를 실행합니다. GitHub CLI 로그인이 필요합니다. 스크립트는 `--publish`를 지정한 경우에만 업로드합니다.

## 웹훅 본문

본문 템플릿을 비우면 전체 이벤트를 전송합니다. 변수는 JSON 값으로 치환하므로 추가 따옴표를 붙이지 않습니다.

공유한 링크를 URL 수집 API에 보내려면 `링크` 콘텐츠 타입과 `{"url": {{url}}}` 본문을 사용합니다. `{{source}}`는 공유 URL이 아니라 입력 유형(`share`, `notification` 또는 `push`)입니다. `{{text}}`는 공유 본문 전체이며 `{{url}}`은 본문의 독립된 줄에 있는 첫 HTTP(S) 주소입니다. 링크가 없거나 파일 공유와 알림 이벤트인 경우 `{{url}}`은 `null`입니다.

`텍스트`는 `text/plain`, `링크`는 `text/uri-list`로 구분합니다. 브라우저가 URL을 `text/plain`으로 공유해도 URL 단독 또는 제목 다음 줄에 HTTP(S) 주소가 있으면 링크로 인식합니다. 직접 입력한 `text/*` 조건은 기존처럼 두 타입을 모두 포함합니다.

```json
{
  "source": {{source}},
  "mimeType": {{mimeType}},
  "title": {{title}},
  "text": {{text}},
  "files": {{attachments}}
}
```

추가 변수는 `{{packageName}}`, `{{postedAt}}`와 `{{extras}}`입니다. HTTP 실패는 실행 기록에 남기며 네트워크 오류와 서버 오류는 백그라운드에서 재시도합니다. 공유 입력은 로그인 후 실행합니다. 로그아웃하면 새 알림 처리와 웹훅 재시도를 멈춥니다. 다른 기기로 보내기도 네트워크 오류와 중계 서버 오류를 같은 방식으로 재시도합니다.
