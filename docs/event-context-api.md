# 보호자의 상황 보완·수정

`PATCH /events/{eventId}/context`

```json
{
  "guardianContext": "큰 소리가 아니라 헤드셋이 불편해서 귀를 만진 상황이에요."
}
```

guardianContext는 필수이며 null, 빈 문자열, 공백만 있는 문자열은 400이다.
최대 5000자이며 초과 시 400이다. 없는 사건은 기존 ResponseStatusException으로 404다.
성공은 200과 갱신된 EventDetailResponse를 반환한다.
GET /events/{eventId}에도 nullable guardianContext를 포함한다.

summary는 기존 상황 요약, guardianContext는 보호자가 기록한 상황 설명이다.
요약이 없거나 잘못된 상황 모두 설명을 입력할 수 있으며 summary 원문은 보존한다.
동일 API를 다시 호출하면 guardianContext 전체를 최신 입력으로 교체한다.
보완 시에는 기존 설명을 포함한 최종 내용을 보낸다. 별도 수정 이력은 저장하지 않는다.
actualResponse, outcome, 세션/아동 연결, 감지 시각 및 사건 status는 변경하지 않는다.
현재 상태별 수정 제한이나 자동 상태 전이를 추가하지 않는다.

쓰기 트랜잭션과 JPA 변경 감지로 저장한다.
기존 ddl-auto=update에 따라 observation_events.guardian_context nullable TEXT 컬럼을 반영한다.
실제 MySQL 적용은 이번 테스트에서 수행하지 않는다.

현재 작업 트리에 맥락 분석 및 대응 안내 작업 등록 기능이 없으므로 이 API는 보호자 입력 저장까지 구현한다.
향후 맥락 분석/대응 안내 생성은 guardianContext가 있으면 이를 우선 반영하고,
필요한 재분석 작업 및 상태 전이는 해당 파이프라인 도입 시 연결해야 한다.
사용자 입력을 모델이 관찰한 사실이나 검증된 분석 결과로 취급해서는 안 된다.

인증 및 아동-보호자 관계가 없어 수정 권한 검증은 미구현이다.
도입 시 Service에서 사건 조회 후 updateContext 호출 전에 신뢰할 수 있는 보호자의 권한을 확인한다.
다른 보호자 접근 거부 테스트는 인증 주체와 소유 관계가 없어 현재 구성할 수 없다.

JUnit 5/MockMvc/H2로 저장·재조회, 기존 설명 정정, 요약 미존재 시 보완,
다른 사건 필드 보존, 입력 검증 및 5000자 경계, 미존재 사건 404를 검증한다.

검증 결과: EventContextTests 5개를 포함한 Java 전체 26개 테스트 통과.
전체 컨텍스트 테스트는 외부 DB 대신 H2 데이터소스로 실행했다.
