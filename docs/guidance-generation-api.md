# 확인된 상황과 아동 프로필을 사용하는 RAG 안내 생성

## 연결 범위

기존 SupportMethod(method, applicableSituation, expertRecommended), 아동 프로필, WHO ChromaDB와
BGE-M3/BGE Reranker를 재사용한다. 새 프로필 등록 모델로 교체하지 않는다.

```text
최초 확인 DISTRESS_CONFIRMED
→ 사건 전사/보호자 설명으로 상황 정리
→ 현재 상황 MATCHED 확인
→ POST /events/{eventId}/guidance
→ 현재 상황 판단 → 우선 대응을 구분할 단서가 부족하면 확인 질문 저장
→ BGE-M3 상위 20개 → 리랭커 상위 3개 → 필수 연결 근거 재귀 수집
→ 프로필·전문가 지침·확인된 상황·원문/불확실성을 함께 전달
→ 구조화된 후보 → 인용/출처 검증 → 별도 LLM 적용 조건·근거 검토
→ READY 또는 WITHHELD 저장
→ GET /events/{eventId}/guidance 또는 사건 상세에서 저장 결과 조회
```

상황 확인 API는 생성기를 자동 호출하지 않는다. 프론트가 현재 상황 확인 성공 후 아래 POST를 호출한다.
GET은 검색기·LLM을 호출하지 않으며 DB 결과만 조회한다. 실제 스트레스 감지는 아직 미구현이다.
후속 [환경음 분석 연결](environmental-audio-api.md)에서 YAMNet을 추가했다.

## API

`POST /events/{eventId}/guidance`, 본문 없음. 동기 처리 완료 시 201과 Location을 반환한다.
생성 자체와 READY 여부는 다르며, 보류 결과를 정상 저장해도 201이다.

```powershell
curl.exe -i --max-time 650 -X POST http://localhost:8080/events/10/guidance
curl.exe -s http://localhost:8080/events/10/guidance
curl.exe -s http://localhost:8080/events/10/guidance/generation
```

조건:

- 최초 확인 DISTRESS_CONFIRMED이며 최신 상황이 MATCHED이고 정보 부족이 아니어야 한다.
- 미확인·UNCERTAIN·FALSE_ALARM·상황 불일치·오래된 상황·종료 사건은 409다.
- 다른 AI 작업/안내 생성 진행 중이면 409이며 유료 호출을 반복하지 않는다.
- 같은 상황·프로필의 저장 결과가 있으면 기본 POST는 409다.
- 실패 후에는 POST를 다시 요청할 수 있다. 자동 재시도는 없다.
- 결과가 이미 있어도 명시적으로 다시 생성하려면 `POST .../guidance?regenerate=true`를 사용한다.
  이는 검색/LLM을 다시 호출하며 기존 결과를 이전 안내 스냅샷으로 보존한다.
- 프로필 또는 상황이 바뀌면 기본 POST로 새 결과를 생성할 수 있다.
- 사건이 없으면 404다. 인증·보호자 관계 검증은 여전히 미구현이다.

`GET .../guidance/generation`은 최신 생성 시도의 id/status/failureCode/createdAt/completedAt을 반환한다.
status는 PROCESSING/COMPLETED/FAILED다. 사건 또는 생성 이력이 없으면 404다.
기술적 실패(502/503/504)는 WITHHELD 또는 효과 UNKNOWN으로 바꾸지 않는다.
처리 실패 시 사건 상태는 생성 전 상태로 복구한다. 이전에 저장된 안내는 지우지 않는다.

## 응답

아래 값은 구조 설명용 예시이며 실제 WHO 근거나 검증된 대응이 아니다.

