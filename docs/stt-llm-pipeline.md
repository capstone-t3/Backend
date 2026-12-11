# STT·LLM 연결과 현재 서비스 흐름

## 기존 코드 점검 및 구현 범위

| 단계 | 변경 전 | 이번 연결 후 |
|---|---|---|
| 아동 프로필 | age/불편 신호 포함 등록·수정·조회 | 유지 |
| 관찰 세션/재생기 | 세션 생성, 명시적 observationSessionId 연결, 수신 기록·더미 결과 분리 | 유지. 세션 시작으로 마이크를 시작하지 않음 |
| 스트레스 의심 사건 | 수동 사건 등록 API, 분석 콜백은 DUMMY_TEST 전용 | 실제 스트레스 모델의 자동 사건 생성은 미구현. 더미로 실제 사건을 만들지 않음 |
| 사건 녹음 | 기존 whisper-1 CLI만 있고 서버 업로드 연결 없음 | 업로드·파일 저장·전사·세션 기준 시간·상황 추정·상세 조회 연결 |
| 보호자 설명 | 텍스트 저장만 가능 | 음성/텍스트 저장과 공통 STT·LLM 재분석, 원문 및 이전 추정 보존 |
| 상황 일치 확인 | 최초 스트레스 확인만 존재 | 별도의 상황 버전 일치 확인 API 추가 |
| RAG·대응 생성 | 안내·후보·출처 모델과 저장 결과 조회만 존재 | 후속 [RAG 안내 생성 API](guidance-generation-api.md)에서 프로필·기존 지침·WHO 검색·구조화 생성·검증·저장을 연결 |
| 대응 후 피드백 | 별도 STT·LLM 코드, 여러 이력 허용 | 공통 구성 요소 재사용. 사건당 한 건, 중복은 AI 호출 전 409 |

## 공통 STT·LLM 구성

- Java PythonAiRunner → stt/pipeline.py: bounded subprocess, 입력/출력 임시 JSON, 단계별 HTTP 오류 매핑.
- stt/ai_common.py: 공통 whisper 호출과 Responses API JSON Schema Structured Outputs.
- 사건 전사는 기존 transcribe_clip 함수를 재사용한다. 내부 whisper-1 구현은 보조 녹음에도 공유한다.
- 상황 추정은 stt/situation.py, 피드백 추출은 stt/feedback.py의 다른 스키마·지시문을 사용한다.
- 음성을 직접 LLM에 보내지 않는다. STT 텍스트로 상황/피드백을 해석한다.
- 외부 요청은 자동 재시도 없이 각 120초 한도이며 Java 단계별 프로세스 한도는 기본 150초다.
- 외부 처리 중 DB 트랜잭션을 유지하지 않는다. 입력 예약, STT 결과 저장, LLM 결과 저장을 분리한다.
- 한 사건의 처리 작업은 행 잠금으로 예약한다. 진행 중인 작업이 있으면 추가 요청은 409다.

## 사건 녹음 → 상황 추정

기기 연속 녹음과 최근 5분 버퍼의 연결 정책은 [녹음 버퍼 정책](recording-buffer-policy.md)에 정리했다.
기기 녹음은 후속 [Wear OS 프로젝트](../wear-recorder/README.md)에 구현했으며 실기기 검증은 남아 있다.
워치용 POST .../audio/recordings는 확인 전 보관하고 확인 후 워커가 분석한다.
기존 POST .../audio의 확인 후 즉시 분석 계약은 호환을 위해 유지한다.

후속 [YAMNet 환경음 분석](environmental-audio-api.md)을 연결했다. 같은 원본의 환경음 분석 결과를 먼저 저장하고
기존 STT·상황 분석을 수행한다. 환경음 실패는 별도로 기록하며 STT를 중단하지 않는다.

`POST /events/{eventId}/audio`, multipart/form-data:

```powershell
curl.exe -X POST http://localhost:8080/events/10/audio -F "file=@incident.wav" -F "clipStartOffsetMs=30000"
```

