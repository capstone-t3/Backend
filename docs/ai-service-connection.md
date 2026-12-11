# 제공된 AI 모델 실행 검증과 백엔드 연결

## 현재 전체 흐름 실행

워치 또는 WESAD 재생기가 관찰 세션에 연결된 센서 배치를 Spring에 전송하면
Redis 워커가 연속된 1초 배치 60개를 모아 FastAPI의 `/predict`를 호출한다.
FastAPI는 `integrated_model_updated.py`의 이상·운동 판단과 기존 스트레스 분류를 실행한다.
선택한 플래그가 참이면 워커가 Spring에 사건과 녹음 확보 요청을 등록한다.
스마트폰 시연 앱은 관찰 화면에서 요청을 조회하고 워치 녹음을 확보한다.
업로드 이후 상황 판단은 기존 YAMNet·STT 및 보호자 확인 흐름을 사용한다.

Spring과 Redis를 먼저 실행한다. 다음 두 명령은 프로젝트 루트에서 별도 터미널로 실행한다.
Python 환경에 `ai_service/requirements.txt`와 `replay/requirements.txt`를 설치하고
`ai_service/models/`에 기존 모델 파일 세 개를 둔다.

```powershell
python -m uvicorn --app-dir ai_service server:app --host 127.0.0.1 --port 8000 --workers 1
python replay/model_worker.py --redis-url redis://localhost:6379/0 --backend-url http://127.0.0.1:8080 --ai-url http://127.0.0.1:8000 --model-version integrated-updated-v1 --event-policy alert
```

워치 대신 센서 구간을 재생하려면 활성 관찰 세션 ID를 사용해
`python replay/replay.py --observation-session-id <ID> --seconds 60`을 실행한다.
녹음 요청은 모델 플래그를 통과한 윈도우에서 생성되며, 실제 녹음 확보에는 페어링된 워치와 스마트폰 시연 앱이 필요하다.

- 같은 관찰·센서 스트림에서 점수 0.8 이상인 60초 윈도우가 두 개 연속일 때만 사건을 만든다.
  관찰 시작 후 180초가 되기 전에는 사건을 만들지 않는다. 보류 기간의 윈도우는 연속 조건을 계산할 때 사용한다.
  점수가 낮아지거나 배치가 끊기기 전까지 같은 연속 구간에서 사건은 한 번만 생성한다.
  `record`는 사건 생성에 사용하지 않으며 워치 녹음 버퍼는 관찰 동안 계속 유지한다.
- 사건의 기준 시각은 관찰 세션 기준 60초 윈도우 끝이다. 배치가 끊기면 다음 연속 구간에서 다시 모은다.
- Redis 워커는 하나만 실행한다. 재시작 시 Redis에 보존된 배치에서 윈도우를 재구성한다. 모델의 `request_id`와 Spring의 `resultId`가 재처리 중 기준선 중복 갱신과 사건 중복 생성을 막는다.
- ACC는 원시 단위의 3축 크기를 사용하고, ACC·EDA 표준편차는 표본 기준, EDA 기울기는 초 기준으로 계산한다. BVP는 SciPy 대역 통과 필터와 피크 간격을 사용한다. 유효 IBI가 70% 이상이고 10개 이상일 때만 HR을 전달한다. 학습 당시 특징 추출 원본이 없어 전처리 일치 여부는 확인이 필요하다.

아래는 이전 연결 검증 기록이다. 현재 실행 진입점은 위의 `replay/model_worker.py`다.

## 현재 완료 범위와 보류 지점

완료:
- 제공된 3개 모델 파일을 사용해 scikit-learn 1.9.1 환경 실행 확인.
- 제공된 로컬 검사 16개와 실제 FastAPI HTTP 검사 12개 통과.
- replay/model_windows.py: 연속된 1초 센서 배치 60개를 원시 60초 윈도우로 묶음.
- ai_service/backend_bridge.py: 이미 계산된 특징을 /predict에 보내고 선택한 조건의 결과를 Spring 사건 API로 전달.
- 모델 호출 결과·사건 전송 상태를 SQLite로 저장해 같은 윈도우의 무분별한 재추론 방지.