```json
{
  "eventId": 10,
  "status": "READY",
  "actionPlan": {
    "primaryInstruction": "정리 상자를 가리켜 다음에 할 일을 보여 주세요.",
    "actions": ["정리 상자를 가리켜 다음에 할 일을 보여 주세요.", "아이가 반응할 시간을 주세요."],
    "say": "이제 정리할까?",
    "possibleCause": null,
    "confirmationQuestion": null
  },
  "candidates": [
    {
      "id": 1,
      "title": "후보 제목",
      "description": "근거와 현재 상황에 맞춘 설명",
      "applicableWhen": "이 후보를 적용할 조건",
      "sources": [
        {
          "title": "WHO CST 자료 제목",
          "url": "https://example.org/who.pdf",
          "section": "PDF [12]",
          "sourceType": "WHO_CST",
          "referenceId": "WHO_EXAMPLE",
          "quote": "검색 문단 원문에서 발췌한 구절",
          "pdfPages": [12],
          "translationStatus": "translation_draft"
        },
        {
          "title": "보호자가 등록한 전문가 대응 지침 원문",
          "url": null,
          "section": "프로필의 applicableSituation",
          "sourceType": "EXPERT",
          "referenceId": "SUPPORT_0",
          "quote": "전문가 대응 지침 원문",
          "pdfPages": null,
          "translationStatus": null
        }
      ]
    }
  ],
  "withheldReason": null,
  "questions": [],
  "generatedAt": "2026-11-10T08:00:00Z"
}
```

SUPPORT_0은 생성 당시 supportMethods 목록의 인덱스 0이다. 영구적인 전문가 지침 ID/버전을 의미하지 않는다.
expertRecommended=true인 항목만 전문가 출처로 사용할 수 있다. 원문·적용 조건은 생성 시점 프로필 스냅샷에서 읽는다.
전문가 근거에는 URL이 없으므로 url은 null이다. WHO URL/페이지/제목은 Chroma 메타데이터에서 가져온다.
기존 title/url/section 필드는 유지한다. 과거 안내의 새 메타데이터 필드는 null일 수 있다.

```json
{
  "eventId": 10,
  "status": "WITHHELD",
  "actionPlan": {
    "primaryInstruction": "해당 전문가 지침은 어떤 상황에 적용하나요?",
    "actions": [],
    "say": null,
    "possibleCause": null,
    "confirmationQuestion": "해당 전문가 지침은 어떤 상황에 적용하나요?"
  },
  "candidates": [],
  "withheldReason": "지침 적용 조건이 불명확합니다.",
  "questions": ["해당 전문가 지침은 어떤 상황에 적용하나요?"],
  "generatedAt": "2026-11-10T08:00:00Z"
}
```

질문은 최대 3개인 저장 결과이며 채팅/질문 반복 기능은 아니다. 보호자는 기존 PATCH context로 보완하고 다시 확인할 수 있다.
적용 가능한 WHO 근거를 우선 사용한다. WHO가 적용되지 않으면 상황에 맞는 전문가 지침이나 확인된 아동 프로필을 사용한다.
상황 정보가 부족해 맞춤 안내를 만들 수 없으면 기본 대응을 반환한다. 인덱스 실행 오류와 키 누락은 기술적 실패로 처리한다.

## 검증과 한계

- 새 안내는 불편 요인을 줄이는 행동을 먼저 제시하고, 아동 프로필에 맞는 행동을 이어서 제시한다.
- READY에는 적용 조건과 인용 출처가 필요하다. 확인된 프로필을 적용한 출처 없는 안내는 `sources: []`로 반환한다.
- WHO 출처 ID가 검색 근거 목록에 포함되고 필수 연결 청크가 모두 존재해야 한다.
- 인용문은 원문 부분 문자열로 대조한다. 전문가 출처는 스냅샷에 있는 지침만 허용한다.
- 출처 URL·페이지는 LLM 출력 필드로 받지 않는다. 서버가 검색 메타데이터로 응답을 조립한다.
- 별도 LLM 검토로 근거 충실도·현재 상황 적용성·금지 대응/자극 충돌·전문가 지침 우선 반영을 확인한다.
  승인되지 않으면 후보를 숨기고 WITHHELD로 저장한다.