file과 0 이상의 clipStartOffsetMs가 필수다. 녹음 시작이 DB 관찰 세션 시작 후 몇 ms인지 호출자가 전달한다.
이 값은 감지 시각과 다를 수 있다. 실제 녹음·버퍼·기기 시간 동기화는 프론트/워치 책임이며 세션 생성으로 자동 녹음을 가정하지 않는다.
지원 파일/크기 정책은 기존 음성 파일 검증(25,000,000바이트 미만)을 공유한다.
원본은 웹 정적 경로 밖 UUID 파일명으로 보존하고, 외부에 서버 경로를 반환하지 않는다.

동기 처리 완료 시 201 및 Location: /events/{eventId}, 사건 상세 DTO를 반환한다.
요청 시간이 STT+LLM 합산으로 길어질 수 있어 프론트/프록시 시간 제한을 맞춰야 한다.
백그라운드 스케줄러나 자동 재시도는 이번 구현에 포함하지 않았다.

GET /events/{eventId}/audio 및 GET /events/{eventId}의 incidentAudio에서 결과/실패를 조회한다.
transcription은 원본 STT 구조를 유지한다. 예시:

```json
{
  "sessionId":"2",
  "timebase":"SESSION_RELATIVE",
  "clipStartOffsetMs":30000,
  "clipEndOffsetMs":33000,
  "text":"더 할래",
  "status":"TRANSCRIBED",
  "segments":[{"startOffsetMs":30500,"endOffsetMs":32500,"text":"더 할래","speaker":"UNKNOWN"}],
  "model":"whisper-1"
}
```

상황 결과 예시(실제 모델 실행 결과가 아닌 구조 설명):

```json
{
  "title":"놀이 중 이어진 발화 상황",
  "detail":"누군가 더 하고 싶다는 말을 했습니다. 누구의 발화인지와 행동 원인은 확인할 수 없습니다.",
  "evidence":[{"source":"INCIDENT_TRANSCRIPT","quote":"더 할래"}],
  "insufficientInformation":true,
  "insufficiencyReason":"전후 상황과 화자에 대한 정보가 부족합니다.",
  "model":"gpt-5.6-luna"
}
```

제목/상세/근거 발화·환경음 후보/정보 부족 여부만 구조화한다. 대응 후보, 진단, 원인/감정/화자 역할을 근거 없이 확정하도록 요구하지 않는다.
인용 구절은 해당 원문과 대조해 검증하며, 정보가 충분하다고 반환하려면 근거가 있어야 한다.
스키마·인용 검증은 의미 정확도나 STT의 사실성을 보장하지 않으므로 실제 평가가 별도로 필요하다.
정상 전사이지만 발화가 없으면 정보 부족 상황을 반환할 수 있다. API 장애/거부는 정보 부족으로 바꾸지 않는다.
이 단계에서는 안내 후보를 생성하지 않는다.

동일 사건 녹음 재업로드는 409다. 실패한 처리의 명시적 재시도는 POST /events/{eventId}/audio/retry다.
LLM만 실패하고 전사가 저장돼 있으면 STT를 다시 호출하지 않는다. 실패 이력도 남긴다.
전사 자체가 실패했다면 보존한 파일로 STT부터 다시 처리한다. 성공한 결과에는 재시도를 허용하지 않는다.

## 보호자 상황 일치 확인과 보완

기존 최초 확인 POST /events/{eventId}/confirmation은 그대로다.
DISTRESS_CONFIRMED/FALSE_ALARM/UNCERTAIN은 스트레스 의심 변화에 대한 최초 보호자 관찰이며 추정 상황의 일치와 다르다.
최신 [최초 확인 정책](initial-confirmation-policy.md)에 따라 DISTRESS_CONFIRMED일 때만 상황 분석을 진행한다.

새 상황 확인 API: `POST /events/{eventId}/context/confirmation`

```json
{"situationId":123,"matches":true}
```

현재 버전의 상황만 확인할 수 있다. 맞으면 MATCHED와 확인 시각을 저장하고 사건 상태를 CONTEXT_CONFIRMED로 바꾼다.
틀리면 matches=false로 NOT_MATCHED를 기록하고 설명 입력으로 이동한다.
이 요청은 LLM이나 안내 생성기를 호출하지 않는다. 정보 부족 결과는 먼저 보완해야 한다(409).
오래된 상황 ID로 확인하면 409다. 최초 스트레스 확인은 상황 MATCHED를 대신하지 않는다.