아직 완료 아님:
- 원시 BVP/EDA/ACC → 학습과 같은 60초 특징 추출.
- 위 조립기·특징 추출기·연결부를 Redis 소비 루프로 실행하는 자동 워커.
- record와 alert 중 사건 생성 기준 확정.
- 배포 서버의 새 감지 결과 API 배포 및 실제 Spring·Redis·워치 전체 시험.

따라서 아래 코드는 계산 완료된 특징의 연결부이며 원시 신호 자동 분석 완료로 표시하지 않는다.

## 모델 서버 실행

전달된 .venv는 다른 PC의 Python 경로를 참조해 실행되지 않았다. 현재 PC의 Python으로 경로를 복구하고
원본 requirements.txt를 설치했으며 scikit-learn==1.9.1을 확인했다.
가상환경은 배포 시 해당 서버에서 새로 만드는 것이 좋다. 모델·기존 state는 삭제하지 않았다.

```powershell
cd ai_service
.\.venv\Scripts\python.exe -m uvicorn server:app --host 0.0.0.0 --port 8000 --workers 1
```

models/final_model.joblib, population_lof.joblib, exercise_xgboost.joblib가 필요하다.
모델 경로는 기존 STRESS_MODEL, DETECTOR_MODEL_DIR로 지정할 수 있다.
DETECTOR_STATE_DIR는 재배포 시 보존되는 경로/볼륨이어야 한다. 기존 상태를 새 경로로 바꾸면 자동 이전되지 않는다.
시작·종료 때 아이 상태를 자동 초기화하거나 DELETE /children/{id}를 호출하지 않는다.
팀원의 기존 이상 탐지·운동·RF 분류와 임계값을 변경하지 않았다.

## 시간·피처 계약

원시 조립기는 BVP 3840개, ACC 1920x3, EDA 240개를 모으며 변환·정규화·리샘플링하지 않는다.
불연속 구간은 버리고 새로 시작한다. 중복 배치는 합치지 않으며 세션 바인딩 변경을 거부한다.
5분 미만 녹음 정책과 모델의 60초 윈도우 길이는 별개다.
기존 워치 데이터 6분은 60초 윈도우 최대 6개다. S2 예시 33개 윈도우 전체와 같다고 가정하지 않는다.

특징 추출 원본에서 확인할 항목:
- ACC/EDA 60초 표준편차의 ddof.
- EDA 회귀 x축이 샘플 번호인지 실제 초인지.
- NeuroKit2 버전·PPG 전처리/피크 검출 함수와 옵션, IBI 이상값 제거 순서.
- 유효 IBI 비율의 분모와 심박 대표값 계산 방식.

유효 박동 70% 이상·10개 이상 기준은 임의로 바꾸지 않는다.
품질 미달은 hr_mean/hr_std/bvp_hr=null, bvp_pass_70_min10=false로 전달한다.
acc_raw는 항상 1920x3과 acc_fs=32를 요구한다. 부족한 HR을 임의의 값으로 채우지 않는다.
모델이 받는 입력은 계산 완료된 특징이며 원시 EDA/BVP를 /predict로 직접 보내지 않는다.

## 연결부 입력

--input 파일은 다음 필드의 JSON 객체 한 개다:
- observationSessionId: 실제 DB 관찰 세션 ID
- sensorSessionId: 현재 재생 스트림 ID
- subjectId: S2 등 WESAD 피험자 ID
- windowStartOffsetMs/windowEndOffsetMs: 관찰 세션 기준이며 차이는 정확히 60000ms
- window: 팀원이 계산한 완전한 /predict window 객체

replay_S2.json의 items[].window만으로는 관찰 세션·스트림·시간 바인딩이 없으므로 직접 사건을 만들 수 없다.
각 윈도우와 실제 수신한 센서 시간 구간을 맞춰 위 봉투에 넣어야 한다.
child_id는 Spring GET /sessions/{id}의 실제 childId에서 child_{ID}로 만든다. S2를 아동 ID로 사용하지 않는다.
이 child_id는 관찰 세션이 바뀌어도 같은 아동이면 유지해 개인 상태를 연결한다.

