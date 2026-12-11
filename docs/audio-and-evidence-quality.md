# 녹음·전사 품질과 대응 근거 적용성

## 처리 순서

최초 확인 정책은 유지한다. 사건 녹음은 미확인 상태에서도 보관하지만,
DISTRESS_CONFIRMED 이후에만 YAMNet·STT·상황 초안을 실행한다.
FALSE_ALARM과 UNCERTAIN은 분석을 시작하지 않는다.

1. 같은 사건 원본을 YAMNet과 STT에 전달한다.
2. STT는 FFmpeg로 최대 600초의 16kHz 모노 PCM을 디코딩하고 WebRTC VAD로 발화 후보 구간을 확인한다.
3. 발화 후보가 없으면 유료 Whisper 호출을 하지 않는다. 이는 발화 미검출이며 환경음 부재를 의미하지 않는다.
4. 발화가 있으면 기존 whisper-1 verbose_json을 사용한다. 원본 시간축을 유지하기 위해 녹음을 이어 붙이지 않는다.
5. VAD와 겹치지 않는 전사 구간, no_speech_prob > 0.6이면서 avg_logprob < -1인 구간,
   compression_ratio > 2.4이면서 avg_logprob < -1인 구간을 분석 입력에서 제외한다.
6. 유효 전사·환경음 후보·최신 보호자 설명으로 상황을 정리하고 보호자가 확인한다.
7. 확인된 상황으로 WHO 자료를 검색하고, 별도 LLM 호출로 각 검색 문단과 전문가 지침의 적용 가능성을 평가한다.
8. 적용 가능한 근거가 없으면 WITHHELD로 저장한다. 좋아하는 활동만으로 후보를 생성하지 않는다.
9. 적용 가능한 근거가 있으면 전체 필수 연결 문맥과 프로필을 전달해 후보를 생성한다.
   후보의 직접 출처는 적용 가능 판정을 받은 자료여야 한다. 이후 기존 독립 검토도 통과해야 한다.

## 전사 저장과 조회

기존 transcription.text/segments는 분석에 사용하는 유효 전사다.
rawText/rawSegments는 Whisper가 실제 반환한 원본과 품질 점수이며 별도로 보존한다.
Whisper를 실행하지 않았다면 rawText=null, rawSegments=[]다. 기존 JSON 저장 필드와 상세 응답으로 조회하며 DB 변경은 없다.
quality.status는 ACCEPTED, NO_SPEECH_DETECTED, NO_USABLE_TRANSCRIPT이며
quality.whisperExecuted와 rejectedSegments(index/reason)를 함께 확인한다.
전사 점수나 VAD 결과는 정답 확률·화자 역할의 증거가 아니다.
기존에 저장된 전사·상황을 자동으로 수정하지 않는다. 기존 재시도는 저장된 전사를 재사용할 수 있으므로
새 필터 검증에는 새 사건 녹음을 사용한다.
무음 단어 블랙리스트는 사용하지 않는다. 실제로 말한 ‘고맙습니다’는 유지한다.
원본/제외 전사는 상황 추정·대응 생성 입력으로 재사용하지 않는다.

VAD는 잡음·작은 발화·아동 음성에서 오탐/누락이 가능하다. 발화 미검출을 확정적 무음으로 표현하지 않는다.
기본 STT_VAD_MODE=1(0~3), STT_MIN_SPEECH_MS=60(30~1000)이며 실행 환경변수로 조정한다.
각 프레임은 30ms이고 전사 구간과 겹침을 비교할 때 150ms 여유를 둔다.
Whisper 품질 임계값은 휴리스틱으로 정확도 보장이 아니며 실제 녹음으로 추가 평가해야 한다.
디코딩·VAD 의존성·API 실패는 발화 없음이나 피드백 UNKNOWN으로 바꾸지 않고 기존 처리 실패로 관리한다.
보호자 설명·피드백 음성도 동일한 STT 필터를 사용하지만 YAMNet을 실행하지 않는다.

## Python 실행과 환경음 실패

기본 python 설정은 각 스크립트 폴더의 .venv/Scripts/python.exe(Windows) 또는 .venv/bin/python(그 외)이
존재하면 해당 가상환경을 사용한다. 없으면 기존 python 명령으로 실행한다.
명시적인 OPENAI_PYTHON/YAMNET_PYTHON/RAG_PYTHON 경로는 우선한다. 서버 재시작이 필요하다.
STT 환경에는 stt/requirements.txt를 설치해야 한다. RAG와 TensorFlow 환경은 별도로 유지한다.

