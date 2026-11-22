# AI 서버 (테스트용)

한 요청에 윈도우 1개를 받아 `이상 탐지 -> 운동 판별 -> 스트레스 분류`를 순서대로 실행하고, 녹음/알림 여부를 돌려준다.
테스트 데이터 전용이다. 실제 아이 데이터를 넣지 말 것.

## 1. 준비 (처음 한 번)
`models/` 폴더에 파일 3개를 넣는다. (git에는 올리지 않는다)

| 파일 | 출처 |
|---|---|
| `final_model.joblib` | 내 분류 모델 (`train_final.py`가 만든 것) |
| `population_lof.joblib` | 친구 (이상 탐지, 전체 사람 기준 모델) |
| `exercise_xgboost.joblib` | 친구 (운동 판별) |

```
pip install -r requirements.txt
uvicorn server:app --host 0.0.0.0 --port 8000      # worker는 1개로 (아이별 상태가 서버 메모리에 있음)
```
브라우저에서 `http://127.0.0.1:8000/docs` 를 열면 직접 호출해 볼 수 있다.

## 2. 구조
```
요청(child_id, window, baseline?)
  -> 1) 이상 탐지(친구, LOF): 평소와 같으면 status=normal 로 끝. 평소 윈도우는 아이별로 최대 15개까지 모아 개인 모델을 키움
  -> 2) 운동 판별(친구, XGBoost): 10초 ACC 6개로 판단. 운동이면 status=exercise 로 끝
  -> 3) 스트레스 분류(내 RF): prob_stress, record(>= 0.4), alert(>= 0.8)
```
- 최종 감지 코드(`stages/integrated_model_updated.py`)를 그대로 쓴다.
- 순서는 '이상 탐지 -> 운동 -> 분류'이다 (팀원 확인). 이상 탐지는 WESAD, 운동 모델은 PhysioNet wearable-device-dataset으로 학습됨.
- 친구 코드는 상태를 가진다. 아이마다 따로 두고(`stages/detector_store.py`), 모은 윈도우의 특징값을 `state/<child_id>.json`에 저장해서 서버를 껐다 켜도 이어간다.
  데모를 처음부터 다시 하려면 `DELETE /children/<child_id>`.
- 기준값(개인 EDA 보정): 요청에 `baseline`이 있으면 그것, 없으면 그 아이의 평소 윈도우 5개 이상의 평균(`auto(n windows)`), 그것도 없으면 학습 평균(`default`).
  자동으로 모은 윈도우가 정말 평소인지는 검증하지 않았다.
- 기준 0.4 / 0.8은 임시값이고 근거가 없다(환경변수 `STRESS_RECORD_TH`, `STRESS_ALERT_TH`로 변경). 평가 숫자는 0.5 기준이다.
- `prob_stress`는 스트레스일 확률이지 스트레스의 정도가 아니다.

## 3. 요청에 필요한 값
기본 8개(`acc_*`, `eda_*`, `hr_mean`, `hr_std`) 외에 친구 모델용 값이 있다.

| 키 | 설명 | 상태 |
|---|---|---|
| `bvp_hr` | 이상 탐지용 심박. 없으면 `hr_mean`을 같은 값으로 봄 | 같은 값인지 친구 확인 필요 |
| `bvp_pass_70_min10` | BVP 품질 통과(true/false). 없으면 false | 팀원이 확인해 줌: 유효 IBI 70% 이상, 10개 이상 (내 기준과 같음) |
| `acc_raw` | 60초 원시 3축 ACC (1920 x 3, 32Hz). 이상으로 판단될 때만 필요, 팀원 코드가 10초 특징 6개(ACC 크기의 평균, 표본 표준편차, 최댓값)를 자동 추출. 없으면 422 | 단위는 E4 원본(1/64g)이어야 함. 운동 모델 학습 데이터와 같은 단위인지 팀원 확인 필요 |
| `acc_fs` | acc_raw 샘플링 속도 (기본 32) | |
| `acc_10s_windows` | (선택) acc_raw 대신 10초 특징 6개를 직접 줄 때 | |

## 4. 엔드포인트
| 경로 | 용도 |
|---|---|
| `POST /predict` | 전체 파이프라인 (`child_id` 필수) |
| `POST /classify` | 3단계만 실행. 안드로이드 연결 확인용. 상태를 저장하지 않음 |
| `GET /children/<id>` | 모인 평소 윈도우 수와 현재 단계 |
| `DELETE /children/<id>` | 그 아이의 모은 윈도우 삭제 |
| `GET /health` | 서버 확인 |

## 5. 테스트
```
python tests/test_local.py                 # 서버 없이: 단계 전환, 저장/복원, 운동/분류 경로
python tests/test_client.py [서버주소]       # 서버를 켠 뒤: golden 10건 + 경로 + 오류
```
가상 윈도우로 연결이 맞게 동작하는지만 본다. 성능 검증이 아니다.

## 6. 안드로이드
`android/AiClient.kt` 참고. 처음 연결 확인은 `classify`로, 전체 흐름은 `predict`로.