- 생성과 검토는 기존 공통 [Structured Outputs](https://developers.openai.com/api/docs/guides/structured-outputs?api-mode=responses) 호출을 재사용한다.
- 이 검토는 의미적 정확성이나 실제 효과의 보장이 아니다. 인용문 존재 검증과 내용 충실도는 다른 문제다.
- WHO 한국어는 전문가 검토 전 번역 초안이며 production_ready=false다. 이를 검토 완료 자료로 표시하지 않는다.
- YAMNet은 사건 원본에서 저장된 후보·구간·점수·실패/무음 상태를 전달한다. 과거 미분석 기록은 null이다.
  후보를 확정된 소리·스트레스 원인으로 표현하지 않는다.
- 생성 중 상황 변경은 409로 막고, 프로필 변경이 감지되면 결과를 현재 안내로 저장하지 않는다.
  저장 후 프로필/현재 상황이 바뀌면 안내 GET은 PENDING이 된다. 상세의 저장된 과거 안내는 이력이다.

## 저장과 DB

기존 ddl-auto=update 방식을 따른다. 실제 운영 MySQL에 스키마 변경을 실행하지는 않았다.

- guidance_generations: 요청별 프로필·지침·상황·STT 스냅샷(inputJson), 검색 순위/근거/AI 초안/검토/최종 결과(resultJson),
  이전 안내(previousGuidanceJson), 처리 상태·실패 코드·시각을 보존한다. 검증 실패로 거절한 AI 결과도 결과 파일을 받은 경우 남긴다.
- event_guidance: 현재 저장된 결과와 상황 버전·프로필 스냅샷·질문·요약·생성 시각.
- guidance_candidates: applicableWhen 추가.
- guidance_candidate_sources: sourceType/referenceId/quote/pdfPagesJson/translationStatus 추가, 전문가 출처용 url nullable.

전문가 지침 전체 등록/수정 이력 API는 이번에 추가하지 않았다. 당시 생성에 사용한 원문은 요청 스냅샷으로 보존한다.
프로세스 강제 종료 후 PROCESSING 작업의 자동 복구는 없다. 실제 유료 호출 여부 확인 없이 자동 재실행하지 않는다.

## 실행 설정

프로젝트 루트에서 실행한다. 기존 RAG 가상환경에 의존성이 설치돼 있다면 그대로 사용한다.

```powershell
$env:RAG_PYTHON = "$PWD\rag-service\.venv\Scripts\python.exe"
$env:OPENAI_GUIDANCE_MODEL = "gpt-4.1-mini"
$env:RAG_TIMEOUT_SECONDS = "600"
# OPENAI_API_KEY는 서버 프로세스 환경변수에 설정한다. 키를 코드/로그/요청 본문에 넣지 않는다.
```

필요하면 `& $env:RAG_PYTHON -m pip install -r rag-service/requirements.txt`로 설치한다.
OPENAI_AI_ENABLED=false는 기존 STT/LLM과 안내 생성을 함께 비활성화한다.
OPENAI_LLM_MODEL은 기존 상황/피드백 모델, OPENAI_GUIDANCE_MODEL은 별도 안내 모델이다.
WHO_CST_DB_PATH는 선택적인 Chroma 디렉터리 절대경로이며 기본은 rag-service/chroma_db다.
모델 파일은 기존 Hugging Face 캐시 또는 사전 다운로드가 필요하다. 매 요청 새 Python 프로세스에서 모델을 로드하므로 CPU 시연에서는 느릴 수 있다.
서버 프로세스 한도 기본 600초, 각 OpenAI 요청은 120초이며 생성+검토 최대 두 번이다. 프론트/프록시 제한도 맞춰야 한다.
app.rag.script는 다른 작업 디렉터리에서 실행할 경우 절대경로로 지정한다.

## 평가 구분

검색 평가: 기존 evaluate_search.py의 5개 질문을 공유 검색 경로로 실행하는 evaluate_retrieval.py를 추가했다.

```powershell
& $env:RAG_PYTHON rag-service/evaluate_retrieval.py --output rag-service/retrieval-new-result.json
```

이 스크립트는 LLM을 호출하지 않으며 기존 결과 파일을 덮어쓰지 않는다.
Chroma는 조회 시에도 내부 bookkeeping을 갱신할 수 있어, 평가에서는 인덱스 임시 복사본을 사용한다.
Hit@3/Recall@3, 검색 순위, 필수 연결 근거 ID와 시간을 기록한다. 정답 목록과 질문은 전문가 검증이 필요한 소규모 개발 평가다.

2026-11-10 실제 로컬 캐시 모델/Chroma로 공유 검색 경로를 실행한 결과:
Hit@3=4/5(0.8), 평균 Recall@3=0.8. communication_support 질문은 상위 3개 정답 근거가 없었다.
질문별 검색·리랭킹 시간은 약 20~35초(모델 초기 로드 시간 제외)였다.
원본 결과는 rag-service/evaluation_connected_retrieval.json에 보존한다.

생성 검증: Java 통합 테스트와 Python 테스트는 출처 위조/없는 인용/필수 근거 누락/검토 거절/보류/상태/저장을 검증한다.
실제 LLM의 근거 충실도 평가는 별도다. 다음 항목으로 성공·실패 사례를 사람이 검토해야 한다:

1. 후보의 모든 실행 지시가 인용 문단 또는 등록 지침에 뒷받침되는가?
2. 적용 조건이 맞고 적용 가능한 전문가 지침을 우선했는가?
3. avoidMethods·자극·전문가 지침과 충돌하지 않는가?
4. 불충분/충돌 사례에서 보류 또는 확인 질문을 반환하는가?
5. 순위/동시 발생을 확률·인과로 표현하거나 진단/치료 변경을 제안하지 않는가?

검색 적중률과 LLM 검토 승인율을 실제 안내 품질/효과 지표로 대체하지 않는다.

이번 검증: Java 전체 101개 통과, 마지막 동시 처리 차단 변경 후 안내 생성·STT 파이프라인 22개 추가 통과.
Python 안내 검증 10개와 기존 STT/상황/피드백 20개 통과. 실제 검색은 위 5개 사례로 별도 실행했다.
현재 실행 프로세스에는 OPENAI_API_KEY가 없어 실제 LLM 생성·검토 품질은 평가하지 않았다.
H2와 대체 AI 응답으로 저장/오류 경로를 검증했으며 운영 MySQL 스키마 변경은 실행하지 않았다.
## 응답 대기 시간 단축 설정

Spring과 동일한 서버에서 배포용 환경변수를 적용한 상태로 `RAG_PYTHON`의
인터프리터를 사용해 `rag-service/guidance_service.py --port 8100`을 별도 서비스로 실행한다.
`GET http://127.0.0.1:8100/health`가 200을 반환한 뒤 Spring 환경에
`RAG_WORKER_URL=http://127.0.0.1:8100`을 설정한다. WHO 인덱스를 교체하면
워커를 재시작한다. 검색 조건과 재순위화 배치 크기는 기본값에서 기존과 같다.

`INCIDENT_AUTOMATIC_SITUATION_ENABLED=true`는 녹음 분석이 끝나면 초안 생성을
시작한다. 이미 초안이 처리 중이거나 생성되었으면 기존 녹음 기반 요청이 해당
상태를 반환한다. `INCIDENT_ASYNC_HIGHLIGHT_ENABLED=true`는 초안을 먼저 저장하고,
추가 하이라이트 계산은 백그라운드에서 수행한다. 앱은 기존 사건 조회에서 갱신된
하이라이트를 받는다. 보호자 확인 이후에만 최종 대응 안내를 생성한다.
## 대응 후보 사용 결과 기록

앱은 대응을 써본 보호자의 평가를
`PUT /events/{eventId}/guidance/candidates/{candidateId}/rating`으로 보낸다.
`candidateId`는 안내 응답의 `candidates[].id`다. 요청 본문은
`{"outcome":"HELPED"}`이며 응답에는 `eventId`, `candidateId`, `outcome`,
`score`가 담긴다. `HELPED`는 1점, `DID_NOT_HELP`는 -1점이다.
같은 후보에 대한 반복 요청은 기존 평가를 수정한다.

다른 사건의 안내를 새로 생성할 때 같은 아동의 최근 평가를 최대 12개 조회한다.
과거에 도움이 됐던 대응을 현재 상황에서도 사용할 수 있다고 판단하면
해당 행동을 포함한 후보 한 개를 검토해 반환한다. 과거 평가는 WHO 원문
이나 전문가 지침에 대한 근거 검증을 대체하지 않는다.

서버에는 신규 `guidance_ratings` 테이블이 필요하다. 기존 후보를 재생성해도
평가 당시의 대응 설명과 적용 조건은 평가 테이블에 보존된다.
## 기본 대응

보호자가 스트레스 상황으로 확인했지만 맞춤 안내를 기다리는 경우, 또는 현재 적용할 수 있는 근거가 없어
맞춤 안내가 보류된 경우에는 `basicSupport`를 표시한다. `title`, `actions`, `confirmationQuestion`을
포함하는 기본 안내다. 관찰 근거만 있는 초안에 대한 생성 요청도 HTTP 200과 `PENDING` 상태로 이 항목을 받는다.
선호 활동에 연결된 영상이 있고 현재 상황에 사용해도 적절하다고 판단되면 해당 후보에
`videoLink: {"label":"유튜브 영상 열기","url":"https://www.youtube.com/watch?v=..."}`가 포함된다.
앱은 필드가 있을 때 탭으로 여는 버튼을 표시한다. 보호자 입력 URL은 필요하지 않다.
### 보호자용 실행 안내

새로 생성된 안내의 `actionPlan`을 사건 상세와 대응 조회에서 사용할 수 있습니다.

| 필드 | 표시 |
| --- | --- |
| `primaryInstruction` | 화면 상단에 크게 표시할 첫 행동 또는 먼저 답할 확인 질문 |
| `possibleCause` | 현재 관찰 근거가 있는 원인 추정. 없으면 null |
| `actions` | 우선순위 순으로 지금 할 행동 2~3개. 안내 보류 시 빈 배열 |
| `say` | 아동의 의사소통 수준에 맞춘 짧은 말 예시. 없으면 null |
| `confirmationQuestion` | 첫 행동을 고르려면 추가 확인이 필요한 경우의 질문. 없으면 null |

`primaryInstruction`을 제목 크기로 표시하고, 행동 안내가 있는 경우 `actions[1:]`을 다음 단계로 표시합니다. 그 아래에 필요에 따라 말 예시와 가능한 원인을 표시합니다. 추가 확인이 필요한 경우에는 상단에 질문을 표시합니다. `candidates`는 출처와 평가할 후보 ID를 제공하며, 예전에 저장한 응답에는 `actionPlan`이 없을 수 있습니다.

상황 판단은 근거 검색 전에 실행합니다. 판단에 필요한 단서가 부족하면 질문을 반환하고 검색과 행동 생성을 건너뜁니다. 아동 프로필의 행동 유형은 실행 방식을 조정할 때 사용합니다. 감각 회피의 API 값은 `SENSORY_AVOIDANCE`입니다.

원인이 추정이어도 관찰된 불편이나 요청에 맞는 짧고 되돌릴 수 있는 대응을 안내할 수 있습니다. WHO CST와 전문가 지침의 적용 조건을 검토하고, 적용 가능한 출처나 개인화 근거가 없어도 확인된 불편이나 요청에 직접 대응할 수 있으면 `sources: []`로 안내를 반환합니다. 이 경우 후보는 관찰 근거에 기반하며 WHO 또는 전문가 권고로 표시하지 않습니다.