환경음 FAILED 응답은 기존 failureCode/message를 유지하고 diagnosticHint를 추가한다.
DEPENDENCY_UNAVAILABLE, MODEL_UNAVAILABLE, DECODE_FAILED, HTTP_503, HTTP_504를 구분해 점검한다.
실패해도 STT와 보호자 설명으로 진행한다. 모델 실행에 성공한 저에너지 입력의 SILENCE와 FAILED는 다르다.
로컬 성공은 프론트가 사용하는 배포 서버의 성공을 보장하지 않는다.

## 근거와 제한

첨부된 rag-service/data/chunks_bilingual.jsonl의 원문·번역 초안·청크 ID·PDF 페이지·URL·필수 연결 관계를 변경하지 않는다.
첨부 파일의 50개 문단 중 hold_for_review 13개는 기존 인덱스 생성 정책에 따라 제외하며,
검색 대상은 translation_draft 37개다. 검토 보류 자료를 임의로 검색 대상으로 승격하지 않는다.
검색 점수에 임의의 확률 기준을 적용하지 않고 현재 상황·프로필·적용 조건에 대한 별도 검토를 수행한다.
applicability.assessments(sourceType/referenceId/applicable/reason)는 생성 작업의 결과 JSON에 보존한다.
판정 누락·중복·조작된 출처·LLM 실패는 처리 실패이며, 정상적인 근거 부족 WITHHELD와 구분한다.
전문가 지침만 적용 가능하면 EXPERT 출처의 후보를 허용하며 WHO 근거로 가장하지 않는다.
좋아하는 활동은 근거 있는 방법을 개인화하고 피해야 할 자극·대응은 후보를 제외하는 데 사용한다.
이 검토도 LLM 판정이며 실제 적절성을 보장하지 않는다. WHO 한국어 자료는 전문가 검토 전 번역 초안이다.
화자 분리와 아이/보호자 역할 등록은 이번 변경에 포함하지 않는다. 모든 전사 화자는 UNKNOWN이다.

5분은 최소 대기 시간이 아니라 최대 버퍼다. 세션 시작 3분 후 감지되면 확보된 3분을 전송한다.
서버는 실제 세션 ID와 시작·종료 시각을 검증한다. 짧다는 이유만으로 정보 부족으로 확정하지 않는다.

참고: [OpenAI 전사 API](https://developers.openai.com/api/reference/resources/audio/subresources/transcriptions/methods/create),
[WebRTC VAD 입력 규격](https://pypi.org/project/webrtcvad-wheels/2.0.14/).
## 사건 녹음 분석의 병렬 실행과 YAMNet 워커

Spring은 저장된 같은 녹음에서 STT와 YAMNet을 병렬로 시작한다. 하이라이트 계산은
두 결과가 준비된 뒤 시작한다. STT가 실패해도 환경음 결과를 저장하며, 재시도
시 이미 저장된 결과를 활용한다.

배포 시 Spring과 같은 작업 디렉터리 및 오디오 저장 경로로 YAMNet의 기존
Python 인터프리터에서 `audio-analysis/yamnet_service.py --port 8101`을
상시 실행한다. 모델 로드 후 `http://127.0.0.1:8101/health`가 200을 반환하면
Spring에 `YAMNET_WORKER_URL=http://127.0.0.1:8101`을 설정한다. URL 미설정
또는 연결 실패 시 기존 CLI 분석 경로를 사용한다. 워커는 업로드된 사건 녹음
디렉터리에서 저장 파일명으로만 읽으며 루프백에 바인딩한다.

상황 초안에 보내는 전사문은 한 번만 전달한다. 환경음 상태와 클래스별 최고
점수만 전달하고, 원본 타임스탬프와 상세 후보는 분석 기록에 보존한다.
녹음 분석 응답의 `fullRecording`은 앱에 저장된 원본 전체를 재생할 때 사용하는
세션 기준 시작·끝 시간이다. 하이라이트를 재생할 때도 동일한 원본 파일을 사용한다.
상세 `environmentalAudio.candidates`는 시간 구간별 환경음 후보를 담는다.
