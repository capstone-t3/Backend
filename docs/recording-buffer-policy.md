# 워치 5분 버퍼와 보호자 확인 후 서버 분석

## 목표 흐름과 구현 범위

```text
관찰 세션 시작 → 워치에서 실제 마이크 녹음 시작
→ 최근 5분 순환 버퍼 유지
→ 실제 감지 시각 전달 → 감지 직전 구간 고정·파일 생성
→ 사건 ID·DB 세션 ID·녹음 시작/종료 시각과 함께 서버로 전송
→ 워치 녹음은 계속 진행
→ 서버는 녹음 보관 → 보호자 최초 확인 → 분석 대기열 → YAMNet·STT·상황 초안
```

서버의 확인 전 보관·확인 후 자동 분석은 구현했다.
후속 [Wear OS 프로젝트](../wear-recorder/README.md)에 워치 녹음·버퍼·추출·전송 및 안드로이드 연동 모듈을 추가했다.
APK 빌드와 핵심 알고리즘은 검증했으며 실제 기기 통합은 미검증이다.
세션 생성 성공을 실제 녹음 시작 성공으로 표시하지 않는다. 기존 실제 스트레스 모델의 자동 사건 생성·워치 통지 연결도 별도 작업이다.

## 워치용 저장 API

`POST /events/{eventId}/audio/recordings`, multipart/form-data:

- file: 재생 가능한 사건 녹음 파일
- metadata: Content-Type application/json 파트

```json
{
  "sessionId": 2,
  "recordingStartedAt": "2026-11-10T03:02:00Z",
  "recordingEndedAt": "2026-11-10T03:07:00Z"
}
```

사건 ID는 URL에서, 세션 ID와 시각은 metadata에서 받는다. 최초 확인 전에도 보관 가능하며 업로드 요청에서 모델을 실행하지 않는다.

```powershell
curl.exe -i -X POST http://localhost:8080/events/10/audio/recordings `
  -F "file=@incident.webm" -F "metadata=@metadata.json;type=application/json"
