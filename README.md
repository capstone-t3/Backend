# Capstone 백엔드

- `src/`는 Spring Boot API 서버입니다.
- `ai_service/`는 센서 감지 모델을 제공하는 FastAPI 서버입니다. `replay/model_worker.py`가 Redis 센서 데이터를 읽고 감지 서버를 호출한 뒤 결과를 Spring에 전달합니다. [센서 감지 연동](docs/ai-service-connection.md)
- `audio-analysis/`, `stt/`, `rag-service/`는 사건 오디오 분석, 음성 전사와 상황 분석, 보호자 가이드 생성에 사용됩니다.
- `wear-recorder/`는 워치·폰 연동 및 시연용 별도 Gradle 프로젝트입니다. [워치 연동](wear-recorder/README.md)

## Run and test

- Start Spring with `.\gradlew.bat bootRun` and start Redis before running the sensor worker. Follow the [sensor detection setup](docs/ai-service-connection.md) for model files and worker options.
- Run the Spring tests with `.\gradlew.bat test`.
- Run the sensor worker tests with `python -m unittest discover -s replay -p 'test_model*.py'`.
