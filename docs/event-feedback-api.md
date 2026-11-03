# 실제 대응 및 이후 관찰 기록

`POST /events/{eventId}/feedback`

보호자의 발화를 STT로 전사한 뒤 AI가 실제 대응과 보고된 결과를 추출한다.
음성 전사 또는 텍스트 추출 → 결과 검증 → 피드백 이력 저장과 사건 상세 갱신 순서다.
이는 보호자 관찰 기록의 보조 추출이며 대응 효과를 객관적으로 검증하는 기능이 아니다.

## 입력

음성: multipart/form-data의 file 필드. 예:

```powershell
curl.exe -X POST http://localhost:8080/events/10/feedback -F "file=@feedback.wav"
```

0바이트 초과, 25,000,000바이트 미만의 wav/mp3/m4a/mp4/mpeg/mpga/webm 파일을 받는다.
파일은 서버가 정한 임시 경로로 저장하고 요청 처리 후 정리한다. 원본 음성 영구 보관은 포함하지 않는다.
피드백은 세션 녹음의 시간 구간 분석과 달라 clipStartOffsetMs를 받지 않는다.

이미 전사된 텍스트도 application/json으로 받는다:

```json
{"text": "조용한 방으로 옮겼더니 진정됐어요"}
```

text는 필수이며 공백만 있는 입력을 거부한다. 최대 길이는 5000자다.
추출 완료 뒤 저장하는 동기 API다. 백그라운드 작업 등록/폴링 방식은 구현하지 않았다.
외부 API 호출은 DB 트랜잭션 밖에서 수행하고, 최종 결과만 쓰기 트랜잭션으로 함께 저장한다.

## 성공 응답

201 Created, Location: /events/10/feedback

```json
{
  "feedbackId": 1,
  "eventId": 10,
  "inputType": "AUDIO",
  "transcript": "조용한 방으로 옮겼더니 진정됐어요",
  "actualResponse": "조용한 방으로 이동",
  "outcome": "EFFECTIVE",
  "responseEvidence": "조용한 방으로 옮겼더니",
  "outcomeEvidence": "진정됐어요",
  "createdAt": "2026-11-04T06:00:00Z"
}
```

이 예시는 추출 구조를 설명하며 실제 모델 실행 결과가 아니다.

- EFFECTIVE: 보호자가 대응 후 호전/진정을 명시적으로 보고함.
- INEFFECTIVE: 시도 후 변화나 효과가 없었다고 명시적으로 보고함.
- UNKNOWN: 잘 모르겠음, 불확실/모순된 결과 또는 효과 언급 없음.
- FALSE_ALARM: 보호자가 이전 감지가 잘못됐거나 당시 힘들었던 것이 아니었다고 명시적으로 확인함.

진정됐다는 표현을 오알림으로 해석하지 않는다. 단순히 대응을 했다는 사실만으로 효과를 추정하지 않는다.
실제로 한 대응이 발화에 없으면 actualResponse=null이며 권장 방법/계획을 실제 대응으로 만들지 않는다.
UNKNOWN은 아직 피드백이 없는 null과 구분한다. 확정된 분류 및 대응에는 원문 인용 근거가 필요하다.
스키마와 원문 인용 검증은 의미 분류의 정확성을 보장하지 않는다. 실제 모델 품질 평가는 별도다.

매 POST는 새 관찰 이력을 추가한다. 사건 행 잠금으로 이력 저장과 최신 actualResponse/outcome 갱신을 직렬화한다.
최신은 저장 완료 순서 기준이며 관찰 실제 시각이나 요청 시작 순서가 아니다.
새 발화에 실제 대응이 없으면 최신 사건 actualResponse도 null로 갱신하고 이전 대응은 이력에 보존한다.
피드백이 있다는 이유로 사건을 CLOSED로 만들지 않으며 summary/guardianContext/status는 유지한다.

`GET /events/{eventId}/feedback`는 최신 저장 피드백을 반환한다.
`GET /events/{eventId}`의 actualResponse/outcome에도 최신 값이 반영된다.
전체 이력 조회, 보호자 확인·수정 API, 멱등성 처리는 이번 범위에 포함하지 않는다.
재요청은 새 이력과 추가 AI 비용을 발생시킬 수 있다. 자동 재시도는 비활성화했다.

