# 감지 결과 → 사건 → 워치 녹음 확보 연결

## 구현 범위

새 감지 결과 API를 통해 사건과 녹음 확보 요청을 함께 생성하고, phone-demo의 전경 조회가
요청을 받아 기존 WatchController.onIncidentDetected → 워치 CAPTURE로 연결한다.
실제 스트레스 감지 모델 자체는 구현하지 않았다. WESAD 라벨이나 DUMMY_TEST를 감지로 바꾸지 않는다.
기존 FCM 경로는 더미 연결 시험용이며 실제 보호자 알림 경로로 재사용하지 않는다.

phone-demo가 열린 동안 2초마다 확인한다. 실제 앱에서 화면을 닫아도 즉시 수신하려면
별도 백그라운드 수신·푸시·서비스 연동이 필요하다. 이번 구현을 백그라운드 알림 완료로 표시하지 않는다.

## API

### POST /api/v1/stress-detections

감지 모델/분석 어댑터가 스트레스 의심 변화 한 건을 보고하는 연결 지점이다. 정상 응답은 202다.
요청 예시(값은 구조 설명용이며 실제 수신 기록과 일치해야 한다):

```json
{
  "resultId": "detector-result-001",
  "observationSessionId": 2,
  "sensorSessionId": "watch-wesad-실제-스트림-ID",
  "subjectId": "S2",
  "detectedOffsetMs": 15000,
  "origin": "MODEL",
  "modelName": "실제-분석기에-설정된-모델명"
}
```

- 센서 수신 API의 sessionId는 이 요청의 sensorSessionId다. DB 세션 ID로 파싱하거나 추정하지 않는다.
- detectedOffsetMs는 관찰 세션 기준이다. 원본 WESAD의 과거 시각이나 알림 도착 시각을 사용하지 않는다.
- detectedAt = DB session.startedAt + detectedOffsetMs로 계산한다.
- 해당 DB 세션·스트림·피험자·시간 구간에 실제 수신된 센서 배치가 있어야 한다.
- 종료 세션·다른 스트림·미수신 구간은 409, 미래 시각은 400, 없는 세션은 404다.
- resultId는 전역 고유다. 동일 결과 재전송은 같은 eventId/requestId를 반환하고 다른 내용이면 409다.
- DB 세션 잠금과 결과 ID 고유 제약으로 동시 재전송의 중복 사건을 방지한다.
- 생성 사건은 DETECTED이며 보호자 최초 확인이나 효과를 자동 확정하지 않는다.

응답 예시:

```json
{
  "requestId": 1,
  "resultId": "detector-result-001",
  "sessionId": 2,
  "eventId": 10,
  "detectedAt": "2026-11-14T01:00:15Z",
  "origin": "MODEL",
  "modelName": "실제-분석기에-설정된-모델명",
  "captureStatus": "PENDING",
  "failureCode": null
}
```

MODEL은 호출자가 보고한 출처다. 코드가 모델 실행의 진위·성능을 독자적으로 검증하는 것은 아니다.
현재 프로젝트에 인증·보호자/분석기 권한 관계가 없으므로 이 API에도 인증·인가가 구현됐다고 표시하지 않는다.
실제 공개 배포 전 분석 결과 제출자 인증과 세션 접근 권한을 연결해야 한다. 보호자 ID를 하드코딩하지 않는다.

### GET /sessions/{sessionId}/capture-requests

PENDING 요청 최대 50개를 생성 순서로 반환한다. 빈 목록은 200과 []다.
시연 앱은 한 번에 한 요청을 처리하므로 사용자 조작을 장시간 막는 대량 캡처를 하지 않는다.
영속 DB 대기열이므로 화면 재실행 후에도 요청이 사라지지 않는다.

### POST /sessions/{sessionId}/capture-requests/{requestId}/ack

```json
{"status":"CAPTURED_PARTIAL"}
```

또는 확인 불가 시:

```json
{"status":"FAILED","failureCode":"WATCH_CAPTURE_UNCONFIRMED"}
```

상태는 CAPTURED/CAPTURED_PARTIAL/FAILED다. 동일 ACK 재전송은 멱등 처리하며 다른 결과로 덮어쓰면 409다.
다른 세션의 요청은 404다. FAILED의 failureCode는 영문 대문자·숫자·밑줄 최대 64자 코드만 허용한다.
CAPTURED는 워치에서 파일 확보를 확인했다는 뜻이며 서버 업로드·분석 완료가 아니다.
업로드 202 및 사건 incidentAudio 상태는 기존 API로 따로 확인한다.

## 스마트폰·워치

DetectionCaptureDispatcher는 서버의 eventId/sessionId/detectedAt을 그대로 WatchController에 전달한다.
워치는 현재 녹음 세션을 대조하고 감지 직전 최대 5분을 기존 Outbox에 저장한다.
동일 사건·감지 시각의 재호출은 기존 확보 파일을 재사용한다.

스마트폰은 성공한 워치 응답을 로컬에 저장한 뒤 서버에 ACK한다.
서버 응답 유실 시 캐시된 ACK만 재전송한다. 새 사건이나 불필요한 재캡처를 만들지 않는다.
워치 응답이 없거나 맞지 않으면 3회까지만 시도하며 이후 WATCH_CAPTURE_UNCONFIRMED로 보고한다.
이는 워치에서 파일 생성이 절대로 일어나지 않았다는 확정이 아니라 응답을 확인하지 못했다는 뜻이다.
FAILED 요청은 자동 무한 반복하지 않는다. 수동 복구는 같은 eventId/detectedAt의 CAPTURE를 재호출해 상태를 확인해야 한다.

시연 앱은 감지 출처가 SIMULATION이면 ‘시연용 감지’라고 표시한다.
기존 수동 ‘시연용 사건 생성·녹음 확보’ 버튼은 유지한다.
자동 수신한 사건이 여러 건이면 먼저 선택된 사건의 보호자 확인 대상을 임의로 바꾸지 않는다.
전체 사건 선택 UI와 실제 프론트 앱의 통합은 별도 작업이다.

## 더미·시연 분리

기존 /api/v1/analysis-results는 DUMMY_TEST/isDummy=true 전용이며 새 사건을 만들지 않는다.
새 API에서 origin=SIMULATION을 사용하려면 DETECTION_SIMULATION_ENABLED=true를 설정해 서버를 재시작한다.
기본은 false다. 시연 결과는 출처를 별도로 저장하고 MODEL로 바꾸지 않는다.
라벨 기반 또는 타이머 기반 감지를 자동으로 추가하지 않았다.

## DB·검증

기존 spring.jpa.hibernate.ddl-auto=update 방식에 따라 stress_detections 테이블과
sensor_batch_receipts.start_offset_ms/duration_ms를 추가한다.
기존 수신 기록의 새 필드는 nullable이며, 원래 시간 구간이 없는 과거 기록을 추정해서 채우지 않는다.
따라서 새 API 시험에는 변경된 서버가 수신한 새 센서 배치를 사용한다.
세션 analysis 상태는 현재 기존 관찰 API 계약을 유지하며, 이 API만으로 분석 작업 전체가 정상 실행 중이라고 표시하지 않는다.

검증 대상은 사건 생성·중복/동시성·스트림 연결·시각·ACK·더미 경로 분리 및 스마트폰 전달 계약이다.
실제 감지 모델, FCM 실전 알림, 페어링된 에뮬레이터의 전체 실행 성능 검증은 별도다.

검증 결과: 서버 24개(신규 감지 연결 10개, 기존 더미 API 2개, 녹음 보관·워커 12개),
Android/JVM 38개(core 29개, 워치 계약 5개, 스마트폰 전달 4개) 통과.
워치·스마트폰 시연 APK 빌드와 스마트폰 시연 앱 lintDebug 통과.