기존 텍스트 보완 계약은 유지한다:

```http
PATCH /events/10/context
Content-Type: application/json

{"guardianContext":"장난감이 고장나서 더 놀 수 없었던 상황이에요."}
```

같은 PATCH에 multipart/form-data의 file을 보내면 보호자의 추가 설명을 STT로 전사한다.
이는 사건 녹음과 구분하는 GUARDIAN_AUDIO 입력이며 타임스탬프는 RECORDING_RELATIVE, 0부터 시작한다.
보호자 설명은 최신 원문을 우선 반영해 사건 전사와 함께 재정리하며, 이후 상황 일치 확인은 다시 필요하다.
과거 녹음/추정 결과/확인 값은 이전 레코드에 보존한다. 반복 질문을 생성하는 채팅은 구현하지 않는다.
텍스트는 최대 5000자이며 공백 입력을 거부한다. 음성 설명에서 유효한 발화를 찾지 못하면 422다.

## 저장·실패·조회

event_ai_records는 입력 종류(INCIDENT_AUDIO/GUARDIAN_TEXT/GUARDIAN_AUDIO/FEEDBACK_TEXT/FEEDBACK_AUDIO),
원문, STT JSON, AI 결과 JSON, 단계, PROCESSING/COMPLETED/FAILED, 오류 코드 및 시각을 구분해 저장한다.
LLM 실패 후에도 앞서 커밋한 전사문과 타임스탬프는 남는다. 원문 인용 검증 실패도 FAILED다.
503은 키/실행 환경/비활성화, 502는 STT·LLM 호출/형식 실패, 504는 프로세스 시간 초과다.
feedback의 UNKNOWN은 정상적으로 추출한 판단 불가 결과이며 처리 실패와 별개다.

상세 응답에는 기존 필드에 incidentAudio, situation, aiProcessing, guidance를 추가했다.
- situation.title/detail/aiResult: 최신 성공한 구조화 결과, 근거 및 정보 부족 여부.
- situation.sourceText/transcript/transcription/inputKind: 보호자 입력의 출처와 원문. 사건 전사와 구분한다.
- situation.confirmation/confirmedAt/current: 해당 버전의 보호자 일치 확인과 현재 버전 여부.
- aiProcessing: 최신 시도의 단계/상태/실패 사유. 실패했으면 이전 성공 결과가 상황에 남아 있어도 current=false일 수 있다.
- guidance: 당시 저장한 대응 후보/출처 스냅샷. 상세 조회 때 재생성하지 않는다.

목록 summary는 성공한 최신 상황의 짧은 제목이다. 상세 요약은 situation.detail에서 조회한다.
새 상황 처리가 시작되면 이전 요약을 현재 요약으로 표시하지 않도록 summary를 비운다.
이전 추정 자체는 원문·결과 레코드에 남는다. GET은 STT/LLM을 호출하거나 결과를 새로 저장하지 않는다.
현재 상황이 미확인/수정 중이면 GET /events/{eventId}/guidance는 PENDING이다.
상황 확인만으로 READY 안내를 만들지 않는다. 후속 POST /events/{eventId}/guidance가 검색·검증·생성·저장을 수행한다.

프로세스가 강제 종료돼 PROCESSING 예약만 남은 작업의 자동 복구는 미구현이다.
실제 유료 호출 완료 여부를 확인하지 않고 자동 재실행하지 않는다. DB와 원본 파일을 함께 보존해야 한다.

## 피드백

