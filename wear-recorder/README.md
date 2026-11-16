# Wear OS 사건 녹음 앱과 안드로이드 연동 모듈

기존 Spring Boot 프로젝트와 별도로 여는 Android Gradle 프로젝트다. 생체신호는 수집하지 않으며 Watch8 전용 API를 사용하지 않는다.
WESAD 재생의 [데이터 준비·단독 재생·START 연동](../docs/wear-wesad-replay.md)을 추가했다. 스마트폰 START 하나로 실제 녹음과 WESAD 재생·센서 배치 전송을 시작한다. 페어링·워치 관찰 준비가 필요하다.
[감지 결과→사건→CAPTURE 연결](../docs/detection-event-capture.md)도 추가했다. phone-demo가 열린 동안 대기 요청을 조회해 워치로 자동 전달한다. 실제 감지 모델·백그라운드 푸시 구현과는 구분한다.
[스마트폰·워치 페어링 안내와 연결 화면](../docs/phone-watch-pairing.md)을 추가했다. 시스템 페어링은 Device Manager에서 수행하고, 앱에서 워치를 검색·선택한 뒤 실제 응답을 확인한다.
코드의 지원 하한은 Wear OS 3/Android API 30이다. 기종별 마이크·백그라운드·배터리 동작은 실기기 검증이 필요하다.

## 구성

| 모듈 | 역할 |
|---|---|
| core | 5분 PCM 버퍼, 감지 이전 구간 추출, 시간 매핑, WAV, 업로드 및 재시도 정책. JVM 테스트 가능 |
| wear | 워치 준비 화면, 마이크 포그라운드 서비스, 명령 수신, 사건 파일 생성, WorkManager 업로드 |
| phone | 기존 안드로이드 앱에 넣을 WatchController와 응답 수신 서비스 |
| phone-demo | 백엔드 API와 워치 명령을 연결한 별도 시연 앱. 기존 스마트폰 앱 소스가 제공되면 phone 모듈을 그 앱에 통합 가능 |

빌드: AGP 9.3.2, Gradle Wrapper 9.7.1, JDK 17, compileSdk 36, targetSdk 35, Build Tools 36.0.0.
Google Play services Wearable 20.0.1과 WorkManager 2.10.2를 사용한다.

## 실제 동작 흐름

```text
워치: 앱 열기 → 마이크·알림 권한 허용 → 관찰 준비(아직 녹음하지 않음)
스마트폰: 관찰 시작 → 서버 세션 생성 → 시간 매핑 → 워치 START
워치: 실제 AudioRecord 시작 확인 → RECORDING ACK → 최근 5분 순환 녹음
      + 같은 START에서 WESAD 재생 → 1초 배치 서버 전송 (수신 건수 별도 확인)
사건: 서버 사건 ID·DB 세션 ID·감지 UTC → CAPTURE
워치: 직전 구간 WAV 고정 → 전송 대기열 → 서버 보관 전용 업로드
       녹음 스레드는 계속 실행
보호자: 최초 확인 → 서버가 기존 정책대로 분석/대기/분석 제외
스마트폰: 관찰 종료 → 워치 STOP ACK → 서버 세션 종료
```

