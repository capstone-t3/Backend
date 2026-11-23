# 생체신호 감지 AI 팀원 연동 안내

## 현재 서버와 연결 경계

- 백엔드: Java 17 / Spring Boot 4.1.1, Spring MVC REST API, JSON, Spring Data JPA.
- 저장소: MySQL. 생체신호 대기열: Redis Streams, 키 sensor:stream.
- 백엔드 개발 기본 포트: 8080. 실제 접속 주소·포트는 실행 환경에서 별도 공유한다.
- 기존 STT·상황 LLM·WHO 검색 Python은 Spring이 프로세스로 실행하는 구성이다.
- 추가된 ai_service는 FastAPI/uvicorn이며 기본 8000 포트의 별도 감지 서버다.
  Spring 백엔드와 감지 AI 서버, 두 애플리케이션 서버를 연결한다.
  상태 저장 때문에 AI는 worker 1개, scikit-learn==1.9.1을 유지한다.

현재 구현:
워치/재생기 → Spring 센서 API → Redis Streams.
감지 결과 → Spring 사건 생성 API → 스마트폰 시연 앱 → 워치 CAPTURE.

`replay/model_worker.py`가 Redis 배치를 60초 윈도우로 모아 특징을 계산하고,
최종 감지 모델의 결과를 사건 API에 전달한다. 녹음 업로드 이후 기존 YAMNet·STT 경로로 이어진다.
실행 방법과 특징 추출 가정은 [AI 서비스 연결 문서](ai-service-connection.md)를 따른다.

## 1. Spring이 받는 생체신호

POST {BACKEND_URL}/api/v1/sensor-batches
Content-Type: application/json

완전한 1초 분량의 예시는 [sensor-batch.example.json](sensor-batch.example.json).
파일의 세션 식별자·DB ID·시각은 설명용 값이며 실제 시험에서는 발급된 값으로 교체한다.
이 예시는 HTTP를 호출하거나 DB 세션을 생성하지 않는다.

| 필드 | 의미 |
|---|---|
| subjectId | WESAD 피험자 ID. S2 등이며 앱의 아동 ID가 아니다 |
| sessionId | 재생 실행의 고유 문자열 ID. 워치는 watch-wesad-UUID 사용 |
| observationSessionId | 서버가 발급한 실제 DB 관찰 세션 ID. 자동 사건 연결에는 필요 |
| sequence | 해당 재생 실행에서 0,1,2… |
| startOffsetMs | 현재 워치 전송에서는 관찰 세션 기준 신호 구간 시작 위치 |
| durationMs | 기존 재생기·워치 구현은 1000ms |
| sentAt | 실제 전송 시각의 ISO 8601 UTC. 신호 발생 구간 시각과 구분 |
| bvp | 1초당 원시값 64개(64Hz) |
| acc | 1초당 {x,y,z} 32개(32Hz) |
| eda | 1초당 원시값 4개(4Hz) |

위 샘플 수는 현재 송신기 계약이다. 서버 DTO 자체는 배열 개수와 durationMs의 비율까지 검증하지 않으므로,
AI 어댑터도 수량·유한 값·순서·간격을 검증해야 한다.
원본 WESAD 중간 구간의 sourceStartOffsetMs는 관찰 세션 시각에 더하지 않는다.
워치의 시작 오프셋이 2500ms라면 첫 배치는 2500,3500,4500…이며 sequence는 0부터다.
배치 길이·샘플링 주기를 변경하려면 서버/어댑터와 먼저 합의한다.

정상 응답은 HTTP 202:

```json
{"status":"QUEUED","sessionId":"watch-wesad-example","sequence":0,"streamId":"redis-message-id"}
```

이는 분석 결과가 아니라 큐 접수 결과다. 감지 결과는 비동기로 별도 전달한다.

## 2. AI 서버 입력은 별도 합의

Spring의 1초 센서 요청이 팀원 AI의 윈도우 요청 형식과 자동으로 같아지는 것은 아니다.
팀원이 사용한 S2 JSON 샘플과 실제 요청·응답 예시를 받아 다음을 맞춘다.

- AI 주소·포트·프레임워크, 추론 API 경로·HTTP 메서드.
- 윈도우 길이, 이동 간격(스트라이드), 최소 확보 길이.
- BVP/ACC/EDA 사용 여부와 샘플링 주기, ACC 축 순서, 신호 단위, 정규화·필터 위치.
- 원시 시계열인지 특징 벡터인지, [시간,채널] 배열인지 필드별 배열인지.
- 누락·중복·지연·순서 역전 시 윈도우 초기화/제외 정책.
- 아동별 기준선·상태가 필요하면 observationSessionId로 DB 아동 ID를 조회해 별도 전달하는 방식.
  subjectId=S2를 임의로 childId로 바꾸지 않는다.
- 응답의 상태 종류, 모델 버전, 검출 시점과 윈도우 끝의 차이, 결과 ID와 재시도 정책.

윈도우 길이를 기존 dummy_worker.py의 10초로 강제하지 않는다. 실제 모델의 학습·추론 조건을 따른다.

## 3. 스트레스 의심 변화 결과 반환

POST {BACKEND_URL}/api/v1/stress-detections
Content-Type: application/json

요청 예시는 [stress-detection.example.json](stress-detection.example.json).

필수 필드: resultId, observationSessionId, sensorSessionId, subjectId, detectedOffsetMs, origin, modelName.
sensorSessionId는 센서 요청의 sessionId다. origin=MODEL은 실제 분석 결과, SIMULATION은 명시적 시연 결과다.
SIMULATION은 기본 비활성화이며 DETECTION_SIMULATION_ENABLED=true일 때만 신규 등록한다.
resultId는 동일 결과 재전송 시 유지한다. 다른 결과에 같은 ID를 재사용하지 않는다.

detectedOffsetMs는 관찰 세션 기준 감지 위치다. 변화 감지 시점인지 윈도우 끝인지 모델 담당자와 합의해야 한다.
서버는 DB session.startedAt + detectedOffsetMs로 사건 감지 UTC를 계산하고,
같은 세션·스트림·subject와 해당 시각의 센서 수신 기록이 있는지 확인한다.
연결되지 않은 스트림이나 과거 수신 기록의 구간을 추정하지 않는다.

이 API는 ‘정상/주의/회복 등 모든 상태’ 저장 API가 아니다. 스트레스 의심 변화로 사건을 만들 결과만 보고한다.
일반적인 아동별 상태 조회·저장이 필요하면 별도 응답 계약과 API를 설계해야 한다.
기존 POST /api/v1/analysis-results는 DUMMY_TEST/isDummy=true 연결 시험용이므로 실제 감지 결과를 보내지 않는다.

성공하면 202와 eventId/requestId/detectedAt/captureStatus를 반환한다.
사건 생성 후 보호자 최초 확인 없이 녹음 분석·안내를 자동 확정하지 않는다.
현재 프로젝트의 분석기 인증·보호자 권한 관계는 미구현이다. 실제 배포 전에 제출자 인증을 연결해야 한다.

## 팀원에게 요청할 자료

1. S2로 시험한 실제 입력 JSON 한 개와 응답 JSON 한 개.
2. AI 서버 실행 방법·프레임워크·추론 URL.
3. 윈도우 길이·스트라이드·전처리 및 사용 신호.
4. 어떤 상태/시점에 사건을 만들어야 하는지.

그 자료를 기준으로 현재 특징 추출과 학습 전처리의 일치 여부를 확인한다.
팀원의 실제 서버 주소나 인증값은 이 문서에 임의로 기입하지 않는다.
