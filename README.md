# Capstone Backend

웨어러블 센서 데이터를 수집해 관찰이 필요한 사건을 자동으로 등록하고, 사건 녹음을 분석해 보호자가 상황을 확인하고 대응 가이드를 참고할 수 있도록 지원하는 백엔드입니다.

## 주요 흐름

1. 워치에서 수집한 센서 데이터를 Spring Boot API로 전송합니다.
2. Python 워커가 Redis Streams의 데이터를 읽고 FastAPI 감지 서버에 판정을 요청합니다.
3. 감지 조건을 충족하면 Spring Boot에 사건과 녹음 요청을 등록합니다.
4. 사건 녹음이 업로드되면 환경음 분석과 음성 전사를 바탕으로 상황을 분석하고 보호자 가이드를 생성합니다.

## 구성

| 경로 | 역할 |
| --- | --- |
| `src/` | Spring Boot API 및 관찰 세션·사건 관리 |
| `ai_service/` | FastAPI 기반 센서 감지 모델 서버 |
| `replay/` | Redis 센서 워커 및 WESAD 재생 도구 |
| `audio-analysis/`, `stt/` | 환경음 분석, 음성 전사 및 상황 분석 |
| `rag-service/` | 근거 검색 및 보호자 가이드 생성 |
| `wear-recorder/` | 워치·폰 연동 및 녹음 업로드 |

## 실행

1. Redis를 실행합니다.
2. 저장소 루트에서 `.\gradlew.bat bootRun`으로 Spring Boot 서버를 실행합니다.
3. 모델 파일을 준비하고 FastAPI 감지 서버와 센서 워커를 실행합니다. [센서 감지 연동 가이드](docs/ai-service-connection.md)
4. 녹음 분석과 가이드 생성에 필요한 실행 환경을 설정합니다. [STT·LLM 파이프라인](docs/stt-llm-pipeline.md) · [가이드 생성 API](docs/guidance-generation-api.md)

## 서버 검증

서버에 연결해 센서 데이터 전송부터 사건 자동 생성까지 확인했습니다. 사건 녹음을 업로드한 뒤 오디오 분석과 보호자 가이드 생성까지 정상 동작하는 것을 확인했습니다.
