# 와이어프레임과 백엔드 연결

## 1. 최초 상황 확인

저장소에는 실제 모바일 화면/버튼 이벤트 코드가 없다.
기존 백엔드에는 최초 확인 엔드포인트도 없었으며, feedback은 대응 후 관찰을 추출·저장하는 API였다.
따라서 기존 버튼과 API가 이미 연결됐다고 가정하지 않고 아래 계약을 새로 추가했다.
최초 구현의 두 선택지는 이후 세 선택지로 확장했다. 최신 계약은 [최초 확인 정책](initial-confirmation-policy.md)을 따른다.

| 프론트에서 사용할 문구 | confirmation 저장 값 | 의미 |
|---|---|---|
| 스트레스 상황으로 보임 | DISTRESS_CONFIRMED | 보호자가 그렇게 관찰함. 분석 진행 가능 |
| 오알림 | FALSE_ALARM | 명시적 오알림 확인. 분석·안내 중단 |
| 판단 어려움 | UNCERTAIN | 스트레스로 확정하지 않음. 분석·안내 대기 |

미응답이나 판단 어려움을 자동으로 오알림으로 판정하지 않는다.
사용자가 선택 후 다음을 누를 때 아래 API를 호출하고 성공한 뒤 이동한다.
FALSE_ALARM이면 최초 확인 흐름에서 관찰 화면으로 복귀할 수 있다. 관찰 세션 종료 요청은 아니다.
실제 프론트 이벤트 연결은 이 저장소에 코드가 없어 수행하지 않았다.

`POST /events/{eventId}/confirmation`

```json
{"confirmation":"FALSE_ALARM"}
```

성공은 200과 사건 상세 DTO다. 상세에 initialConfirmation, initiallyConfirmedAt을 추가했다.
새 필드는 기존 사건에서 null이다. EventStatus는 처리 단계이며 확인 결과로 사용하지 않는다.
최초 확인은 EventOutcome, actualResponse를 변경하지 않는다.
즉 최초 오알림 확인만으로 목록의 효과 outcome을 FALSE_ALARM으로 덮어쓰지 않는다.
기존 feedback 계약의 EventOutcome.FALSE_ALARM은 호환을 위해 유지하되 최초 확인과 저장 위치가 다르다.
이후 feedback 저장도 initialConfirmation을 바꾸지 않는다.

같은 선택 재전송은 200이며 확인 시각을 유지한다. UNCERTAIN은 나중에 두 확정 선택 중 하나로 변경할 수 있다.
그 외 다른 선택으로 덮어쓰기는 409다.
누락/null/정의되지 않은 선택은 400, 없는 사건은 404다.
인증 도입 시 사건 조회 후 최초 확인 권한 검증을 연결해야 한다.

## 2. 목록 응답

GET /sessions/{sessionId}/events와 GET /children/{childId}/events는 공유 DTO를 사용한다.

```json
[
  {
    "eventId":10,
    "detectedAt":"2026-11-05T03:10:00Z",
    "status":"CLOSED",
    "summary":"큰 소리가 있었던 상황",
    "outcome":"EFFECTIVE"
  }
]
```

summary/outcome이 없으면 각각 null이다. guardianContext는 목록에 포함하지 않는다.
보호자 원문으로 summary를 즉석 대체하거나 목록 조회 시 LLM을 호출하지 않는다.
기존 최신순(동시각 id 내림차순), 빈 배열, 세션/아동 미존재 404 동작을 유지한다.

## 3. 아동 프로필

POST /children, PATCH /children/{childId}, GET /children/{childId}에 age와 discomfortSignals를 추가했다.

```json
{"age":6,"discomfortSignals":["울음","귀를 막음"]}
```

- age: 만 나이를 나타내는 0 이상의 Integer. 과거 데이터 및 생성 시 생략/null은 null(미등록)이다.
  PATCH 생략/null은 유지한다. 0은 유효하다. 음수/소수는 400이다.
  정수 요청 필드에 대한 소수의 자동 절삭은 spring.jackson.deserialization.accept-float-as-int=false로 비활성화했다.
  생년월일로 계산하는 값이 아니므로 나이가 바뀌면 프로필에서 갱신해야 한다.
- discomfortSignals: 생성 시 생략/null은 [], PATCH 생략/null은 유지, []는 비우기,
  값이 있으면 목록을 교체한다. 빈 문자열/공백/null 원소는 400이다.
- avoidMethods: 보호자가 피해야 할 대응 방법 목록이며 불편 신호와 별개로 유지한다.

기존 ddl-auto=update로 children.age nullable 컬럼과 child_discomfort_signals 컬렉션 테이블을 추가한다.
최초 확인 필드 2개도 observation_events에 nullable로 추가한다. 실제 MySQL 변경은 별도 검증이 필요하다.

## 4. 관찰 화면 상태

기존 GET /sessions/{sessionId} 필드 5개를 유지하고 signalReception과 analysis를 추가했다.
다음은 연결·수신 근거가 전혀 없는 예시다.

```json
{
  "sessionId":2,
  "childId":2,
  "startedAt":"2026-11-05T03:00:00Z",
  "endedAt":null,
  "status":"OBSERVING",
  "signalReception":{
    "status":"UNKNOWN",
    "lastReceivedAt":null,
    "sourceSessionId":null,
    "subjectId":null,
    "timeoutSeconds":15
  },
  "analysis":{
    "status":"UNKNOWN",
    "lastActualResultAt":null,
    "lastDummyResult":null
  }
}
```

### 수신 기록

