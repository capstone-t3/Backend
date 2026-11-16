# Wear OS WESAD 재생: 데이터 준비·단독 재생·START 연동

## 현재 완료 범위

기존 capstone/replay/replay.py의 WESAD 손목 BVP·ACC·EDA 배치 형식을 유지하는
capstone/replay/export_wear_dataset.py를 추가했다. 기존 Python 전송 재생기는 변경하지 않았다.
2단계에서 워치 앱의 파일 읽기·단독 재생·중지 화면을 추가했다.
3단계에서 기존 START 명령에 녹음·WESAD 재생·센서 서버 전송을 함께 연결했다.
실제 센서 측정이나 스트레스 감지를 구현한 단계가 아니다.

## 생성

프로젝트 루트 PowerShell:

```powershell
.\audio-analysis\.venv\Scripts\python.exe capstone/replay/export_wear_dataset.py
```

실행 Python에는 기존 replay/requirements.txt 또는 capstone/replay/requirements.txt의 numpy가 필요하다.
이번 검증은 이미 numpy가 설치된 audio-analysis 가상환경을 사용했다. TensorFlow를 사용하는 작업은 아니다.
기본 입력은 기존 replay.py와 같은 로컬 Kaggle 캐시의 WESAD/S2/S2.pkl이다.
Pickle은 신뢰할 수 있는 기존 WESAD 파일만 사용한다. 자동 다운로드나 서버 호출은 하지 않는다.

기본 출력: wear-recorder/wear/src/main/assets/replay/wesad_demo.json.
기본 구간: 원본 시작부터 360초(6분). 파일은 덮어쓰지 않는다.
기본 생성 파일은 Git에서 제외하며 앱 빌드 전 로컬에서 생성한다.
원본 .pkl을 APK에 포함하지 않는다.

다른 구간을 새 파일로 내보내는 예:

```powershell
.\audio-analysis\.venv\Scripts\python.exe capstone/replay/export_wear_dataset.py `
  --start-second 600 --duration-seconds 360 `
  --output wear-recorder/wear/src/main/assets/replay/wesad_offset600.json
```

해당 구간의 라벨이 스트레스인지 여부를 이 도구는 판정하지 않는다.
기본 첫 6분 역시 스트레스 구간이라는 보장이 없다. 라벨에 따른 사건 강제 생성도 하지 않는다.
기본값과 다른 파일을 만들어도 자동으로 워치가 선택하지 않는다. 다음 단계에서 로더에 연결해야 한다.

## 파일 계약: schemaVersion=1

| 필드 | 의미 |
|---|---|
| sourceType | WESAD_REPLAY. 실측 워치 데이터와 구분 |
| subjectId | WESAD 피험자 식별자. 서버의 아동 ID가 아님 |
| sourceStartOffsetMs | 원본 WESAD에서 선택한 시작 위치 |
| durationMs | 내보낸 전체 길이 |
| sampleRatesHz | bvp=64, acc=32, eda=4 |
| batches | 원본 순서대로 나열한 1초 배치 |

각 배치는 sequence(0부터), startOffsetMs(0부터 1000씩), durationMs=1000,
bvp 숫자 64개, acc의 {x,y,z} 32개, eda 숫자 4개를 가진다.
정규화·리샘플링·임의 값 보충 없이 원본 값을 유지한다.
요청한 길이가 실제 데이터보다 길거나 선택 구간에 NaN/Infinity가 있으면 실패한다.

재생 구간을 원본 중간에서 잘라도 배치 시간축은 0부터 시작한다.
sourceStartOffsetMs를 새 관찰 세션의 시간축에 더하면 안 된다.
이후 워치의 실제 재생 시작과 서버 관찰 세션·녹음 시각을 연결해야 한다.

이 파일은 서버 요청 본문 자체가 아닌 재생용 입력이다.
워치 전송 시 subjectId와 배치 내용에 다음 값을 실행 시점에 결합해야 한다:

- sessionId: 이번 재생 실행의 고유 스트림 ID
- observationSessionId: 서버에서 발급한 실제 관찰 세션 ID
- sentAt: 실제 전송 시각

DB 세션 ID나 과거 전송 시각을 데이터셋에 고정하지 않는다.
signalSource 같은 서버에 없는 새 필드를 임의로 API에 추가하지 않는다.
sourceType은 앱용 파일 메타데이터이며 서버에 출처를 별도 보존하는 정책은 후속 연결 시 확인한다.

## 검증

```powershell
cd capstone/replay
..\..\audio-analysis\.venv\Scripts\python.exe -m unittest test_export_wear_dataset
```

7개 테스트: 원본 구간·샘플 수·상대 시각 보존, 세션/라벨 비고정,
불완전 구간·잘못된 구간·신호 형태·비유한 값 거부, 파일 읽기/쓰기 및 덮어쓰기 방지.
실제 로컬 S2.pkl로 360개 배치, 360000ms, 527661바이트 파일 생성에 성공했다.

## 2단계: 워치 단독 재생

