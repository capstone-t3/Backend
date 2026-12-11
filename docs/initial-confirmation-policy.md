# 최초 보호자 확인 정책

`POST /events/{eventId}/confirmation`

후속 [워치 녹음 보관 정책](recording-buffer-policy.md)에서 확인 전 파일 보관을 추가했다.
POST /events/{eventId}/audio/recordings는 저장만 가능하며, DISTRESS_CONFIRMED 확인 후에만 워커가 분석한다.
이 문서의 분석 차단 정책과 기존 POST .../audio의 409 동작은 유지한다.

```json
{"confirmation":"UNCERTAIN"}
```

| 화면 선택 | confirmation | 이후 처리 |
|---|---|---|
| 스트레스 상황으로 보임 | DISTRESS_CONFIRMED | 보호자가 그렇게 관찰한 결과. 녹음 업로드·상황 분석 가능 |
| 오알림 | FALSE_ALARM | 명시적인 오알림 확인. 분석·안내 생성 차단 |
| 판단 어려움 | UNCERTAIN | 스트레스로 확정하지 않음. 분석·안내 대기 |

프론트 소스는 이 저장소에 없으므로 실제 버튼 연결은 프론트에서 반영해야 한다.
‘힘들어 보이지 않아요’ 같은 문구를 시스템이 임의로 오알림으로 해석하지 않는다.

확인 저장은 200, 없는 사건은 404, 누락/null/잘못된 enum은 400이다.
같은 선택 반복은 확인 시각을 바꾸지 않는다. UNCERTAIN은 이후 DISTRESS_CONFIRMED 또는 FALSE_ALARM으로 변경 가능하다.
확정된 두 선택을 다른 값으로 변경하면 기존 정책대로 409다. 분석 처리 중 다른 선택으로 변경해도 409다.
처음 판단 어려움으로 기록한 뒤 확정하면 initiallyConfirmedAt은 최종 선택의 기록 시각으로 갱신된다.
확인 변경의 전체 이력은 별도로 저장하지 않는다.

확인 요청 자체는 STT·LLM을 실행하지 않는다. DISTRESS_CONFIRMED 이후 별도의 음성 업로드 또는 상황 보완 요청으로 분석한다.
미확인(null), UNCERTAIN, FALSE_ALARM 사건의 다음 요청은 409이며 외부 AI를 호출하지 않는다:

- POST /events/{eventId}/audio
- POST /events/{eventId}/audio/retry
- PATCH /events/{eventId}/context (텍스트·음성)
- POST /events/{eventId}/context/confirmation

GET /events/{eventId}/guidance는 미확인·판단 어려움이면 PENDING, 오알림이면 WITHHELD와 빈 candidates 및 오알림 사유를 반환한다.
이는 조회 응답이며 GET에서 안내 레코드를 생성하지 않는다. 안내 엔티티 생성 경로에도 최초 확인 제약을 적용한다.
기존에 저장된 원본 분석·안내 이력은 삭제하지 않는다. 사건 상세의 과거 안내 스냅샷은 역사 기록이다.

최초 확인은 EventStatus(처리 단계), 상황 초안의 MATCHED/NOT_MATCHED, 피드백 outcome과 별개다.
FALSE_ALARM 선택으로 피드백 outcome을 덮어쓰거나 사건을 CLOSED로 바꾸지 않는다.
오알림 사건은 위 제약으로 안내 처리를 종료한다. 시스템 처리 실패를 FALSE_ALARM 또는 UNCERTAIN으로 변환하지 않는다.
피드백 저장과 기록 조회의 기존 계약은 유지한다.

DB는 기존 ddl-auto=update 방식으로 initial_confirmation 문자열 enum에 UNCERTAIN을 반영한다.
기존 null·DISTRESS_CONFIRMED·FALSE_ALARM 데이터는 보존한다. 실제 운영 DB 반영은 배포 시 확인해야 한다.
인증·보호자 관계 검증은 여전히 미구현이다.
