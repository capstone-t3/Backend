# 사건 생성·조회 API

- `POST /sessions/{sessionId}/events`: 감지 측이 사건을 등록한다.
  요청: `{"detectedAt":"2026-11-01T06:45:00Z"}`.
  detectedAt은 필수 Instant이며 누락/null/잘못된 형식은 400이다.
  세션이 없으면 404, OBSERVING이 아닌 종료·취소 세션이면 409다.
  생성 성공은 201과 `Location: /events/{eventId}`, 상세 DTO를 반환한다.
  초기 status는 서버에서 DETECTED로 지정하며 summary/actualResponse/outcome은 null이다.
  세션은 URL로 결정하며 생성 요청으로 처리 상태나 대응 결과를 지정하지 않는다.
  감지 시각은 클라이언트가 전달한 값을 저장한다. 스트레스 감지 자체는 수행하지 않는다.
  중복 요청은 별개의 사건을 생성한다. 멱등성·쿨타임·자동 분석·알림은 미구현이다.

- `GET /sessions/{sessionId}/events`: eventId, detectedAt, status 배열.
  summary, outcome도 포함하며 미기록 값은 null이다. guardianContext는 포함하지 않는다.
  해당 세션만 조회하고 detectedAt 내림차순, 같은 시각은 id 내림차순이다.
  세션이 존재하고 사건이 없으면 200과 []를 반환한다. 세션이 없으면 404다.
- [GET /children/{childId}/events](child-events-api.md): 아동의 모든 세션에 속한 사건을
  같은 DTO 배열로 최신순 조회한다. 사건이 없으면 200과 [], 아동이 없으면 404다.
- `GET /events/{eventId}`: eventId, sessionId, childId, detectedAt, status 객체.
  사건이 없으면 404다. 상세에는 summary, actualResponse, outcome, guardianContext도 포함한다.
  guardianContext는 보호자가 보완·수정한 상황 설명이며 미기록 시 null이다.
  [PATCH /events/{eventId}/context](event-context-api.md)로 입력한다.
  summary는 상황 요약, actualResponse는 보호자가 실제로 수행한 대응이다.
  outcome은 EFFECTIVE(효과 있음), INEFFECTIVE(효과 없음), UNKNOWN(판단 불가), FALSE_ALARM(보호자 확인 오알림)이다.
  세 항목은 기록이 없으면 null이며 status에서 추론하지 않는다.
  summary와 actual_response는 nullable TEXT, outcome은 nullable EnumType.STRING으로 저장한다.
  기존 ddl-auto=update 방식으로 컬럼을 반영한다. summary는 최신 상황 추정의 짧은 제목이다.
  [사건 음성과 보호자 보완의 STT·LLM 파이프라인](stt-llm-pipeline.md)에서 생성·저장하며 조회 중 생성하지 않는다.
  실제 대응/결과는 [POST /events/{eventId}/feedback](event-feedback-api.md)로 기록한다.

- [GET /events/{eventId}/guidance](event-guidance-api.md): 저장된 대응 후보와 근거 출처 또는
  보류 사유를 조회한다. 응답 상태는 READY/WITHHELD이며 미준비·상황 변경 시 PENDING이다.

기존 ResponseStatusException과 Spring 오류 응답을 사용한다.
두 조회 Service 메서드는 읽기 전용 트랜잭션에서 DTO로 변환하며 데이터를 변경하지 않는다.
생성 Service 메서드는 쓰기 트랜잭션에서 사건을 저장한다. 추가 스키마 변경은 없다.

## 모델 및 스키마

기존 `spring.jpa.hibernate.ddl-auto=update` 설정을 따른다.
앱 시작 시 Entity 매핑으로 observation_events 테이블이 반영된다.
id는 Long IDENTITY PK, session_id는 observation_sessions FK이며 필수다.
detected_at은 필수 Instant, status는 필수 EnumType.STRING이다.
세션별 최신순 조회를 위해 (session_id, detected_at) 인덱스를 정의했다.
별도 마이그레이션 도구나 운영 DB 직접 변경은 추가하지 않았다.

status: DETECTED(감지됨, 후속 분석 대기), ANALYZING(음성·맥락 분석 중),
AWAITING_CONFIRMATION(보호자 상황 확인 또는 추가 응답 대기),
GENERATING_GUIDANCE(대응 후보 생성 중), GUIDANCE_READY(대응 후보 조회 가능),
GUIDANCE_WITHHELD(정보나 근거 부족으로 안내 보류), CLOSED(사건 처리 종료).
이 값은 처리 단계이며 스트레스·회복·피드백 작성 여부를 뜻하지 않는다.
생성 API는 감지 측에서 호출할 수 있다. 실제 생체신호 스트레스 감지·자동 사건 생성·쿨타임은 미구현이다.
음성/상황 처리 상태와 CONTEXT_CONFIRMED는 STT·LLM 파이프라인에서 관리한다.

## 인증 미구현

현재 인증 주체와 아동-보호자 관계가 없으므로 생성 및 조회 API 모두 인증·권한 검증이 없다.
권한 검증은 미완료이며 다른 보호자 접근 거부 테스트도 구성할 수 없다.
도입 시 신뢰할 수 있는 인증 주체를 Service에 전달하고 세션/사건 조회 후
DTO 변환 전에 연결된 아동에 대한 보호자의 권한을 검사해야 한다.
생성 시에도 사건 저장 전에 신뢰할 수 있는 호출자의 생성 권한을 검증해야 한다.

## 테스트

기존 JUnit 5 및 standalone MockMvc 방식에 H2 기반 DataJpaTest를 결합한다.
실제 JPA Repository로 세션 필터링, 감지 시각 최신순, 상세와 문자열 상태 저장,
빈 목록 및 세션/사건 미존재 404를 검증한다. H2는 테스트 전용이다.

실행 결과: ObservationEventTests 10개와 기존 SessionStatusTests 4개,
AnalysisControllerTests 2개, FcmNotificationServiceTests 4개, 총 20개 통과.
생성 후 목록·상세 재조회, 초기 DETECTED 및 상세 부가 필드 null,
세션 미존재 404, 종료·취소 세션 409, 잘못된 요청 400과 실패 시 미저장도 검증했다.
상세의 미기록 null과 세 가지 outcome의 문자열 저장 및 조회도 검증했다.
전체 애플리케이션 컨텍스트 테스트와 실제 MySQL 스키마 적용은 실행하지 않았다.