## 오류 및 인증

- 400: 텍스트 누락/공백/길이 초과, file 누락/빈 파일.
- 404: 사건 없음 또는 최신 조회 시 피드백 없음. 없는 사건은 AI 호출 전에 거부한다.
- 413: 파일 크기 초과. 415: 지원하지 않는 파일 확장자.
- 422: 음성에서 발화를 확인하지 못했거나 전사문이 길이 한도를 초과함.
- 502: STT/추출 실패, 거부/미완료, 형식·원문 인용 검증 실패. UNKNOWN으로 대체 저장하지 않는다.
- 503: 비활성화, API 키/실행 환경 미설정 또는 처리 중단.
- 504: 전체 처리 제한시간 초과.

실패 시 새 피드백과 사건 갱신을 저장하지 않는다. 재시도 전 유료 요청의 처리 여부를 확인해야 한다.
인증/보호자-아동 관계가 없으므로 기록·조회 권한 검증은 미구현이다.
도입 시 FeedbackStore.checkEvent에서 외부 처리 전에 호출자 권한을 검증하고 저장 시 재확인해야 한다.
다른 보호자 접근 거부 테스트는 현재 구성할 수 없다.

## 실행 및 스키마

- FEEDBACK_ENABLED=true: 유료 API 처리 활성화. 기본 false(503)다.
- FEEDBACK_PYTHON: 기본 python. 이 프로젝트의 stt/.venv/Scripts/python.exe 절대경로를 지정할 수 있다.
- FEEDBACK_SCRIPT: 기본 stt/feedback.py. 프로젝트 루트가 아닌 위치에서 실행하면 절대경로로 지정한다.
- FEEDBACK_MODEL: 기본 gpt-4.1-mini. 계정에서 사용 가능한 Structured Outputs 지원 모델로 설정한다.
- OPENAI_API_KEY: Spring 프로세스 환경변수로 주입하며 Python이 상속한다. 키를 로그나 파일에 쓰지 않는다.
- app.feedback.timeout-seconds: 기본 270초. 음성은 STT와 추출이 각 최대 120초로 요청될 수 있다.
  호출 클라이언트와 프록시의 응답 대기시간도 맞춰야 한다.

Python 환경에 `python -m pip install -r stt/requirements.txt`가 필요하다.
whisper-1/한국어로 전사하고 Responses API의 JSON Schema Structured Outputs로 추출한다.
참고: [공식 Structured Outputs 문서](https://developers.openai.com/api/docs/guides/structured-outputs),
[모델 문서](https://developers.openai.com/api/docs/models/gpt-4.1-mini).

기존 ddl-auto=update 방식으로 event_feedback 테이블(event_id FK/인덱스, 원문, 입력 종류,
추출 대응·결과·인용 근거, 모델명, 기록 시각)을 추가한다. 결과 enum은 문자열로 저장한다.
observation_events의 outcome에도 UNKNOWN이 추가된다. 실제 MySQL의 기존 enum 컬럼 갱신은 배포 전 확인해야 한다.
실제 MySQL 스키마 변경은 테스트에서 실행하지 않는다.

## 검증 범위

H2/MockMvc로 텍스트·음성 저장, 네 분류, 효과 언급 없는 UNKNOWN,
원문 보존, 이력/최신 조회, 사건 상태 보존, 다른 사건 제외, 입력 오류 및 실패 시 미저장을 검증한다.
음성 처리 중 DB 트랜잭션이 없고 임시 파일이 정리되는지도 확인한다.
Python/Java 프로세스 경계 테스트에서는 API와 프로세스를 대체한다.
실제 음성 전사와 LLM의 의미 분류 정확도는 검증하지 않으며 실제 유료 API는 호출하지 않는다.

실행 결과: Java 전체 48개(피드백 API 8개, 프로세스 경계 6개 포함), Python 15개 테스트 통과.
전체 애플리케이션 컨텍스트 테스트는 H2와 FEEDBACK_ENABLED=false로 실행했다.
