# NotiFlow 무선 ADB 포트 검증 앱

Android 14 이상을 대상으로 하는 독립 디버그 앱입니다. 앱 ID는 `com.cloimism.notiflow.adbprobe`이고, NotiFlow의 Gradle 빌드와 별개입니다. 빌드에는 Android SDK 35와 프로젝트의 Gradle Wrapper를 사용합니다.

저장소 루트에서 `ANDROID_HOME`을 설정한 다음 빌드합니다.

```powershell
.\gradlew.bat -p tools/wireless-adb-probe '-Pandroid.suppressUnsupportedCompileSdk=35' assembleDebug lintDebug
```

APK는 `build/outputs/apk/debug/WirelessAdbProbe-debug.apk`에 생성됩니다. 승인된 USB 기기의 모델을 먼저 확인하고, 별도 앱 ID를 확인한 APK를 그 기기에 설치합니다.

## 실기기 검증 절차

1. 휴대폰을 Wi-Fi에 연결하고 무선 디버깅을 켭니다. `NotiFlow ADB Probe`를 열어 처음 표시된 포트를 설정 화면의 연결 포트와 대조합니다. USB ADB의 `dumpsys adb`에서 `tls_port` 필드를 제공하는 기기는 해당 필드도 대조에 사용할 수 있습니다. 덤프 전체 대신 일치 여부만 보관합니다.
2. PoC를 종료하지 않은 상태에서 무선 디버깅을 끕니다. `adb -d logcat -d -s NotiFlowAdbProbe:I`에서 `port_invalidated`를 확인합니다. Wi-Fi와 USB 연결을 유지합니다.
3. 무선 디버깅을 다시 켭니다. 포트가 바뀌면 `port_changed`, 같은 포트가 다시 할당되면 `port_seen_again`을 확인합니다. PoC 화면의 포트를 설정 화면 또는 `tls_port`에 다시 대조합니다.
4. 화면 잠금을 확인하려면 필요한 조작을 사용자가 직접 합니다. 새 감지 로그의 `interactive`와 `locked`를 확인하세요. 잠금 동안 포트가 바뀌지 않았다면 잠금 상태에서 새 포트를 감지하는 능력은 별도 확인이 필요합니다.

앱은 연결된 Wi-Fi에서 `_adb-tls-connect._tcp`만 검색합니다. 해석된 주소가 선택한 네트워크의 자기 주소와 일치할 경우에만 포트를 표시합니다. 주소, 기기 식별자, 포트는 로그에 남기지 않습니다. 포트를 저장하거나 외부 서버에 전송하는 기능은 없습니다.

앱이 살아 있는 동안 설정 화면으로 전환해도 관측을 이어 갑니다. 정식 기능에서는 장시간 백그라운드 실행 기준, NSD 응답이 오지 않을 때의 만료 기준, Android 17을 대상으로 빌드할 때의 로컬 네트워크 권한, PC에 전달할 인증 채널을 별도로 검증해야 합니다.

## 실측 결과

Android 17 Galaxy S24 Ultra 한 대와 USB ADB 37.0.4에서 확인했습니다. 최초 포트는 Android ADB 서비스의 `tls_port`와 일치했습니다. 무선 디버깅을 끄자 `port_invalidated`가 기록됐고, 다시 켜자 새 `tls_port`와 일치하는 값으로 갱신됐습니다. 재활성화 포트는 최초 포트와 달랐습니다. USB는 APK 설치와 독립적인 비교에만 사용했고, PoC는 일반 앱 권한으로 NSD를 실행했습니다.

화면이 잠겨 `Dozing`인 동안 PoC 프로세스와 ADB 서비스의 포트가 유지됐습니다. 잠금을 해제한 뒤에도 같은 프로세스에서 표시한 포트가 `tls_port`와 일치했습니다. 잠금 중 서비스 변화가 없었으므로 잠금 상태에서 새 포트를 감지하는지는 미검증입니다.
