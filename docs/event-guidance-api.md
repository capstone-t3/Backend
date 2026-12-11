# 사건 대응 안내 조회

`GET /events/{eventId}/guidance`

생성 연결은 [RAG 안내 생성 API](guidance-generation-api.md)에 구현했다.
현재 확인된 상황으로 `POST /events/{eventId}/guidance`를 호출해 생성·저장하며 GET은 조회만 수행한다.
응답에 summary/questions/generatedAt, 후보 적용 조건과 출처 ID·페이지·인용문을 추가했다.

STT·LLM 파이프라인의 상황 결과가 있으면 현재 버전이 MATCHED로 확인되어야 안내를 반환한다.
미확인·정보 부족·수정 중인 상황은 PENDING이다. [상황 확인과 저장된 안내 스냅샷](stt-llm-pipeline.md)을 참고한다.

사건에 저장된 대응 후보와 근거 출처 또는 안내 보류 결과를 반환한다.
읽기 전용 트랜잭션에서 DTO를 생성한다. GET은 생성 작업 등록, 외부 호출,
데이터 저장, 사건 상태 변경을 수행하지 않는다. 없는 사건은 기존 방식의 404다.

## 응답

저장된 안내 결과가 READY인 경우 200:

```json
{
  "eventId": 10,
  "status": "READY",
  "candidates": [
    {
      "id": 1,
      "title": "대응 후보 제목",
      "description": "부모가 시도할 수 있는 방법 설명",
      "sources": [
        {
          "title": "근거 자료 제목",
          "url": "https://example.org/document",
          "section": "참고한 부분"
        }
      ]
    }
  ],
  "withheldReason": null
}
```

위 내용은 응답 구조 설명용 예시다. 실제 대응이나 근거 자료를 뜻하지 않는다.
후보와 출처는 저장된 순서대로 반환한다. section은 참고 구간이 미기록이면 null이다.

안내 보류 결과가 저장된 경우 200:

```json
{
  "eventId": 10,
  "status": "WITHHELD",
  "candidates": [],
  "withheldReason": "현재 상황에 맞는 대응 후보를 제시할 정보가 부족합니다."
}
```

아직 결과가 없거나 현재 상황과 맞지 않는 이전 결과만 있는 경우 200:

```json
{
  "eventId": 10,
  "status": "PENDING",
  "candidates": [],
  "withheldReason": null
}
```

PENDING은 결과 미준비를 의미한다. WITHHELD는 정보·근거 부족 등의 사유로
보류 결과를 명시적으로 저장한 상태다. 두 경우를 임의로 같은 상태로 취급하지 않는다.

## 모델과 저장 연결 지점

기존 ddl-auto=update에 따라 다음 매핑을 반영한다.

- event_guidance: 사건당 하나의 결과, event_id FK/unique, 문자열 상태,
  보류 사유(TEXT), 생성에 사용한 summary/guardianContext 스냅샷(TEXT).
- guidance_candidates: 안내 결과 FK, 후보 ID, 제목, 설명(TEXT), 표시 순서.
- guidance_candidate_sources: 후보 FK, 자료 제목, URL, 참고 구간(TEXT), 표시 순서.

EventGuidance.ready(event, candidates)는 후보가 하나 이상일 때만 생성할 수 있다.
각 후보는 제목·설명·근거 출처를 요구한다. 출처에는 제목과 HTTP(S) URL이 필요하다.
EventGuidance.withheld(event, reason)는 비어 있지 않은 보류 사유를 요구하고 후보는 비운다.
URL은 저장·반환만 하며 서버에서 접속하지 않는다. URL 형식 검증은 근거의 타당성 검증을 뜻하지 않는다.

현재 후보 생성·근거 검색·검증·결과 등록 API는 구현하지 않았다.
생성 파이프라인에서 검토된 후보와 실제 출처를 준비해 위 factory와 Repository로 저장해야 한다.
READY 여부나 보류 사유를 조회 시 추정하지 않고 저장된 결과를 사용한다.
실제 생성 파이프라인이 없으므로 기존 사건의 최초 조회는 PENDING이다.
테스트 데이터는 테스트에서만 생성하며 운영 데이터에 예시를 삽입하지 않는다.

summary 또는 guardianContext가 생성 당시와 달라지면 이전 후보/보류 사유를 숨기고 PENDING을 반환한다.
기존 결과는 조회 중 삭제·변경하지 않는다. 재생성 작업은 별도 연결이 필요하다.
생성 파이프라인은 현재 맥락의 스냅샷으로 사건의 기존 결과를 교체해야 한다.
guidance 응답의 status는 안내 준비 여부다. EventStatus와는 구분하며 GET에서 동기화하지 않는다.
프런트엔드는 안내 표시 여부를 이 응답의 status로 판단해야 한다.

## 인증 및 검증

인증과 보호자-아동 관계가 없어 안내 조회 권한 검증은 미구현이다.
도입 시 사건 조회 후 DTO 생성 전에 보호자의 아동 접근 권한을 검증한다.
현재 다른 보호자 접근 거부 테스트는 구성할 수 없다.

JUnit 5, MockMvc, H2로 READY의 중첩 후보·출처 및 순서,
WITHHELD의 빈 후보와 보류 사유, 미준비 PENDING, 사건 미존재 404,
다른 사건 결과 제외, 보호자 설명/요약 변경 후 PENDING, 데이터 불변,
근거 없는 READY 및 빈 보류 사유 거부를 검증한다.
실제 MySQL 스키마 적용이나 대응 생성 품질은 이번 검증 범위에 포함하지 않는다.

검증 결과: EventGuidanceTests 8개 포함 Java 전체 34개 테스트 통과.
전체 애플리케이션 컨텍스트 테스트도 H2 데이터소스로 실행했다.