POST /api/v1/sensor-batches가 유효한 배치를 Redis Stream에 등록한 뒤 DB 수신 기록을 남긴다.
기록에는 외부 sessionId/subjectId, 선택적인 DB 관찰 세션 FK, sequence, streamId,
서버 UTC 수신 시각을 저장한다. 센서 원시값을 DB에 중복 저장하지 않는다.
Redis 등록 실패 시 수신 기록을 남기지 않는다.

GET은 연결된 기록의 최신 서버 수신 시각으로만 판정한다.

- UNKNOWN: 연결된 수신 기록이 없거나 서버 시계 역행으로 수신 시각이 현재보다 미래임.
- RECEIVING: 최근 수신 기록이 있으며 경과 시간이 설정값 이내임(경계 포함).
- STALE: 마지막 수신 후 설정값보다 오래 지남.

app.observation.signal-timeout-seconds의 기본값은 15이며 0 이하는 허용하지 않는다.
기본 1초 배치 전송에서 15초 동안 새로 수신되지 않으면 STALE이다.
클라이언트 sentAt, 신호 offset, OBSERVING 여부로 정상 상태를 만들지 않는다.
이는 최근 서버 수신 상태이며 물리적인 블루투스 연결이나 신호 품질 판정이 아니다.
세션이 종료돼도 별도 송신기가 계속 보내면 실제 수신 근거는 남는다. UI는 세션 종료 상태도 함께 확인한다.
10초 재생이 끝나고 추가 전송이 없으면 15초 뒤 STALE이 되는 것이 정상이다.

Redis와 DB는 분산 트랜잭션이 아니다. Redis 등록 후 DB 저장에 실패하면 요청은 실패해도
Stream에 메시지가 남을 수 있다. GET은 성공적으로 보존된 DB 기록에만 근거하므로 정상 수신을 추정하지 않는다.

### 외부 재생기 세션과 DB 세션 연결

기존 replay/replay.py는 replay-s2-UUID 문자열을 생성하며 DB 세션을 생성하거나 연결하지 않았다.
두 sessionId가 숫자 또는 같은 문자열처럼 보여도 자동 연결하지 않는다.
기존 요청은 그대로 수신하되 observationSessionId가 없으면 특정 DB 세션의 상태에 반영하지 않는다.
과거 미연결 기록도 나중에 임의로 소급 연결하지 않는다.

연결하려면 정상 생성한 DB 관찰 세션 ID를 매 배치의 observationSessionId로 명시한다.

```json
{"sessionId":"replay-s2-...","subjectId":"S2","observationSessionId":2}
```

위 예시는 추가 메타데이터 부분만 표시했다. 기존 배치 신호·시각 필드도 필요하다.
없는 DB ID는 Redis 등록 전에 404, 0/음수는 400이다. 이 값은 인증된 소유 관계를 증명하지 않는다.
인증 도입 시 해당 세션의 데이터 등록 권한을 검증해야 한다.

재생기 연결 실행 예:

```powershell
python replay/replay.py --observation-session-id 2
```

더미 작업자는 같은 외부 실행의 연결 값이 중간에 바뀌면 거부하며,
지정된 DB ID만 분석 콜백에 전달한다. 외부 sessionId/subjectId를 바꾸지 않는다.

### 분석 상태

현재 분석 콜백 POST /api/v1/analysis-results는 DUMMY_TEST/isDummy=true만 지원한다.
실제 모델 작업 등록·실행·결과 저장 파이프라인은 없다. 따라서 실제 분석 상태는 UNKNOWN이다.
센서 Redis 등록을 분석 시작 또는 완료로 취급하지 않는다.
실제 분석 작업/결과가 생기면 별도 기록에서 상태를 산출하도록 SessionTelemetryService.getAnalysis를 확장해야 한다.

더미 콜백에 observationSessionId가 명시돼 있고 콜백 처리가 성공하면 별도 DB 테이블에 저장한다.
같은 resultId 재시도는 수신 시각을 갱신하지 않는다.
더미가 수신되어도 실제 status와 lastActualResultAt은 UNKNOWN/null이다.

```json
{
  "status":"UNKNOWN",
  "lastActualResultAt":null,
  "lastDummyResult":{
    "resultId":"...",
    "receivedAt":"2026-11-05T03:10:00Z",
    "state":"DUMMY_TEST",
    "isDummy":true
  }
}
```

실제 결과를 가장한 isDummy=false/STRESS 요청은 기존 정책대로 400으로 거부한다.
FCM 테스트 알림 전송이 실패한 콜백은 성공한 더미 수신 기록으로 저장하지 않는다.
마이크·녹음은 서버에서 관찰할 근거가 없으므로 recordingStatus 같은 필드를 추가하지 않았다.
프론트는 마이크/녹음 상태를 자체 관리해야 한다.

DB에는 sensor_batch_receipts, dummy_analysis_receipts 및 조회 인덱스를 ddl-auto=update로 추가한다.
인증·권한 검증은 여전히 미구현이다. 실제 워치/Redis/MySQL/실제 모델 연동은 이번 자동 테스트 범위 밖이다.

## 검증 결과

Java 전체 73개 테스트 통과(최초 확인/목록 6개, 프로필 6개, 수신·분석 상태 8개 추가).
Python 재생기/더미 작업자 9개 테스트 통과(명시 연결 전달·연결 변경 거부·잘못된 연결 ID 3개 추가).
H2/MockMvc 및 대체 Redis/FCM으로 검증하며 전체 Spring 컨텍스트도 H2로 로딩했다.
기존 목록의 정렬·빈 배열·404 및 기존 피드백·안내 조회 테스트도 함께 통과했다.
실제 외부 서비스 호출이나 운영 DB 스키마 적용은 수행하지 않았다.
