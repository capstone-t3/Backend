# YAMNet 환경음 분석과 사건 연결

## 단독 분석을 먼저 확인

YAMNet 전용 Python 환경을 구성했다. 기존 stt/.venv와 rag-service/.venv는 변경하지 않는다.
Python 3.12 기준 의존성을 audio-analysis/requirements.txt에 고정했다.

```powershell
cd C:\Users\stell\capstone
& .\stt\.venv\Scripts\python.exe -m venv audio-analysis/.venv
& .\audio-analysis\.venv\Scripts\python.exe -m pip install -r audio-analysis/requirements.txt
New-Item -ItemType Directory -Force audio-analysis/outputs | Out-Null
& .\audio-analysis\.venv\Scripts\python.exe audio-analysis/yamnet_analysis.py `
  --audio "C:\recordings\incident.webm" --session-id 2 --clip-start-offset-ms 30000 `
  --output audio-analysis/outputs/my-result.json
```

출력 파일은 기존 파일을 덮어쓰지 않는다. 환경음 모델은 로컬에서 실행하며 OpenAI 키가 필요하지 않다.
최초 실행은 공식 모델을 내려받으므로 네트워크가 필요하고 오래 걸릴 수 있다.
기본 캐시는 audio-analysis/.cache/hub이며 Git에서 제외한다. TFHUB_CACHE_DIR 또는 YAMNET_MODEL_HANDLE(로컬 SavedModel 경로 가능)로 변경할 수 있다.

