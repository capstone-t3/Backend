# 교수 피드백: 사건 녹음의 직접 상황 분석과 청취 구간

이 문서는 변경 제안이다. 기존 STT·YAMNet 사건 분석 경로를 교체한 구현 완료 문서가 아니다.

## 현재 사건 녹음 응답

사건 녹음은 기존 STT·YAMNet을 실행한 다음 `audio-analysis/highlight.py`로 다시 들을 구간을 하나 선택한다.
사건 녹음 처리 중에는 LLM 상황 요약을 호출하지 않는다. YAMNet 소리 후보를 구간 선택에 사용하고,
STT 발화는 인접 맥락을 보여주는 데 사용한다. 후보가 없으면 실제 녹음 끝의 최대 10초를 반환한다.

- `GET /events/{eventId}/audio` 응답의 `audioHighlight`에 `status`와 `highlight`가 들어간다.
- 사건 상세에서는 같은 결과를 `incidentAudio.audioHighlight`에서 조회한다.
- `highlight`에는 `startOffsetMs`, `endOffsetMs`, `reasons[]`가 들어간다. 오프셋은 관찰 세션 기준이다.
  플레이어에서 사용할 녹음 기준 위치는 각 오프셋에서 `clipStartOffsetMs`를 뺀 값이다.
- 내용에 대한 확인이 필요하면 기존 보호자 설명 등록·확인 경로를 사용한다. 하이라이트는 확인된 상황으로 저장되지 않는다.

보호자 화면은 사건 상세의 `situation.guardianSummary`에서 `title`, `observed`,
`confirmationQuestion` 순서로 표시한다. 값이 없는 질문은 숨긴다.
보호자가 직접 입력한 설명은 사건의 `guardianContext`에 별도로 있다.
근거를 펼치는 화면에서는 `situation.aiResult.evidence`를 읽고,
상세 분석에서는 `incidentAudio.transcription`과 `incidentAudio.environmentalAudio`를 읽는다.
하이라이트 안내는 `incidentAudio.audioHighlight.listeningPrompt`를 사용한다.
기존 `title`과 `detail`도 보호자용 문장으로 반환하며 원본 분석 기록은 저장된 그대로 보존한다.

보호자가 설명 입력을 건너뛰면 `POST /events/{eventId}/audio/situation`으로 완료된 녹음의
전사와 환경음 근거에서 상황 초안을 요청할 수 있다. 본문은 필요 없다. 이 초안에도 기존
`POST /events/{eventId}/context/confirmation` 확인이 필요하며 정보가 부족하면 승인할 수 없다.

상황 초안을 저장할 때 검증된 인용을 사용해 기존 하이라이트를 다시 계산한다.
이미 상황 초안이 있는 사건은 `POST /events/{eventId}/audio/highlight/refresh`로 저장된 근거를
사용해 구간만 다시 계산할 수 있다. 이 요청은 전사, 환경음 분석, 상황 생성 및 대응 안내 생성을 다시 호출하지 않는다.

## 목표

같은 사건 녹음을 STT·환경음 모델에 각각 보내는 대신 오디오 입력을 지원하는 모델로
상황 초안과 보호자가 확인할 청취 후보 구간을 함께 얻는다.
명확한 근거가 없으면 상황을 확정하지 않으며 보호자의 설명·수정을 받는다.
최초 DISTRESS_CONFIRMED 후 분석하는 정책, 보호자 확인 후 WHO 근거 검색·대응 생성은 유지한다.
보호자 설명·피드백 음성은 별도 용도이며 기존 STT 유지 여부를 사건 분석 변경과 구분한다.

## 제안 흐름

녹음 보관 → 보호자 최초 확인 → 오디오 모델의 사건 분석 → 상황 초안·청취 후보 구간 저장
→ 보호자가 해당 구간을 듣고 확인/수정 → 확인된 상황과 아동 프로필로 기존 WHO 검색·대응 생성.

## 반환 내용 제안

- 상황 제목·상세와 정보 부족 여부
- 녹음에서 들리는 내용과 추정 내용을 구분
- listenSegments: startOffsetMs, endOffsetMs, reason
- timebase=RECORDING_RELATIVE: 업로드된 실제 녹음의 시작을 0으로 사용
- model, 분석 처리 상태, 보호자 확인 상태

예: 263초 녹음에서 80~100초를 청취 후보로 제안한다면 UI는 ‘01:20~01:40 들어보기’로 표시한다.
이 구간은 모델의 제안이며 실제 소리 종류·스트레스 원인·정답 구간으로 확정하지 않는다.
세션 기준 위치가 필요하면 서버에 보관된 녹음의 clipStartOffsetMs를 더해 별도로 계산한다.
실제 녹음이 3분이면 3분 길이에 맞춰 검증하며 없는 5분 구간을 만들지 않는다.

## 구현 전에 확인할 사항

1. 오디오 입력을 지원하는 모델·API와 계정 접근 가능 여부 확인.
   기존 텍스트용 Responses 호출에 파일을 첨부하는 것만으로 대체하지 않는다.
2. 녹음 길이·파일 크기·지원 형식·호출 시간 및 비용 확인.
3. 청취 후보의 0 <= start < end <= 실제 길이 검증, 정렬·중복·개수 제한.
4. 모델의 시간 위치 정확성을 실제 녹음과 대조. 수치가 범위 안에 있다는 것만으로 정확성을 보장하지 않는다.
5. GPT-Audio 공식 모델 문서는 Structured Outputs를 지원하지 않는다고 명시한다.
   해당 모델을 선택하면 기존 strict JSON Schema 호출을 그대로 사용할 수 없으므로 결과 검증·실패 처리를 별도로 설계한다.
6. 보관 음성을 보호자가 해당 위치부터 재생할 파일 조회·구간 재생 API와 프론트 연결이 필요하다.
   현재 음성 GET은 처리 JSON 조회이므로 이것만으로 파일을 재생할 수 없다.
7. 기존 경로를 삭제하지 않고 선택 가능한 시험 경로로 검증한 뒤 기본 경로 전환을 결정한다.

오디오 모델 하나로 바꾼다는 이유만으로 화자 식별·소리 구분·무음 환각·시간 위치 오류가 해결된다고 표시하지 않는다.

공식 확인 자료:
- https://developers.openai.com/api/docs/guides/audio-chat-completions
- https://developers.openai.com/api/docs/models/gpt-audio
