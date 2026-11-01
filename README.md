# Backend — 1단계 더미 AI 연결 테스트

## 기존 구조와 변경 파일
- Java 17 / Spring Boot 4.1.1. 기존 MVC·Validation·Redis·Lombok 사용, 추가 라이브러리 없음.
- `replay/replay.py`: WESAD S2 손목 BVP(64Hz), ACC(32Hz), EDA(4Hz)를 1초씩, 총 최대 10초 전송. 실행마다 새 sessionId 생성. 기존 파일 유지.
- `SensorController` → `SensorBatchRequest` 검증 → `SensorStreamService`: JSON을 Redis `sensor:stream`의 payload 필드에 저장. 기존 파일 유지.
- `replay/consumer.py`: 센서 개수 출력용 기존 도구. 그대로 유지하며 Worker와 동시에 실행 가능(XREAD는 메시지를 삭제하지 않음).
- `analysis/dto/AnalysisResultRequest.java`: 결과 JSON 및 검증. 참가자·세션·결과 ID, 10초 구간, DUMMY_TEST, isDummy=true 필수.
- `analysis/controller/AnalysisController.java`: POST `/api/v1/analysis-results`, 정상 수신 시 로그와 HTTP 202(빈 응답). 잘못된 입력은 400.
- `replay/dummy_worker.py`: Redis 읽기 → 참가자·세션별 연속 구간 계산 → 고정 더미 결과 HTTP 전송.
- `replay/test_dummy_worker.py`: 배치 길이, 세션/참가자 분리, 중복/늦은 메시지, 누락, 오프셋 불연속/겹침, 잔여 시간, 안정적인 ID 테스트.
- `src/test/java/com/example/capstone/analysis/AnalysisControllerTests.java`: 실제 JSON 이름 isDummy와 HTTP 202/400 검증.
- `build.gradle`: 실제 JPA가 비활성화된 구성에 맞춰 남은 JPA 테스트 의존성도 주석 처리. 기존 전체 테스트의 DB 설정 오류 해결.

## 실행 순서 (Windows PowerShell)
각 터미널의 작업 디렉터리는 `C:\Users\stell\capstone`으로 맞춥니다.

1. Docker Desktop을 실행하고 기존 Redis 컨테이너를 시작합니다. 새 컨테이너를 중복 생성하지 않습니다.
   ```powershell
   docker ps -a
   docker start <기존-Redis-컨테이너명>
   docker exec <기존-Redis-컨테이너명> redis-cli ping
   ```
   마지막 응답은 `PONG`, 호스트 포트는 6379여야 합니다.
2. Spring 서버를 실행합니다(기본 8080).
   ```powershell
   .\gradlew.bat bootRun
   ```
   `Started CapstoneApplication`을 확인합니다.
3. 다른 터미널에서 기존 Python 환경을 활성화하고 Worker를 실행합니다.
   ```powershell
   python -m pip install -r replay/requirements.txt
   python replay/dummy_worker.py
   ```
   `Redis connected: True | DUMMY ONLY | window=10000ms | reading from 0-0` 확인.
4. 다른 터미널에서 기존 재생기를 실행합니다.
   ```powershell
   python replay/replay.py
   ```
   기존 replay.py의 DATA_PATH에 S2.pkl이 있어야 합니다. 아직 없다면 기존 `replay/download_wesad.py`를 통해 준비합니다.
   재생기의 sequence=0~9에서 각각 HTTP 202를 확인합니다.
5. 해당 재생기의 sessionId로 Worker와 Spring 로그를 비교합니다.
   - Worker: `DUMMY sent: HTTP 202` 및 `startOffsetMs: 0`, `endOffsetMs: 10000`, `state: DUMMY_TEST`, `isDummy: true`.
   - Spring: `DUMMY analysis received (connection test only): resultId=..., sessionId=..., subjectId=..., startOffsetMs=0, endOffsetMs=10000, state=DUMMY_TEST, isDummy=true`.
   기존 Redis 이력이 있으면 이전 세션 결과도 출력될 수 있으므로 새 sessionId를 확인하세요. 데이터 삭제는 필요 없습니다.

