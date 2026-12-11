# 보호자의 상황 보완·수정과 일치 확인

`PATCH /events/{eventId}/context`

텍스트 요청은 기존 필드를 유지한다.

```json
{"guardianContext":"장난감이 고장나서 더 놀 수 없었던 상황이에요."}
```

guardianContext는 필수, 최대 5000자다. 누락/null/공백/길이 초과는 400, 없는 사건은 404다.
동일 PATCH에 multipart/form-data의 file을 보내면 보호자 추가 설명을 whisper-1로 전사한다.
사건 당시 녹음과 구분해 GUARDIAN_AUDIO로 저장하고 시간축은 RECORDING_RELATIVE다.

이제 입력 저장 후 LLM이 사건 전사문과 최신 보호자 설명을 반영해 상황을 다시 정리한다.
성공은 200과 갱신된 상세 DTO다. summary는 새 상황 제목, situation.detail은 상세 요약이다.
이전 AI 추정, 원문 전사 및 확인 값은 이전 처리 레코드에 보존한다.
최신 보호자 입력은 guardianContext와 원본 입력 레코드에 저장한다.
actualResponse/outcome/최초 스트레스 확인은 변경하지 않는다.
처리 중 ANALYZING, 추정 완료 후 AWAITING_CONFIRMATION이다.

추정 상황의 일치 확인은 별도 API다.

```http
POST /events/10/context/confirmation
Content-Type: application/json

{"situationId":123,"matches":true}
```

현재 버전에 맞으면 MATCHED와 확인 시각을 저장하고 CONTEXT_CONFIRMED로 진행한다.
틀리면 matches=false로 NOT_MATCHED를 저장하고 음성/텍스트 설명을 입력할 수 있다.
오래된 상황 ID 또는 정보 부족 상황을 보완하지 않고 확인하는 요청은 409다.
최초 스트레스 확인 POST /events/{eventId}/confirmation과 의미 및 저장 필드를 구분한다.
반복 질문 대화나 대응 후보 생성은 이 단계에서 수행하지 않는다.

외부 처리 중 DB 트랜잭션을 유지하지 않고, 단계별 입력·전사·AI 결과·실패를 저장한다.
실패를 정보 부족 결과로 바꾸지 않는다. 실패 후에도 원문과 앞서 저장된 전사는 보존한다.
상세한 오류·설정·스키마·현재 미구현 범위는 [공통 파이프라인 문서](stt-llm-pipeline.md)를 참고한다.
인증·보호자 권한 검증은 여전히 미구현이다.