워치의 한 번의 준비가 필요한 이유: Android 14+의 마이크 while-in-use 권한은 백그라운드에서
포그라운드 서비스를 새로 만드는 것을 제한한다. 메시지 리스너가 이 제한을 우회해 녹음을 시작하지 않는다.
워치 화면에서 미리 마이크 타입 포그라운드 서비스를 준비한 경우에만 휴대폰 START가 녹음을 시작한다.
서비스가 죽거나 준비가 안 돼 있으면 NEEDS_WATCH_PREPARATION으로 응답한다.
([공식 제한](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start),
[마이크 서비스 타입](https://developer.android.com/develop/background-work/services/fgs/service-types))

준비 중에는 마이크를 열지 않고, 실제 세션 녹음에서만 AudioRecord를 사용한다.
종료하면 AudioRecord·웨이크락을 해제하고 순환 버퍼를 비운다. 준비 서비스는 다음 세션을 위해 대기할 수 있다.
워치의 ‘녹음 중지·준비 해제’와 알림의 중지 버튼으로 전체 준비 서비스도 종료할 수 있다.
앱/기기 재시작으로 마이크를 자동 재개하지 않는다. 처리 중인 사건 파일의 업로드는 녹음 종료와 독립적으로 계속할 수 있다.

## 5분 버퍼·구간 품질

- 16kHz 모노 PCM16의 300초를 RAM에 유지한다. 약 9.6MB이며 전체 세션을 파일로 쌓지 않는다.
- 추출은 전달된 감지 시각 이전까지만 수행한다. 통지 수신 시각으로 감지 시각을 바꾸지 않는다.
- 추출 시 버퍼 내용을 복사해 고정하므로 이후 녹음의 덮어쓰기가 사건 파일을 바꾸지 않는다.
- 초기 5분 미만, 전달 지연, 중단 구간은 없는 음성을 채우지 않는다. CAPTURED_PARTIAL, 누락 길이를 반환한다.
- 5분만 보관하면 통지 지연만큼 앞부분이 이미 유실될 수 있다. 항상 5분 전체라고 표시하지 않는다.
- 50ms보다 큰 PCM 시각 불연속은 버퍼를 재시작해 중단 전후를 연속 녹음으로 합치지 않는다.
- 마이크가 시스템에 의해 silenced되거나 읽기 실패/권한 상실이 발생하면 녹음 오류로 처리한다. 정상 무음 녹음으로 만들지 않는다.
- 가능한 기기는 UNPROCESSED 입력을 쓰고, 미지원이면 VOICE_RECOGNITION을 사용한다. 기기 음성 전처리에 따른 환경음 품질 차이는 실제 평가가 필요하다.

시각 연결은 휴대폰의 서버 세션 생성 왕복 시각과 워치 SYNC 왕복 시각으로 추정한다.
워치 벽시계를 그대로 서버 시계라고 가정하지 않는다. AudioRecord.getTimestamp의 BOOTTIME을 우선 사용하며,
미제공 시 읽기 완료 시각으로 추정하고 timestampSource에 남긴다.
([AudioRecord](https://developer.android.com/reference/android/media/AudioRecord))

clockUncertaintyMillis는 왕복 기반 추정치이며 비대칭 지연까지 보장하는 오차 한계가 아니다.
실제 기기에서 서버·모델·워치 시각 오차를 검증해야 한다. 원본 데이터셋의 과거 시각을 현재 세션 감지 UTC로 사용하면 안 된다.
서버에는 기존 세 가지 메타데이터만 전송하고, 누락/시각 품질은 워치의 사건 JSON과 CAPTURE 응답에 보존한다.
서버에도 이 품질 메타데이터를 저장하려면 별도 DTO/DB 확장이 필요하다.

## 전송과 보관

기존 `POST /events/{eventId}/audio/recordings`를 사용한다:

```json
{"sessionId":2,"recordingStartedAt":"2026-11-10T03:02:00Z","recordingEndedAt":"2026-11-10T03:07:00Z"}
```

file=WAV와 metadata=application/json으로 보낸다. 202만 업로드 성공으로 인정한다.
백엔드가 동일 파일·시각 재전송을 멱등 처리하므로 응답 유실 후 재전송으로 분석을 중복 생성하지 않는다.
원본 파일은 워치 앱 전용 내부 저장소의 incident-outbox에 보관한다.
202를 받은 뒤 전송 완료 상태를 기록하고 WAV를 지운다. 상태 JSON은 남긴다.
동시 미전송 WAV는 최대 8개이며 공간 부족 시 기존 미전송 파일을 지우지 않고 OUTBOX_FULL을 반환한다.
서버 보관 기간은 기기의 5분 버퍼 정책과 별개다.

WorkManager는 네트워크 연결 시 자동 전송한다. 네트워크 오류/408/429/5xx는 지수 지연으로 최대 5회 시도한다.
4xx·리다이렉트 등 영구 오류는 자동 반복하지 않는다. 실패 파일은 보존하며 워치 ‘전송 재시도’ 버튼으로 재요청할 수 있다.
HTTP 리다이렉트로 마이크 파일을 다른 주소에 재전송하지 않는다. 앱 재실행은 PENDING 전송을 재개하며 FAILED를 무한 반복하지 않는다.
클라우드 백업·기기 이전에서 녹음/메타데이터/전송 DB를 제외한다.

START/CAPTURE는 MessageClient의 연결된 노드에 대한 요청/응답이다. sendMessage 성공만으로 녹음 성공이라고 표시하지 않고 ACK를 기다린다.
STOP은 재연결 시 전달할 DataItem도 남긴다. 녹음 파일을 DataItem/Asset으로 클라우드 동기화하지 않는다.
([Data Layer 클라이언트 차이](https://developer.android.com/training/wearables/data/client-types))

STOP ACK가 없으면 종료 확인 대기/오류다. 연결이 끊긴 워치를 즉시 중지했다고 보장하지 않는다.
재연결 STOP 또는 워치의 직접 중지 버튼이 필요하다. 최근 종료 세션 ID는 워치에 보존해 늦은 START로 다시 녹음하지 않게 한다.

## 빌드·설치·시연

Android Studio에서 wear-recorder 폴더를 별도 프로젝트로 연다. Android SDK 위치는 local.properties/ANDROID_HOME으로 설정한다.

```powershell
cd C:\Users\stell\capstone\wear-recorder
$env:GRADLE_USER_HOME = 'C:\Users\stell\.gradle'
.\gradlew.bat :core:test :wear:assembleDebug :phone-demo:assembleDebug
.\gradlew.bat :wear:lintDebug :phone-demo:lintDebug
```

결과:

- wear/build/outputs/apk/debug/wear-debug.apk
- phone-demo/build/outputs/apk/debug/phone-demo-debug.apk
- phone/build/outputs/aar/phone-debug.aar (사용하려면 core 및 의존성도 함께 통합)

디버그 APK 두 개의 기본 applicationId는 com.example.capstone.observer이며 같은 디버그 인증서로 서명된다.
Data Layer 통신은 **동일 applicationId와 서명 인증서**를 요구한다. 기존 스마트폰 앱과 연결할 때는 워치도 그 ID/서명으로 빌드해야 한다.
([공식 요구사항](https://developer.android.com/training/wearables/data/overview))

```powershell
.\gradlew.bat -PobserverApplicationId=your.phone.application.id :wear:assembleDebug
adb -s WATCH_SERIAL install -r wear/build/outputs/apk/debug/wear-debug.apk
adb -s PHONE_SERIAL install -r phone-demo/build/outputs/apk/debug/phone-demo-debug.apk
```

1. 스마트폰과 Wear OS 기기를 페어링하고 양쪽에 앱을 설치한다.
2. 서버를 새 녹음 보관 API 및 기존 STT/YAMNet 설정으로 실행한다.
3. 워치 앱에서 마이크·알림 권한을 허용하고 관찰 준비를 켠다.
4. 스마트폰 시연 앱에 실제 아동 ID와 **워치에서도 접근 가능한 서버 주소**를 입력한다.
5. 관찰 시작 후 워치의 실제 녹음 ACK를 확인한다.
6. ‘시연용 사건 생성·녹음 확보’로 사건 생성/추출을 시험한다. 이것은 실제 스트레스 감지 결과가 아니다.
7. 최초 확인을 선택하고 ‘사건 업로드·분석 상태 조회’에서 서버 상태를 확인한다.
8. 관찰 종료 후 워치 녹음 중지 ACK와 서버 세션 종료를 확인한다.

워치에서 localhost는 워치 자신이다. 휴대폰 에뮬레이터의 10.0.2.2를 실기기 주소로 가정하지 않는다.
기본은 HTTPS이며 debug APK만 HTTP 개발 서버를 허용한다. 릴리스는 HTTPS만 허용한다.
OpenAI 키는 서버에만 둔다. 현재 서버의 인증/보호자 권한 검증은 미구현이며 앱에 임의 보호자 ID를 넣어 대신하지 않는다.

## 기존 안드로이드 앱·리플레이 감지 연결

core와 phone을 안드로이드 프로젝트 모듈로 가져온 뒤 phone에 의존한다. 현재 프로젝트에서는 phone-demo가 사용 예시다.
기존 앱의 세션 생성 성공 콜백과 실제 감지 이벤트 콜백에서 다음을 연결한다:

```java
WatchController watch = new WatchController(context, pairedWatchNodeId);
watch.status(); // armed=true 여부 확인
watch.start(sessionId, sessionStartedAt, backendUrl,
    phoneSessionRequestMidpointElapsedNanos, serverStartedAtEpochMillis, sessionRequestHalfRttMillis);
watch.onIncidentDetected(sessionId, eventId, detectedAt);
watch.stop(sessionId); // STOPPED ACK를 확인한 뒤 종료 완료로 표시
```

감지 콜백은 서버에 실제로 생성된 사건 ID와 DB 세션 ID를 사용한다. 리플레이 문자열 sessionId를 임의로 변환하지 않는다.
요청 타임아웃 후 CAPTURE를 재요청할 때는 새 사건을 만들지 않고 같은 사건 ID/감지 시각을 사용한다.
세션 생성 HTTP 응답 자체가 유실돼 ID를 모르면 새 세션을 자동 반복 생성하지 말고 서버 상태를 확인해야 한다.
실제 감지 모델의 자동 사건 생성/FCM 이벤트 전달 연결은 기존 백엔드의 별도 남은 작업이다.

## 검증과 남은 실기기 확인

JVM 테스트 15개: 버퍼 덮어쓰기/경계/초기 부족/스냅샷/중단/빈 녹음, 시간 매핑, WAV,
실제 로컬 HTTP 서버로 multipart·리다이렉트 차단·파일 보존·재시도 정책을 검증했다.
워치 APK·휴대폰 시연 APK·연동 AAR 빌드와 Android Lint를 검증했다.
Lint의 의존성 업데이트·target SDK·단일 언어 텍스트 등의 경고는 별도이며 오류는 없어야 한다.

연결된 실기기와 Wear OS AVD가 없어 설치·마이크·Data Layer·실제 서버 업로드 통합은 실행하지 못했다.
다음은 실기기 수용 테스트다:

- 준비 전 START가 녹음을 시작하지 않는지, 권한 거부/프라이버시 스위치/전화 등에서 오류를 표시하는지
- 화면 꺼짐 상태에서 장시간 녹음, 배터리·발열, 녹음 지연·중단, 하드웨어 타임스탬프 정확도
- 5분 이전/직후·전달 지연·여러 사건에서 원래 감지 시각과 WAV 내용이 일치하는지
- 업로드 중에도 녹음을 계속하며, 앱 종료/재시작과 네트워크 단절·서버 4xx/5xx가 파일을 잃지 않는지
- STOP 단절/재연결·중복/지연 명령에서 종료된 세션이 다시 녹음되지 않는지
- 실제 스마트폰 앱에 세션·감지 콜백을 연결하고 보호자 확인 전 모델 호출이 없는지