워치 앱의 기존 관찰 녹음 화면에서 ‘WESAD 재생 테스트’를 누른다.
이 화면은 실제 센서 수집·서버 전송·마이크 시작과 별도이며 마이크 권한 없이 테스트할 수 있다.
데이터를 읽은 뒤 ‘재생 시작’을 누르면 첫 1초가 지난 시점에 sequence=0 배치를 읽고,
그 후 1초마다 다음 배치를 재생한다. 진행률은 읽은 배치 수이며 서버 수신 성공 횟수가 아니다.
화면에 WESAD 피험자와 진행 초, 배치별 샘플 수를 표시한다.

- ‘재생 중지’ 후 배치를 더 읽지 않는다. 다시 시작하면 처음부터 재생한다.
- 파일 끝에서 COMPLETED로 종료한다. 자동 반복하지 않는다.
- 화면 이탈·앱 백그라운드 전환 시 중지한다. 화면을 켜 두는 단독 테스트 단계다.
- 기기 일시 정지 등으로 다음 배치 마감보다 1초 이상 늦으면 FAILED로 중지한다.
  지난 배치를 현재 생체신호인 것처럼 한꺼번에 밀어내지 않는다.
- 실행 스케줄은 elapsedRealtimeNanos 기준이다. 원본 데이터셋의 시각이나 PC 벽시계를 사용하지 않는다.
- 스키마 버전·출처·샘플링 주기·배치 순서·시간·유한값·파일 크기를 검증한다.
- 파일이 없거나 손상되면 오류를 표시하고 재생 버튼을 활성화하지 않는다.

```powershell
cd wear-recorder
$env:GRADLE_USER_HOME = 'C:\Users\stell\.gradle'
.\gradlew.bat :core:test :wear:assembleDebug :wear:lintDebug
```

3단계에서 아래와 같이 기존 sensor-batches API 전송과 스마트폰 START 명령을 연결했다.

검증 결과: 새 재생 테스트 8개 포함 core 테스트 총 23개 통과,
wear debug APK 빌드와 lintDebug 완료(오류 0개, 경고 8개).
이번 환경에서는 adb를 실행하지 못해 에뮬레이터 설치·화면 조작은 미검증이다.

## 3단계: START로 녹음·재생·전송 함께 실행

현재 통신은 기존 페어링된 스마트폰의 Wear OS Data Layer를 유지한다.
워치에서 마이크·알림 권한을 허용하고 ‘관찰 준비’를 켠 후,
스마트폰 시연 앱에서 ‘관찰 시작’을 누른다. 서버 세션 생성·시각 동기화 후 기존 START가 전달된다.

START는 데이터셋·서버 URL·시각 매핑 검증 후 실제 녹음을 시작하고 WESAD 전송 스레드를 시작한다.
시작 실패 시 녹음·전송을 모두 정리한다. 다른 세션의 실행 중인 녹음은 새 START로 덮어쓰지 않는다.
같은 소유 스마트폰·같은 세션의 중복 START는 재생을 처음부터 반복하지 않고 현재 상태를 응답한다.
지연된 이전 실행의 오류 콜백이 새 실행을 중지하지 않도록 실행 토큰을 대조한다.

첫 1초가 지난 후 POST /api/v1/sensor-batches로 배치를 하나씩 전송한다.
기존 subjectId/sequence/durationMs/bvp/acc/eda 형식을 유지하고 다음을 실행 시점에 채운다.

- sessionId: watch-wesad-UUID. 재생 실행마다 새 스트림 ID.
- observationSessionId: 스마트폰이 START로 전달한 실제 DB 관찰 세션 ID.
- startOffsetMs: 시각 매핑으로 계산한 재생 시작의 관찰 세션 오프셋 + 배치의 상대 오프셋.
- sentAt: 전송 시점의 매핑된 UTC. 데이터셋의 과거 시각이나 PC 벽시계를 사용하지 않는다.

원본 WESAD의 sourceStartOffsetMs는 관찰 세션 시각에 더하지 않는다.
실제 녹음 시작과 재생 시작은 명령 내에서 순차 실행되며 같은 나노초에 시작한다고 가정하지 않는다.
sensorStartedOffsetMs로 재생 시작 위치를 상태에 노출하고 기존 녹음 시각 매핑을 재사용한다.
현재 서버는 별도 sourceType 필드를 받지 않으므로 요청에 새 필드를 임의로 추가하지 않는다.
WESAD_REPLAY 출처는 워치 상태와 watch-wesad- 스트림 이름에 표시한다. 실측 신호로 표시하지 않는다.

서버는 Redis Stream과 관찰 세션 수신 기록을 저장한다. Redis와 Spring 서버가 모두 실행 중이어야 한다.
202와 QUEUED, 요청과 일치하는 sessionId/sequence, 비어 있지 않은 streamId를 확인한 배치만 접수 건수에 포함한다.
QUEUE 접수는 감지 모델 실행·스트레스 감지·사건 자동 생성 성공을 뜻하지 않는다.