```

성공은 202와 Location: /events/{eventId}/audio 및 기존 사건 상세 DTO다. 예시의 세션 시작은 03:00, 감지 시각은 03:07이다.

```json
{
  "eventId": 10,
  "sessionId": 2,
  "status": "DETECTED",
  "incidentAudio": {
    "id": 101,
    "inputKind": "INCIDENT_AUDIO",
    "status": "WAITING_CONFIRMATION",
    "stage": "WAITING_CONFIRMATION",
    "clipStartOffsetMs": 120000,
    "recordingStartedAt": "2026-11-10T03:02:00Z",
    "recordingEndedAt": "2026-11-10T03:07:00Z",
    "uploadedAt": "2026-11-10T03:07:02Z",
    "processingStartedAt": null,
    "declaredWindowComplete": true,
    "transcription": null,
    "environmentalAudio": null
  },
  "aiProcessing": null
}
```

기존 `GET /events/{eventId}/audio`와 사건 상세로 상태를 조회한다. 서버 파일 경로는 반환하지 않는다.
실제로 이미 확인됐거나 워커가 선점한 경우 응답 상태는 QUEUED/PROCESSING 등 현재 상태일 수 있다.

기존 `POST /events/{eventId}/audio`는 호환을 위해 유지한다. 이 API는 확인 후 동기 업로드·즉시 분석, 성공 201이다.
워치 자동 전송은 새 recordings 경로를 사용한다. 같은 파일을 두 경로로 중복 전송하지 않는다.

## 최초 확인과 분석 시작

기존 `POST /events/{eventId}/confirmation`과 세 선택지를 재사용한다.

| 최초 확인 | 저장된 녹음 상태 | 서버 동작 |
|---|---|---|
| 미선택 또는 UNCERTAIN | WAITING_CONFIRMATION | 파일 보관, 모델 미호출 |
| DISTRESS_CONFIRMED | QUEUED | DB 대기열에서 자동 선점 후 분석 |
| FALSE_ALARM | SKIPPED | 모델·안내 생성하지 않음. 시스템 실패와 구분 |

확인 API는 확인 결과와 QUEUED 전환만 같은 트랜잭션에 저장하고 신속히 반환한다.
워커는 커밋된 QUEUED 중 DISTRESS_CONFIRMED인 사건만 분석한다.
확인이 업로드보다 먼저 도착해도 업로드 시 QUEUED로 등록한다.
오알림 확인 후 지연 도착한 업로드는 SKIPPED로 보관하며 분석하지 않는다.
오알림 원본의 보관/삭제 기간은 별도 정책이 필요하며 자동 삭제하지 않는다.

실행 시 사건 행을 잠그고 상태를 재확인해 여러 워커가 같은 파일을 동시에 분석하지 못하게 한다.
환경음·STT·LLM 호출은 DB 트랜잭션 밖에서 기존 SituationService와 PythonAiRunner를 재사용한다.
최초 확인 결과를 처리 상태나 피드백 outcome으로 덮어쓰지 않는다.

처리 단계는 QUEUED → PROCESSING(ENVIRONMENT → STT → SITUATION) → COMPLETED/FAILED다.
성공하면 사건 상태는 기존 AWAITING_CONFIRMATION이며 상황 초안의 일치 확인은 별도로 필요하다.
YAMNet 실패는 별도 환경음 실패로 남기고 STT를 계속한다. STT/LLM 실패는 FAILED로 보존한다.

## 녹음 구간·중복 검증

- sessionId가 사건의 실제 DB 세션 ID와 다르면 400이다.
- 녹음 시작은 세션 시작 이후이며 감지 시각의 직전 5분 범위 안이어야 한다.
- 녹음 종료는 시작보다 뒤이며 감지 시각 이후일 수 없다. 세션 종료 시각이 있으면 그 이후 구간도 거부한다.
- 메타데이터 시각은 밀리초로 정규화해 저장하고 clipStartOffsetMs를 서버에서 계산한다.
- 5분 미만 구간도 허용한다. 세션 초기·마이크 시작 지연·버퍼 유실을 무음으로 채우지 않는다.
- declaredWindowComplete는 선언한 경계가 [max(세션 시작, 감지 시각-5분), 감지 시각)과 일치하는지다.
  세션 초기에는 5분 미만이어도 세션 내 목표 구간 전체이면 true다. 실제 파일의 연속성이나 샘플 길이를 증명하는 필드가 아니다.
- 같은 사건에 동일 파일 SHA-256·정규화된 시각으로 재전송하면 202로 기존 레코드를 반환한다. 파일/작업을 중복 생성하지 않는다.
- 다른 파일 또는 다른 시각을 재전송하면 409다. 없는 사건은 404, 누락·잘못된 메타데이터는 400이다.
- 기존 파일 검증의 빈 파일 400, 지원하지 않는 형식 415, 25,000,000바이트 이상 413을 유지한다.

이 검증은 선언된 시각과 사건 연결을 검증한다. 실제 파일이 그 시각에 녹음됐는지, 내부 길이가 선언과 맞는지는 이 단계에서 검증하지 않는다.
서버는 확인 전 STT/YAMNet을 돌려 이를 추정하지 않는다. 기기 코드와 실제 오디오를 이용한 통합 검증이 필요하다.

기기·모델·리플레이의 시간 기준을 명시적으로 연결해야 한다. 통지 수신·보호자 확인 시각을 감지 시각으로 바꾸지 않는다.
리플레이 문자열 sessionId와 DB 세션 ID를 동일시하지 않는다.

최근 5분만 순환 보관하면 통지 지연으로 앞부분이 삭제됐을 수 있다. 실제 확보 구간과 누락을 표시한다.
항상 5분을 보장하려면 감지와 동시에 기기에서 구간을 고정하거나 별도 지연 여유 버퍼가 필요하다.
버퍼를 임의로 늘리거나 누락 구간을 만들어내지 않는다. 버퍼 길이는 서버 원본 보관 기간과 별개다.

## 워커·장애·재시도

```properties
app.incident-processing.enabled=${INCIDENT_AUDIO_WORKER_ENABLED:true}
app.incident-processing.poll-delay-ms=${INCIDENT_AUDIO_POLL_DELAY_MS:5000}
```

기본적으로 약 5초 간격으로 대기열을 조회하며 한 번에 한 녹음을 처리한다.
긴 분석 중에는 다음 파일이 대기한다. 실행 중인 다른 사건 분석/안내와 충돌하는 후보는 선점하지 않는다.
대기 상태는 DB에 있어 재시작 후에도 조회할 수 있다. PROCESSING 도중 서버가 강제 종료된 작업의 자동 복구는 미구현이다.

확인·업로드 순서와 무관하게 작업을 연결한다. 네트워크 응답 유실 시 GET으로 상태를 확인하거나 동일 파일·시각으로 다시 업로드할 수 있다.
실패한 유료 처리를 자동으로 반복하지 않는다. 저장된 FAILED는 기존 POST .../audio/retry로 명시적으로 재시도한다.
확인/분석 대기 중인 녹음을 환경음 재시도 API로 중복 실행하지 못하게 한다.
기존 환경음 실패 재시도는 유지하며 기록 시각도 다음 시도에 보존한다.

기존 OpenAI/STT/YAMNet 설정은 그대로 사용한다. 워커를 끄면 QUEUED는 보관되지만 자동 분석하지 않는다.
SQL 트랜잭션과 파일시스템은 분산 원자성이 없으므로 강제 종료 시 고아 파일 정리는 별도 운영 과제다.

## DB·권한·워치 측 남은 작업

기존 ddl-auto=update 방식으로 event_ai_records의 녹음 시각/원본 해시/처리 시작 시각과 상태·인덱스를 반영한다.
기존 즉시 분석 레코드는 새 녹음 시각 필드가 null이어도 호환된다. 실제 운영 MySQL 변경은 실행하지 않았다.
워치 인증·아동-보호자 관계는 미구현이며 하드코딩한 ID로 대신하지 않는다.

워치 앱에서는 다음을 구현해야 한다:

1. 세션 시작/종료와 실제 마이크 시작/중지·권한·오류 처리
2. 최근 5분 순환 버퍼와 감지 시각 이전 구간만 추출
3. 파일을 전송하는 동안 녹음을 계속하며 다음 사건도 독립 처리
4. 재생 가능한 단일 파일과 정확한 세션 ID·UTC 시각 전송
5. 연결 끊김·부족 구간·시계 차이·재전송 상태 표시

위 워치 기능의 코드는 wear-recorder에 추가했다. 실제 스마트폰 앱 콜백 연결과 워치→서버 실기기 통합 검증은 남아 있다.

## 검증 결과

Java 전체 123개 테스트 통과. 최초 업로드 시각 보존을 보완한 뒤 녹음 보관·환경음 핵심 22개를 추가 재검증했다.
H2/MockMvc와 대체 AI 응답으로 다음을 확인했다:

- 확인 전 저장 시 STT/YAMNet/LLM이 호출되지 않음
- 확인/업로드 순서가 바뀌어도 QUEUED 전환 및 기존 분석 파이프라인 연결
- 오알림 SKIPPED, 판단 어려움 대기, 중복 전송·잘못된 시각/세션 검증
- 두 스레드가 동시에 선점해도 하나만 PROCESSING으로 전환
- 실패를 자동 반복하지 않고, 재시도 후 원래 녹음·업로드 시각을 보존
- 기존 최초 확인·즉시 분석·환경음·피드백 API 회귀

실제 워치, 운영 MySQL 스키마 적용, 실제 유료 STT/LLM 호출은 이번 검증에 포함하지 않았다.
