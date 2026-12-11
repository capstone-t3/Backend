# Capstone Backend

웨어러블 센서 데이터로 관찰 사건을 감지하고, 사건 녹음을 분석해 보호자 대응 가이드를 제공하는 백엔드입니다.

## 주요 기능

- **센서 기반 사건 감지** — 워치에서 수집한 센서 데이터를 Redis Streams에 저장하고, Python 워커가 감지 모델을 호출합니다. 감지 조건을 충족하면 사건과 녹음 요청을 등록합니다.
- **사건 녹음 분석** — 업로드된 녹음에서 YAMNet으로 환경음을 분석하고 Whisper로 발화를 전사해 당시 상황을 정리합니다.
- **보호자 대응 가이드** — ChromaDB에서 사건과 관련된 자료를 검색하고, 검색 근거를 바탕으로 대응 가이드를 생성합니다.

## 기술 스택

| 영역 | 기술 |
| --- | --- |
| 백엔드 | Java 17, Spring Boot 4.1.1, Spring Data JPA |
| 데이터 저장 및 처리 | MySQL, Redis Streams |
| 센서 감지 | Python, FastAPI, scikit-learn, XGBoost |
| 오디오 분석 | TensorFlow, YAMNet, Whisper, FFmpeg |
| 대응 가이드 생성 | OpenAI API, ChromaDB, Sentence Transformers |
| 빌드 | Gradle |

## 서버 검증

- 센서 데이터를 서버에 전송해 모델 감지와 사건 자동 생성까지 확인했습니다.
- 사건 녹음을 서버에 업로드해 오디오 분석, 상황 분석, 보호자 가이드 생성까지 확인했습니다.
