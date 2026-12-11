# 아동의 과거 사건 목록 조회

`GET /children/{childId}/events`

해당 아동의 모든 관찰 세션에 저장된 사건을 조회한다.
감지 시각 detectedAt 내림차순이며 같은 시각이면 사건 id 내림차순이다.
과거 이력은 현재까지 저장된 사건 전체를 뜻하며 CLOSED 또는 종료된 세션으로 제한하지 않는다.
다른 아동의 사건은 제외한다. 기간 필터와 페이지네이션은 이번 범위에 포함하지 않는다.

200 응답은 기존 세션 사건 목록과 같은 EventListResponse 배열이다.
summary/outcome을 함께 반환하며 미기록 값은 null이다. guardianContext 원문은 반환하지 않는다.

```json
[
  {
    "eventId": 10,
    "detectedAt": "2026-11-03T06:00:00Z",
    "status": "CLOSED"
  }
]
```

사건이 없거나 아직 세션이 없는 아동은 200과 []를 반환한다.
아동이 없으면 기존 ResponseStatusException 방식의 404다.
Long 형식이 아닌 childId는 400이다. 사건 상세는 GET /events/{eventId}로 조회한다.

읽기 전용 트랜잭션과 DTO를 사용하고 사건·세션 상태를 변경하지 않는다.
기존 연관관계와 Repository 파생 쿼리를 사용하므로 스키마 변경은 없다.

인증 및 보호자-아동 관계가 없으므로 조회 권한 검증은 미구현이다.
도입 시 ChildEventService에서 사건 조회 전에 인증된 보호자의 아동 접근 권한을 확인해야 한다.
다른 보호자 접근 거부 테스트는 현재 구성할 수 없다.

H2/MockMvc로 여러 세션의 사건 조회, 다른 아동 제외, 최신순과 동시각 정렬,
빈 목록(세션 미존재 포함), 아동 미존재 404, 잘못된 ID 400 및 데이터 불변을 검증한다.

검증 결과: ChildEventTests 5개 포함 Java 전체 53개 테스트 통과.
전체 애플리케이션 컨텍스트 테스트도 H2 데이터소스로 실행했다.

## 아동 프로필의 행동 유형

`POST /children` 및 `PATCH /children/{id}`의 `behaviorTypes`에 아래 값을 여러 개 보낼 수 있다. 등록과 프로필 조회·수정 응답에도 이 배열이 포함된다.

| 저장 값 | 화면 표시 |
|---|---|
| `ATTENTION` | 관심필요형 |
| `TASK_AVOIDANCE` | 과제회피형 |
| `SENSORY_SEEKING` | 감각자극추구형 |
| `ACCESS_TO_ITEM_OR_ACTIVITY` | 물건·활동 얻기 |

예시 필드 `"behaviorTypes": ["SENSORY_SEEKING", "TASK_AVOIDANCE"]`. 수정 시 필드를 생략하거나 `null`이면 기존 선택을 유지하고, `[]`이면 선택을 모두 지운다. 유형은 현재 상황과 함께 검토하는 프로필 정보다.