## 시간·순서 처리 규칙
- 전송 배치: 현재 1초. 분석 윈도우: 연속 10,000ms, 서로 겹치지 않는 구간 `[startOffsetMs, endOffsetMs)`.
- Worker는 메시지 수나 실제 대기 시간이 아니라 원본 데이터의 오프셋·durationMs로 계산합니다. 1000ms 10개, 500ms 20개, 250ms 40개 모두 같은 10초입니다. replay.py 자체는 이번 단계에서 1초 전송을 유지합니다.
- 키는 `(subjectId, sessionId)`. 다른 참가자·세션은 별도 상태를 갖습니다.
- 첫 메시지의 위치에서 시작하며 sequence=0이 아니어도 그 이후의 연속 10초를 기다립니다.
- 이미 처리한 sequence 이하: 중복 또는 늦은 도착으로 간주하여 무시. 같은 sequence의 내용 수정도 반영하지 않습니다. 재정렬 대기는 하지 않습니다.
- sequence가 건너뛰거나 시작 오프셋이 이전 종료와 다르면 미완성 구간을 버리고 현재 배치부터 다시 시작합니다. 과거와 겹치는 배치는 버립니다. 누락 구간을 채워 넣지 않습니다.
- 10초 경계를 넘는 배치의 남은 시간은 다음 구간으로 이어집니다. 이번 더미는 센서값을 분석하지 않으므로 시간 범위만 유지하며 원본 샘플 배열을 버퍼링하지 않습니다. 실제 모델을 붙일 때는 샘플 분할·품질 검증이 별도로 필요합니다.
- resultId는 참가자·세션·구간·dummy-v1로 만든 결정적 UUID입니다. 재시도/재실행의 같은 결과를 식별하기 위한 값이며 Spring의 중복 수신 차단 기능은 아직 없습니다.
- 네트워크 오류와 HTTP 5xx는 2초 간격으로 같은 결과를 재시도합니다. 그동안 다음 Redis 메시지는 읽지 않습니다. 4xx 또는 잘못된 Redis 레코드는 오류를 표시하고 종료합니다.
- 재시작하면 0-0부터 보관 이력을 다시 읽습니다. 체크포인트와 세션 상태는 영구 저장하지 않습니다. 재전송으로 수신 로그가 중복될 수 있습니다.

## 자동 검증
```powershell
python -m unittest discover -s replay -p test_dummy_worker.py
.\gradlew.bat test
```
Python 6개 테스트와 Spring 컨텍스트/API 테스트를 실행합니다. API 테스트는 실제 Redis나 WESAD 파일 없이 JSON 수신과 입력 검증을 확인합니다. 실제 전체 경로는 위 실행 순서로 별도 확인합니다.

## 아직 구현하지 않은 부분
실제 모델 추론·학습·스트레스 판정, 결과 DB 저장/중복 차단, WebSocket, 테스트 화면, Redis consumer group/ACK/영구 체크포인트, 세션 상태 만료 및 다중 Worker 분산 처리는 없습니다. 단일 Worker 연결 확인용입니다. 장시간 실행 시 세션 상태가 누적되므로 운영용으로 사용하기 전에 정리가 필요합니다. `DUMMY_TEST`는 건강 상태를 의미하지 않습니다.

## 2단계: Spring FCM 발송 (테스트 휴대폰 한 대)

기존 결과 수신 API가 `FcmNotificationService`를 호출합니다. Firebase Admin Java SDK 9.11.0을 사용하며 기본값은 **발송 비활성화**입니다. Firebase 계정이나 앱 없이도 서버와 자동 테스트가 실행됩니다.

### 추가/수정 파일
- `notification/FcmConfiguration.java`: 활성화 시에만 외부 인증 정보로 Firebase를 초기화하고 서버 종료 시 정리.
- `notification/FcmNotificationService.java`: notification + data 메시지 생성, 실제 FCM 발송, 최근 성공 결과 중복 방지.
- `AnalysisController.java`: 검증된 더미 결과 수신 후 발송 서비스 호출.
- `application.properties`: FCM_ENABLED, FCM_PROJECT_ID, FCM_TEST_TOKEN 환경변수 연결.
- `build.gradle`: Firebase Admin SDK 의존성 추가.
- `FcmNotificationServiceTests.java`: Firebase 네트워크 호출을 가짜 객체로 바꿔 비활성화/메시지/중복/실패 후 재시도/필수 설정 검증.
- 기존 `AnalysisControllerTests.java`: 생성자 주입에 맞춰 수정.

### 실제 발송 준비
1. Firebase 프로젝트를 준비하고 Cloud Messaging API 사용 여부를 확인합니다.
2. Firebase 콘솔의 프로젝트 설정 → 서비스 계정에서 서버용 서비스 계정 키를 준비합니다. JSON은 저장소 **밖**에 보관하세요. Android 앱의 google-services.json과는 다른 파일입니다.
3. 같은 Firebase 프로젝트에 등록된 Android 테스트 앱에서 FCM 등록 토큰을 얻습니다. 앱에서 알림 권한과 알림 채널을 준비해야 합니다.
4. 서버를 시작하는 PowerShell에서 아래 환경변수를 설정합니다. 예시 값을 실제 값으로 바꾸되 키 내용과 토큰을 Git이나 채팅에 붙이지 마세요.

