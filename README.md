# Capstone Backend

웨어러블 센서 데이터를 분석해 관찰 사건을 등록하고, 사건 녹음에서 추출한 정보를 보호자 대응 가이드에 활용하는 백엔드입니다.

## 서비스 흐름

1. 워치에서 수집한 센서 배치를 Spring API가 받아 Redis Streams에 기록합니다.
2. Python 워커가 배치를 모아 FastAPI 감지 서버를 호출합니다. 감지 조건을 충족하면 결과를 Spring에 전달해 사건과 녹음 요청을 등록합니다.
3. 녹음이 업로드되면 YAMNet으로 환경음을 분석하고 Whisper로 발화를 전사해 당시 상황을 정리합니다.
4. 보호자 가이드를 생성할 때 ChromaDB에서 관련 자료를 검색하고, 검색 근거를 OpenAI 모델에 전달합니다.

## 기술 스택

| 영역 | 기술 | 용도 |
| --- | --- | --- |
| API 서버 | Java 17, Spring Boot 4.1.1, Spring MVC | 관찰 세션·사건 API와 분석 작업 연동 |
| 데이터베이스 | Spring Data JPA, MySQL | 아동, 관찰 세션, 사건, 분석 결과 및 가이드 저장 |
| 센서 데이터 수집 | Spring Data Redis, Redis Streams | 센서 배치 기록 및 Python 워커로 전달 |
| 센서 모델 | Python, FastAPI, Uvicorn, scikit-learn 1.9.1, XGBoost | 센서 데이터 분석 및 감지 결과 반환 |
| 오디오 분석 | TensorFlow, TensorFlow Hub, YAMNet, Whisper, FFmpeg | 환경음 분류, 음성 전사 및 오디오 디코딩 |
| 보호자 가이드 | OpenAI API, ChromaDB, Sentence Transformers | 관련 근거 검색 및 대응 가이드 생성 |
| 알림 | Firebase Admin SDK 9.11.0 | FCM 알림 발송 |
| API 문서 및 상태 확인 | Springdoc OpenAPI 3.1.1, Swagger UI, Spring Boot Actuator | API 탐색과 서버 상태 확인 |
| 빌드 및 테스트 | Gradle Wrapper 9.7.1, JUnit Platform, H2, Python unittest | 빌드 및 자동 검증 |

## 저장소 구조

| 경로 | 역할 |
| --- | --- |
| `src/main/java/` | Spring API, 비즈니스 로직, 데이터 저장 |
| `src/test/java/` | Spring API 및 서비스 테스트 |
| `ai_service/` | FastAPI 센서 감지 서버 |
| `replay/` | Redis 모델 워커, WESAD 재생 도구 및 테스트 |
| `audio-analysis/` | YAMNet 환경음 분석 |
| `stt/` | 음성 전사, 상황 분석 및 피드백 처리 |
| `rag-service/` | 근거 인덱스, 검색 및 보호자 가이드 생성 |
| `wear-recorder/` | 워치·폰 연동용 별도 Gradle 프로젝트 |

## 실행 방법

### 1. Spring API

Java 17, MySQL, Redis를 준비합니다. 기본 설정은 MySQL의 `localhost:3306/capstone`과 Redis의 `localhost:6379`을 사용합니다. MySQL에 `capstone` 데이터베이스를 만든 뒤 PowerShell에서 실행합니다.

```powershell
$env:DB_USERNAME = 'your-db-user'
$env:DB_PASSWORD = 'your-db-password'
.\gradlew.bat bootRun
```

MySQL이나 Redis를 다른 주소에서 실행하는 경우 `SPRING_DATASOURCE_URL`, `SPRING_DATA_REDIS_HOST`, `SPRING_DATA_REDIS_PORT`를 설정합니다.

- [Swagger UI](http://localhost:8080/swagger-ui/index.html)
- [서버 상태 확인](http://localhost:8080/actuator/health)

### 2. 센서 감지 서버와 모델 워커

`ai_service/requirements.txt`와 `replay/requirements.txt`의 의존성을 설치하고, 제공받은 모델 파일을 `ai_service/models/`에 둡니다. Spring과 Redis를 시작한 뒤 프로젝트 루트에서 아래 명령을 각각 실행합니다.

```powershell
python -m uvicorn --app-dir ai_service server:app --host 127.0.0.1 --port 8000 --workers 1
```

```powershell
python replay/model_worker.py --redis-url redis://localhost:6379/0 --backend-url http://127.0.0.1:8080 --ai-url http://127.0.0.1:8000 --model-version integrated-updated-v1 --event-policy alert
```

[모델 파일 준비, 워커 옵션 및 WESAD 재생 안내](docs/ai-service-connection.md)

### 3. 녹음 분석과 보호자 가이드

- OpenAI 기능을 사용하려면 서버 실행 환경에 `OPENAI_API_KEY`를 설정합니다.
- 환경음 분석, STT, RAG의 Python 의존성은 각 디렉터리의 `requirements.txt`를 따릅니다. 별도 가상환경을 사용하면 `YAMNET_PYTHON`, `OPENAI_PYTHON`, `RAG_PYTHON`으로 실행 파일 경로를 지정할 수 있습니다.
- `AUDIO_STORAGE_DIRECTORY`로 녹음 저장 경로를 지정할 수 있습니다.
- 가이드 검색은 기본적으로 `rag-service/chroma_db/`를 읽습니다. 다른 인덱스를 사용할 때는 `WHO_CST_DB_PATH`를 지정합니다.

[환경음 분석](docs/environmental-audio-api.md) · [음성 전사와 상황 분석](docs/stt-llm-pipeline.md) · [가이드 생성](docs/guidance-generation-api.md)

## 주요 API

| 기능 | 메서드 및 경로 |
| --- | --- |
| 관찰 세션 시작 | `POST /children/{childId}/sessions` |
| 센서 배치 등록 | `POST /api/v1/sensor-batches` |
| 감지 결과 등록 | `POST /api/v1/stress-detections` |
| 사건 상세 조회 | `GET /events/{eventId}` |
| 사건 녹음 업로드 | `POST /events/{eventId}/audio/recordings` |
| 보호자 가이드 생성 요청 | `POST /events/{eventId}/guidance` |

## 검증

### 서버 연동 확인

- 서버에서 센서 데이터를 전송해 모델 감지와 사건 자동 생성까지 정상 동작을 확인했습니다.
- 사건 녹음을 서버에 업로드한 뒤 오디오 분석, 상황 분석, 보호자 가이드 생성까지 정상 동작을 확인했습니다.

### 자동 테스트 실행

```powershell
.\gradlew.bat test
python -m unittest discover -s replay -p "test_model*.py"
```
