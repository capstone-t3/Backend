# whisper-1 전사와 서비스 STT·LLM 연결

독립 CLI와 Spring 서버가 공유하는 한국어 음성 전사 모듈입니다.
입력은 팀원이 녹음한 사건 전후 음성 파일, 출력은 후속 맥락 추출에 전달할 JSON입니다.
음성 파일을 OpenAI API로 전송하는 유료 방식입니다. 로컬 Whisper 모델은 사용하지 않습니다.
Spring 사건 업로드·보호자 상황 설명·피드백의 STT와 상황/피드백 LLM 추출을 연결했습니다.
[전체 흐름, API 및 환경 설정](../docs/stt-llm-pipeline.md)을 참고하세요.
마이크 녹음·순환 버퍼·실제 생체신호 스트레스 모델·RAG 대응 생성은 포함하지 않습니다.

## 실행 (프로젝트 루트, PowerShell)

현재 PC는 Python 기본 버전이 설정되지 않아 아래처럼 설치된 3.12.1을 직접 사용합니다.

```powershell
& "$env:USERPROFILE/.pyenv/pyenv-win/versions/3.12.1/python.exe" -m venv stt/.venv
& ./stt/.venv/Scripts/python.exe -m pip install -r stt/requirements.txt
```

동일한 터미널에서 `OPENAI_API_KEY`가 설정되어 있어야 합니다. 값은 출력하지 않고 아래처럼 확인합니다.
IntelliJ의 Spring Run Configuration이나 다른 터미널에 설정한 값은 이 Python 프로세스에 자동으로 전달되지 않습니다.
`.env` 파일도 자동으로 읽지 않습니다.

```powershell
[bool]$env:OPENAI_API_KEY
```

`True`가 나온 터미널에서 다음을 실행합니다.

```powershell
New-Item -ItemType Directory -Force stt/recordings, stt/outputs
# 직접 녹음한 파일을 stt/recordings/scenario-01.wav 에 준비합니다.
& ./stt/.venv/Scripts/python.exe stt/transcribe.py stt/recordings/scenario-01.wav --session-id demo-session-1 --clip-start-offset-ms 30000 --output stt/outputs/scenario-01.json
```

`whisper-1`, 한국어(`ko`), `verbose_json`, segment 타임스탬프를 사용합니다.
API 키, API 결제 설정과 인터넷 연결이 필요합니다. 모델 다운로드나 GPU는 필요 없습니다.
입력은 25 MB 미만의 API 지원 음성 파일로 준비하세요(예: WAV, MP3, M4A).
자동 재시도는 비활성화하고 요청 제한시간은 120초로 설정했습니다.
타임아웃 후에는 서버에서 이미 처리됐을 수도 있으므로 재실행 시 추가 비용이 발생할 수 있습니다.
출력 파일은 덮어쓰지 않습니다. 원본 음성은 수정하거나 삭제하지 않습니다.
녹음과 출력은 Git에서 제외되며 이 도구가 자동으로 삭제하지 않으므로 실험 종료 후 직접 정리합니다.

`--clip-start-offset-ms 30000`은 녹음 파일의 시작이 관찰 세션 시작 후 30초라는 뜻입니다.
센서 이벤트 시각 자체가 아닙니다. 녹음과 센서는 같은 세션 시간축으로 맞춰야 합니다.
현재 WESAD 재생기 세션 ID와 DB 관찰 세션 ID는 별개이므로 자동 연결됐다고 간주하면 안 됩니다.

## 출력 예시 (설명용이며 실제 추론 결과가 아님)

```json
{
  "sessionId": "demo-session-1",
  "clipStartOffsetMs": 30000,
  "clipEndOffsetMs": 35000,
  "language": "ko",
  "status": "TRANSCRIBED",
  "text": "이제 정리하고 밥 먹자. 더 할래.",
  "segments": [
    {"startOffsetMs": 30100, "endOffsetMs": 32000, "text": "이제 정리하고 밥 먹자.", "speaker": "UNKNOWN"},
    {"startOffsetMs": 32500, "endOffsetMs": 34000, "text": "더 할래.", "speaker": "UNKNOWN"}
  ],
  "engine": "openai-api",
  "model": "whisper-1"
}
```

화자 구분 기능은 없습니다. 발화 내용을 근거로 아이/보호자 역할을 채우지 않습니다.
`NO_SPEECH_DETECTED`는 모델이 발화를 반환하지 않았다는 뜻으로, 실제 무음이라는 보장은 아닙니다.
전사와 타임스탬프는 모델 출력이며 관찰 사실로 확정하지 않습니다.

## 검증

```powershell
& "$env:USERPROFILE/.pyenv/pyenv-win/versions/3.12.1/python.exe" -m unittest discover -s stt -p test_transcribe.py
```

자동 테스트는 API 클라이언트를 대체해 요청 옵션, 시간축 변환, 화자 미확정, 발화 미검출, 잘못된 입력과 API 실패 처리를 확인합니다.
실제 전사 정확도나 속도를 검증하는 테스트는 아닙니다.
실제 평가에는 모의 음성과 사람이 작성한 정답 전사가 필요합니다. 동일 파일로 문자 오류율(CER),
중요 발화 누락/추가, 무음 구간의 잘못된 전사, 처리 시간을 기록하세요.
성인 모의 음성 결과를 ASD 아동 음성 성능으로 해석하지 않습니다.

다음 단계는 파일 전사 검증 → 앱의 사건 전후 클립 확보 → Spring 세션에 연결 → 맥락 추출 순서입니다.

구현 참고: https://developers.openai.com/api/docs/guides/speech-to-text