POST /events/{eventId}/feedback의 음성/텍스트 입력과 자동 저장 기획을 유지한다.
음성은 동일한 공통 whisper 구성으로 전사하고, 별도의 피드백 스키마로 실제 대응·보고된 효과를 추출한다.
원문 전사 JSON은 FEEDBACK_AUDIO 처리 기록에 보존한다. 보호자 확인을 추가로 요구하지 않는다.
EFFECTIVE/INEFFECTIVE/UNKNOWN/FALSE_ALARM은 보호자가 보고한 결과이며 독자적인 효과 판정이 아니다.
사건당 한 건만 허용하고 중복 POST는 외부 호출 전에 409다. DB event_id unique 제약도 추가했다.
피드백만으로 사건을 CLOSED로 바꾸지 않는다. 실패한 시도는 피드백으로 저장하지 않아 이후 정상 재요청이 가능하다.

과거 버전에서 이미 한 사건에 여러 피드백이 있다면 운영 DB 변경 전 정리가 필요하다.
이번 코드가 기존 피드백을 임의 삭제하지 않는다. 실제 MySQL 마이그레이션은 실행하지 않았다.

## 설정과 모델 점검

- OPENAI_API_KEY: 서버 프로세스 환경변수. Python SDK가 상속해 읽는다. 저장소/로그에 기록하지 않는다.
- OPENAI_LLM_MODEL: 기본 gpt-5.6-luna. 상황·피드백에 같은 설정을 사용한다.
- OPENAI_PYTHON: 기본 python. 이 PC에서는 stt/.venv/Scripts/python.exe 절대경로를 지정할 수 있다.
- OPENAI_AI_ENABLED=false로 외부 처리를 명시적으로 중지할 수 있다. 기본은 true이며 명시적인 업로드/보완/피드백 요청에서만 호출한다.
- AUDIO_STORAGE_DIRECTORY: 기본 ./data/event-audio, Git 제외.
- app.ai.script: 기본 stt/pipeline.py. 다른 실행 디렉터리에서는 절대경로로 설정한다.

Python 환경에 stt/requirements.txt를 설치하고 서버를 해당 환경변수로 재시작해야 한다.
기존 FEEDBACK_PYTHON은 Python 경로의 하위 호환 값이다. FEEDBACK_MODEL 대신 OPENAI_LLM_MODEL을 사용한다.

공식 문서에서 [gpt-5.6-luna](https://developers.openai.com/api/docs/models/gpt-5.6-luna)의 Responses/Structured Outputs 지원을 확인했다.
STT는 whisper-1을 유지한다. [Structured Outputs](https://developers.openai.com/api/docs/guides/structured-outputs) 형식을 사용한다.
상황/피드백 단계는 RAG를 호출하지 않으며, 대응 생성 단계의 검색 연결은 별도 안내 생성 API에서 수행한다.

계정 모델 조회 명령:

```powershell
& ./stt/.venv/Scripts/python.exe stt/check_models.py
```

이는 모델 메타데이터 조회이며 완료 요청을 보내지 않는다. VISIBLE은 메타데이터 접근을 의미하며 과금/추론 쿼터까지 보장하지 않는다.
이번 실행 환경은 Process/User/Machine OPENAI_API_KEY가 모두 없어 NOT_CONFIGURED였다.
따라서 계정 접근·실제 STT/LLM 호출·음성 정확도는 검증하지 못했다. 키 값은 출력하지 않았다.

JPA ddl-auto=update로 event_ai_records, 사건의 현재/원본/최신 처리 참조와 상황 버전 컬럼,
CONTEXT_CONFIRMED enum 값을 반영한다. 기존 데이터의 추가 참조는 null로 호환한다.
인증·보호자 권한 검증은 미구현이며 파일·외부 처리 시작 전에 연결해야 한다.

## 검증 결과

Java 전체 88개 테스트와 Python 20개 테스트를 통과했다.
최종 설정/장문 전사 컬럼 변경 후 Spring 컨텍스트와 핵심 파이프라인 16개를 추가 재검증했다.
H2/MockMvc와 대체 OpenAI 응답/프로세스로 단계별 저장, 시간축, 인용 검증,
보호자 보완·구버전 확인 거부, 실패 후 전사 보존·재시도, 피드백 단일 저장 및 조회 무생성을 검증했다.
실제 유료 API, 계정 모델 접근, 음성 품질, 실제 Redis/MySQL/워치 연결은 검증하지 않았다.