```powershell
# 프로젝트 루트. 주소·모델 버전·정책은 실제 구성으로 지정한다.
.\ai_service\.venv\Scripts\python.exe ai_service/backend_bridge.py `
  --backend-url http://127.0.0.1:8080 --ai-url http://127.0.0.1:8000 `
  --model-version final-model-20261116 --event-policy alert --check-only
```

실제 처리는 --check-only 대신 --input C:/path/to/bound_window.json을 지정한다.
예시 event-policy=alert는 사용 방법을 보여주는 값이지 합의된 기본 정책이 아니다.
정책 인수는 필수이며 사용자 선택 전 자동 추정·기본 실행하지 않는다.

- alert 정책: alert=true일 때만 사건 생성. record=true만 있으면 AI 결과를 보존.
- record 정책: record=true일 때부터 사건 생성. alert 플래그는 원본 결과로 별도 보존.
- 두 경우 모두 워치 녹음은 관찰 중 계속 진행하므로 record 플래그로 녹음을 새로 켜지 않는다.

모델 응답에 윈도우 내부의 발현 시각이 없으므로 사건 detectedOffsetMs는 윈도우 끝을 사용한다.
이는 분석 윈도우의 판단 시점이며 실제 스트레스가 정확히 그때 시작됐다는 뜻이 아니다.
확률 점수·record·alert는 원본 모델 값을 보존하고 임계값을 연결부에서 다시 계산하지 않는다.
실제 코드의 임계값 필드는 record_threshold/alert_threshold이며 설명 예시의 thresholds 객체와 다를 수 있다.
연결부는 record/alert를 직접 사용하므로 이 표현 차이를 이유로 값을 만들어 채우지 않는다.

## 재시도·상태

기본 연결부 저널: ai_service/state/bridge/windows.sqlite3.
AI_BRIDGE_STATE_DIR 또는 --journal로 영속 경로를 지정한다. 모델 state와 함께 보존해야 한다.
저널에는 입력 해시, 단계, AI 응답과 사건 응답을 저장하며 원시 ACC·음성 원문을 저장하지 않는다.

- 같은 세션·스트림·시간·모델 버전의 윈도우는 동일한 결과 ID를 사용한다.
- 동일 윈도우의 특징이나 사건 정책이 바뀌면 충돌로 중단한다.
- 모델 응답 저장 후 Spring 전송만 실패하면 모델을 재호출하지 않고 저장된 결과로 Spring 전송만 다시 시도한다.
- AI 호출 중 통신 오류·프로세스 중단은 개인 상태 변경 여부가 불명확하다. UNKNOWN/PREDICTING으로 남기고 자동 재추론하지 않는다.
- 여기의 UNKNOWN은 연결부 처리 단계이며 정상 상태나 피드백 효과 UNKNOWN이 아니다.
- 기존 AI /predict에는 요청 ID 멱등성이 없으므로 무조건 재호출하는 방식으로 복구하지 않는다.

저널의 불명확한 결과는 운영자가 AI 상태와 기록을 확인해야 한다. 모델 상태/저널 자동 삭제로 덮어 숨기지 않는다.
리다이렉트는 따르지 않으며 외부 응답 원문·아이별 피처를 오류 로그에 출력하지 않는다.

## 검증 명령과 범위

```powershell
cd ai_service
.\.venv\Scripts\python.exe -m unittest discover -s tests -p test_backend_bridge.py
.\.venv\Scripts\python.exe tests/smoke_bridge_http.py
```

원시 조립기: 프로젝트 루트 replay 폴더에서 기존 Python으로 python -m unittest test_model_windows.
연결부 단위 테스트 10개와 조립기 5개 통과.
실제 모델 HTTP 검증은 임시 아이 상태와 시험용 Spring 응답 서버를 사용한다.
모델 점수·결정 경로를 실제로 계산했지만 임상 성능이나 배포 서버 연결 검증은 아니다.
요약은 ai_service/outputs/bridge-http-smoke.json에 저장한다. 기존 ai_service/state/는 시험에 사용하지 않는다.

2026-11-16 조회한 http://15.164.149.159:8080/v3/api-docs에는 /api/v1/stress-detections가 없었다.
--check-only는 이 배포 누락을 감지하고 추론 전에 중단한다. 최신 Spring 배포가 먼저 필요하다.