```powershell
$env:FCM_ENABLED = 'true'
$env:FCM_PROJECT_ID = 'your-firebase-project-id'
$env:GOOGLE_APPLICATION_CREDENTIALS = 'C:\your-private-folder\firebase-service-account.json'
$env:FCM_TEST_TOKEN = 'your-test-app-registration-token'
.\gradlew.bat bootRun
```

환경변수는 이 PowerShell에서 시작한 서버에 적용됩니다. IntelliJ에서 실행한다면 해당 Run Configuration에 설정합니다. 이미 8080에서 실행 중인 기존 서버는 먼저 직접 종료하세요. 활성화 상태에서 프로젝트 ID/토큰이 비어 있거나 인증 파일을 읽지 못하면 서버 시작이 실패합니다. 설정을 바꾸면 서버를 재시작합니다.

### 재생기 없이 FCM만 확인
서버가 실행된 뒤 다른 PowerShell에서 요청합니다. Redis와 Worker 없이도 결과 API를 직접 테스트할 수 있습니다.

```powershell
$body = @{
    resultId = [guid]::NewGuid().ToString()
    sessionId = 'manual-fcm-test'
    subjectId = 'S2'
    startOffsetMs = 0
    endOffsetMs = 10000
    state = 'DUMMY_TEST'
    isDummy = $true
} | ConvertTo-Json
Invoke-WebRequest -Uri 'http://localhost:8080/api/v1/analysis-results' -Method Post -ContentType 'application/json' -Body $body
```

- 발송 활성화 + 성공: HTTP 202, 서버 `FCM accepted: resultId=..., messageId=...`.
- 휴대폰: `[테스트] 분석 결과 수신`. 실제 스트레스 판정이 아님을 본문에 표시합니다.
- 같은 `$body`를 다시 보내면 HTTP 202, `FCM duplicate skipped`로 발송을 생략합니다.
- 기본 비활성화: HTTP 202와 `FCM disabled`만 출력. 실제 발송 성공을 의미하지 않습니다.
- Firebase 발송 실패: HTTP 503과 서버 `FCM failed` 오류 코드. 성공 처리하지 않으며 재시도할 수 있습니다. 기존 Worker는 503에 2초 간격으로 재시도하므로 토큰/권한 설정 오류도 반복될 수 있습니다. 이 경우 Worker를 Ctrl+C로 멈추고 설정을 바로잡으세요.

`FCM accepted`는 Firebase가 발송 요청을 접수했다는 뜻이지 휴대폰 표시 완료를 의미하지 않습니다. 앱 권한·네트워크를 확인하고 백그라운드/화면 꺼짐 상태에서 직접 확인하세요. 포그라운드에서는 앱에서 알림 표시 처리가 필요합니다. 메시지 TTL은 60초이므로 오래 오프라인인 기기에 낡은 테스트 알림이 뒤늦게 전달되지 않도록 합니다.

FCM만 확인한 다음 기존 Redis → 서버 → Worker → 재생기 순서로 전체 테스트를 진행하세요. **Worker가 과거 Redis 이력도 다시 읽으므로 이전 결과 알림이 여럿 올 수 있습니다.**

### 현재 한계
- 테스트 토큰 한 개로 모든 더미 결과를 보냅니다. 착용자–보호자 연결/로그인/토큰 등록 API는 아직 없습니다. 외부 공개용이 아닌 로컬 연결 테스트 구성입니다.
- 최근 성공 resultId 1,000개만 서버 메모리에 보관합니다. 재시작/캐시 퇴출/다중 서버에서는 중복 발송될 수 있습니다. Firebase 접수 직후 응답 유실이나 서버 종료 때도 중복 가능성이 있습니다. Android 알림 tag에 resultId를 넣지만 정확히 한 번 전달을 보장하지는 않습니다.
- 결과 DB 저장, 영구 중복 방지, 비동기 발송 큐, 발송 이력, 실제 모델, 보호자 앱은 이번 변경에 포함하지 않습니다. API는 FCM 호출이 끝날 때까지 기다립니다.
- Firebase 인증 정보와 테스트 앱 토큰을 설정하기 전에는 실제 발송 검증이 불가능합니다. 자동 테스트는 실제 휴대폰에 알림을 보내지 않습니다.

공식 문서: [Admin SDK 설정](https://firebase.google.com/docs/admin/setup), [메시지 발송](https://firebase.google.com/docs/cloud-messaging/send/admin-sdk).