### 상태 응답

기존 RECORDING ACK와 recording/sessionId를 유지하며 다음을 추가한다:

- sourceType=WESAD_REPLAY, replaying, replayStatus(READY/RUNNING/STOPPED/COMPLETED/FAILED)
- sensorStreamId, sensorObservationSessionId, sensorStartedOffsetMs
- sensorAcceptedBatches, sensorTotalBatches, sensorFailureCode
- sensorLastAcceptedAt: 워치가 성공 ACK를 확인한 시점의 매핑 UTC. 서버 수신 시각 그 자체는 아니다.

시작 ACK는 recording=true, replaying=true이며 아직 sensorAcceptedBatches=0일 수 있다.
스마트폰은 두 시작 상태를 모두 검증한다. 서버 수신 여부는 별도 상태 조회와 서버 세션 수신 기록으로 확인한다.
워치·스마트폰 시연 앱 화면에 WESAD 상태와 서버 접수 건수를 표시한다.

### 종료·오류 정책

- STOP·워치 준비 해제·서비스 종료는 녹음과 이후 센서 전송을 함께 중지한다.
- 전송 취소 시 진행 중 연결도 닫는다. 이미 서버가 접수한 배치는 취소·삭제되지 않으며 응답 유실 시 접수 여부가 불명확할 수 있다.
- 센서 전송 오류나 마이크 오류는 두 작업을 함께 정리하고 오류 코드를 상태에 남긴다. 오류를 정상 수신·무음으로 표시하지 않는다.
- 배치 자동 재전송·리다이렉트·무한 오프라인 적재를 하지 않는다. 이미 접수됐는지 모르는 배치를 임의로 반복하지 않는다.
- 연결/응답 제한 시간은 각각 1.5초다. 실제 1초 전송 주기에서 지연이 누적되면 SENSOR_REPLAY_TIMING_GAP으로 중지한다.
- 데이터 끝에서는 재생·신호 전송만 COMPLETED로 끝나고 녹음은 계속한다. 마지막 감지 통지 지연에 대응할 수 있도록 버퍼를 유지한다.
  스마트폰 관찰 종료로 녹음을 끝낸다. 자동 반복하지 않는다.
- 기존 CAPTURE·녹음 업로드·보호자 최초 확인 후 분석 정책은 유지한다.

이번 단계는 실제 워치 센서 수집·실제 감지 모델 연결·페어링 없는 서버 명령 수신을 구현한 것이 아니다.
스마트폰 기존 프론트 앱에는 phone 모듈 통합이 필요하며 phone-demo는 별도 시연 앱이다.

### 실행 순서와 검증 범위

1. 변환 도구로 assets/replay/wesad_demo.json을 생성하고 워치·phone-demo APK를 빌드한다.
2. 같은 applicationId·서명인 스마트폰 앱과 워치 앱을 설치하고 Wear OS 페어링을 완료한다.
3. Spring Boot·Redis를 실행하고 두 기기에서 접근 가능한 같은 backendUrl을 설정한다.
   같은 개발 PC의 에뮬레이터에서는 보통 http://10.0.2.2:8080을 사용한다.
   실제 휴대폰에서 localhost/10.0.2.2를 그대로 사용하면 개발 PC를 가리키지 않는다.
4. 워치에서 마이크·알림 권한을 허용하고 관찰 준비를 켠다.
5. phone-demo에서 아동 ID로 관찰 시작. 녹음·재생 시작 확인 후 워치 상태를 조회해 접수 건수 증가를 확인한다.
6. GET /sessions/{sessionId}에서 signalReception.sourceSessionId가 워치의 sensorStreamId와 같은지,
   실제 수신 기록이 있는지 확인한다. 분석 상태가 정상이라고 추정하지 않는다.
7. 관찰 종료 후 recording=false, replaying=false를 확인한다.
   이미 진행 중이던 요청의 접수와 이후 새로운 배치 전송을 구분한다.

구현 위치:
- core/CombinedObservation: 녹음→재생 시작과 실패 시 정리
- core/SensorBatchUpload: 202 전용 센서 HTTP 전송·취소
- wear/LiveSensorReplay: 시간 스케줄·세션 연결·전송 상태
- wear/SensorBatchJson: 기존 API 요청 생성·응답 대조
- wear/RecorderService: START·STOP·마이크 오류와 연결
- phone/WatchController 및 phone-demo: 두 시작 상태 확인·진행 상태 표시

3단계 검증: core 29개 + wear 계약 5개 = 34개 테스트 통과.
로컬 HTTP 서버로 실제 POST 형식·202 응답·리다이렉트 거부·취소를 검증했다.
워치와 phone-demo debug APK 빌드 및 lintDebug 통과.
실제 페어링·마이크·Spring/Redis 서버를 연결한 에뮬레이터 전체 실행은 미검증이다.
기존 실제 감지 모델→사건 자동 생성 연결까지 완료했다고 표시하지 않는다.