[공식 YAMNet 튜토리얼](https://www.tensorflow.org/hub/tutorials/yamnet)의 공개 speech_whistling2.wav로
실제 모델을 실행했다. 소리 후보·구간 12개를 반환했고 Speech, Whistling 외에 Animal/Bird 등의 후보도 있었다.
이는 후보 출력 확인이며, 모든 소리가 실제 존재했다는 뜻이나 정확도 검증 결과가 아니다.
생성한 3초 무음은 SILENCE, 깨진 파일은 DECODE_FAILED로 구분했고 44.1kHz 스테레오→16kHz 모노 변환도 확인했다.
실행 결과 원본은 로컬 audio-analysis/outputs/standalone-smoke.json에 있다.
같은 공개 샘플을 WebM/MP3/M4A로 변환해 실제 모델을 재실행했고 세 형식 모두 ANALYZED를 반환했다.
결과는 audio-analysis/outputs/standalone-smoke-formats.json에 보존한다.
실제 검증을 다시 실행하는 smoke_test.py는 --audio와 새로운 --output 경로를 받는다.

## 기존 API에 연결

워치의 확인 전 전송은 [보관 전용 API](recording-buffer-policy.md)를 사용한다.
이 경로에서는 파일을 보관한 뒤 DISTRESS_CONFIRMED일 때만 워커가 아래 분석 흐름을 실행한다.

기존 `POST /events/{eventId}/audio`의 file/clipStartOffsetMs 계약을 유지한다.

```text
최초 확인 DISTRESS_CONFIRMED
→ 사건 원본 파일 저장
→ 같은 파일로 YAMNet 환경음 분석·결과 커밋
→ 같은 파일로 whisper-1 전사·결과 커밋
→ STT + 환경음 후보/불확실성 + 보호자 설명으로 상황 초안
→ 보호자 상황 확인
```

원본 파일의 SHA-256과 세션 시간축을 검증한다. STT용·YAMNet용 다른 녹음을 별도로 업로드하지 않는다.
YAMNet용 16kHz 모노 PCM 변환은 원본에서 분석용으로만 수행한다. 원본 파일을 덮어쓰지 않는다.
지원 확장자는 기존 wav/mp3/m4a/mp4/mpeg/mpga/webm이며, 파일은 25MB 미만이다.
디코딩은 번들 FFmpeg로 하며 포맷·로컬 프로토콜을 제한한다. 환경음 최대 길이는 기본 600초다.
길이 한도를 넘으면 조용히 잘라 성공으로 처리하지 않고 실패로 기록한다. 기존 STT는 계속 수행한다.

최초 정책은 유지한다. 미확인·FALSE_ALARM·UNCERTAIN은 업로드/분석 재시도 전에 409이며 모델을 실행하지 않는다.
환경음 실패는 최초 확인 결과·피드백 outcome을 바꾸지 않는다. 발화의 화자는 계속 UNKNOWN이다.
환경음 className에 연령/역할 관련 단어가 있어도 아이/부모/그 외 화자를 확정하는 근거로 사용하지 않는다.

## 저장 결과 조회

`GET /events/{eventId}/audio/environment`는 저장된 환경음 JSON만 반환한다.
환경음 기록 또는 사건이 없으면 404다. GET은 분석/LLM을 실행하지 않는다.
`GET /events/{eventId}`와 기존 음성 GET에도 incidentAudio.environmentalAudio가 추가된다.
처리 중에는 aiProcessing.status=PROCESSING과 stage=ENVIRONMENT를 확인할 수 있다.
이후 stage는 기존 STT/SITUATION으로 진행한다. environmentalAudio=null은 아직 분석 결과가 없다는 뜻이며 무음이 아니다.

성공 응답 예시(구조 설명용 값):

```json
{
  "model": "yamnet/1",
  "status": "ANALYZED",
  "failureCode": null,
  "inputSha256": "원본 파일 SHA-256 64자리",
  "timebase": "SESSION_RELATIVE",
  "sessionId": "2",
  "clipStartOffsetMs": 30000,
  "clipEndOffsetMs": 34920,
  "sampleRateHz": 16000,
  "windowMs": 960,
  "hopMs": 480,
  "scoreMeaning": "MODEL_ACTIVATION_NOT_PROBABILITY",
  "scoreAggregation": "MAX_OVER_INCLUDED_FRAMES",
  "candidateThreshold": 0.2,
  "topKPerFrame": 3,
  "maxCandidates": 100,
  "silenceThresholdDbfs": -60.0,
  "rmsDbfs": -20.0,
  "modelExecuted": true,
  "candidates": [
    {"classIndex": 35, "className": "Whistling", "startOffsetMs": 31440,
     "endOffsetMs": 33840, "score": 0.95, "frameCount": 4}
  ],
  "truncated": false
}
```

classIndex/name은 모델에 포함된 521개 AudioSet 클래스 맵을 사용한다.
score는 sigmoid 모델 점수이며 정답 확률·소리의 확정·스트레스 점수가 아니다.
표시 기준 점수 이상인 프레임 상위 3개를 선택하고 같은 클래스가 연속된 프레임이면 병합한다.
score는 병합에 포함된 프레임 점수의 최댓값이다. 불연속 구간을 합치지 않는다.
후보가 100개를 넘으면 높은 점수의 100개만 남기고 truncated=true로 표시한다.
이 기준은 출력 후보를 제한할 뿐 스트레스 감지 임계값이 아니다.

시간 구간은 [공식 파라미터](https://github.com/tensorflow/models/blob/master/research/audioset/yamnet/params.py)의
0.96초 윈도·0.48초 간격에 근거한 대략적인 분석 구간이다. 정확한 소리 시작/종료 검출 결과가 아니다.
모델의 마지막 패딩 구간은 원본 길이로 제한한다. 단독 실행에서 session-id를 생략하면 RECORDING_RELATIVE이다.

## 무음과 실패

| status | 의미 |
|---|---|
| ANALYZED | 모델 실행 성공. 소리 후보가 없을 수도 있음 |
| SILENCE | 디코딩·모델 실행 성공 후 전체 RMS 에너지가 설정값 이하. candidates=[] |
| FAILED | 디코더/모델/의존성/시간 초과/출력 검증 실패. candidates=[]와 failureCode |

SILENCE는 모든 주변음의 부재를 확정하지 않는다. 전체 RMS 기반이므로 짧거나 작은 소리가 포함될 수 있다.
기준 점수를 넘은 후보가 없는 ANALYZED를 SILENCE로 바꾸지 않는다.
STT의 NO_SPEECH_DETECTED도 환경음 무음과 다르다. 말이 없더라도 다른 소리가 있을 수 있다.

```json
{
  "model": "yamnet/1",
  "status": "FAILED",
  "failureCode": "MODEL_UNAVAILABLE",
  "message": "환경음 분석을 사용할 수 없습니다. STT 전사문과 보호자 설명으로 상황을 확인해 주세요.",
  "scoreMeaning": "MODEL_ACTIVATION_NOT_PROBABILITY",
  "candidates": []
}
```

failureCode 예: DECODE_FAILED, INVALID_AUDIO, DURATION_LIMIT_EXCEEDED, MODEL_UNAVAILABLE,
INFERENCE_FAILED, INVALID_MODEL_OUTPUT, DEPENDENCY_UNAVAILABLE, HTTP_502/HTTP_503/HTTP_504.
환경음 실행 실패를 저장한 후에도 기존 STT·LLM 경로는 계속 진행한다.
따라서 사건 업로드가 201이어도 environmentalAudio.status는 FAILED일 수 있다.
반대로 이후 STT/LLM이 실패해도 앞서 커밋된 환경음은 남는다.
저장 실패 같은 DB 오류는 환경음 모델 실패로 숨기지 않는다.

## 재시도와 보호자 설명

`POST /events/{eventId}/audio/environment/retry`

- 기존 원본으로 누락되거나 실패한 환경음만 명시적으로 재분석한다. 기존 성공/무음 결과는 409다.
- 저장된 STT는 재호출하지 않는다. 환경음과 저장된 전사로 상황 초안을 다시 생성한다.
- 상황 버전이 바뀌므로 보호자의 상황 확인이 다시 필요하다. 기존 확인·실패·초안은 이전 레코드에 남긴다.
- 원본 없음·다른 작업 진행 중·최초 확인 미충족은 409다. 존재하지 않는 사건은 404다.
- 기존 전체 음성 재시도 POST .../audio/retry도 유지하며, 성공/무음 환경음과 성공한 전사는 재사용한다.

PATCH context의 보호자 설명 음성과 피드백 음성을 사건 당시 환경음으로 분석하지 않는다.
보호자 보완 시에는 사건 원본에서 저장한 환경음 후보를 재사용하고, 최신 보호자 설명을 우선한다.
YAMNet으로 전사의 화자를 분리하거나 반복 질문 채팅을 수행하는 기능은 추가하지 않는다.

## 상황 초안과 RAG

LLM 입력 environmentalAudio에 원본 분석 상태·점수·구간·불확실성을 전달한다.
환경음 인용은 source=ENVIRONMENTAL_AUDIO, quote=해당 className 원문 전체이며 실제 후보에 존재하는지 검증한다.
FAILED/SILENCE/누락 상태의 소리를 관찰 근거로 인용하면 거부한다.
환경음만 있고 발화와 보호자 설명이 없으면 상황 초안을 정보 부족으로 표시해야 한다.
원인/감정/화자 역할을 단정하지 않도록 지시하며, 실제 의미 정확성은 별도 평가가 필요하다.

event_ai_records에 environmentalAudioJson과 situationInputJson을 추가했다.
사건 원본의 분석과 실제 LLM에 전달한 STT·환경음·보호자 설명 스냅샷을 구분해 보존한다.
보호자 음성 레코드의 environmentalAudio는 null이며 situationInput의 사건 환경음 입력과 다르다.
RAG 안내 생성에도 저장된 사건 환경음 상태를 전달한다. 조회 시 재분석하지 않는다.
DB는 기존 ddl-auto=update 방식을 따른다. 기존 데이터는 새 필드 null로 호환한다.
운영 MySQL 변경과 인증/보호자 권한 연결은 이번 실행에서 수행하지 않았다.

## 서버 설정

```powershell
$env:YAMNET_PYTHON = "$PWD\audio-analysis\.venv\Scripts\python.exe"
$env:YAMNET_ENABLED = "true"
$env:YAMNET_TIMEOUT_SECONDS = "180"
# 설정 후 서버를 재시작한다. IntelliJ 실행이면 Run Configuration에 동일하게 설정한다.
```

- YAMNET_CANDIDATE_THRESHOLD: 기본 0.2, 0~1. 출력 후보 필터이며 확률 기준이 아니다.
- YAMNET_SILENCE_DBFS: 기본 -60, 허용 -120~-20. 정규화 PCM의 전체 RMS 에너지 기준이다.
- YAMNET_MAX_DURATION_SECONDS: 기본 600, 허용 1~600. 분석용 디코딩 길이 상한이다.
- YAMNET_TIMEOUT_SECONDS: 서버에서 Python 프로세스를 기다리는 상한이다.
- app.environment.script: 기본 audio-analysis/yamnet_analysis.py. 다른 실행 디렉터리에서는 절대경로로 설정한다.
- YAMNET_ENABLED=false: 미실행을 실패 상태로 남기고 STT는 유지한다. 성공/무음으로 표시하지 않는다.

환경음 단계가 추가돼 업로드 대기 시간이 늘어난다. 프론트/프록시 제한은 환경음+STT+LLM 합산 시간을 고려해야 한다.
환경음 모델을 요청마다 로드하는 동기 방식이며 백그라운드 워커·자동 재시도는 이번 범위에 없다.
모델 설치는 STT와 독립적이며 OPENAI_API_KEY/OPENAI_LLM_MODEL의 기존 설정은 유지한다.

## 검증 결과

- Java 전체 110개 통과. 최초 확인 차단, 동일 원본/세션 시간축, 환경음 실패 격리, STT 실패 후 환경음 보존,
  STT 재호출 없는 환경음 재시도, 보호자 설명 분리, 잘못된 소리 인용 거부와 저장 조회를 검증했다.
- Python 환경음 8개, STT/상황/피드백 23개, RAG 10개 통과.
- 실제 YAMNet으로 공식 WAV 및 변환 WebM/MP3/M4A를 실행했고, 무음/깨진 파일/스테레오 리샘플링도 확인했다.
- 사건 연동/LLM 입력은 H2와 대체 응답으로 검증했다. 실제 아동 녹음의 소리 분류 정확도나 LLM 서술의 의미 정확도를 검증한 것은 아니다.
- 운영 MySQL 스키마 반영과 실제 STT·LLM 유료 호출은 실행하지 않았다.
