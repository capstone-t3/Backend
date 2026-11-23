import argparse
import json
import pickle
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from urllib import request, error

# Spring 센서 수집 API
API_URL = "http://localhost:8080/api/v1/sensor-batches"

# 다운로드한 S2.pkl 위치
DATA_PATH = (
    Path.home()
    / ".cache"
    / "kagglehub"
    / "datasets"
    / "orvile"
    / "wesad-wearable-stress-affect-detection-dataset"
    / "versions"
    / "1"
    / "WESAD"
    / "S2"
    / "S2.pkl"
)

# 데이터 불러오기
parser = argparse.ArgumentParser(description="Replay sensor batches; DB session binding is explicit and optional")
parser.add_argument("--observation-session-id", type=int)
parser.add_argument("--seconds", type=int, default=10)
args = parser.parse_args()
if args.observation_session_id is not None and args.observation_session_id <= 0:
    parser.error("observation-session-id must be positive")
if args.seconds <= 0:
    parser.error("seconds must be positive")

with DATA_PATH.open("rb") as f:
    data = pickle.load(f, encoding="latin1")

wrist = data["signal"]["wrist"]
bvp = wrist["BVP"]
acc = wrist["ACC"]
eda = wrist["EDA"]

# 실행할 때마다 새로운 세션 ID 생성
session_id = f"replay-s2-{uuid.uuid4().hex}"

# 세 신호 모두에서 꺼낼 수 있는 온전한 초 수
available_seconds = min(
    len(bvp) // 64,
    len(acc) // 32,
    len(eda) // 4,
)
replay_seconds = min(args.seconds, available_seconds)
observation_start = None
if args.observation_session_id is not None:
    base = API_URL.removesuffix("/api/v1/sensor-batches")
    with request.urlopen(f"{base}/sessions/{args.observation_session_id}", timeout=5) as response:
        observation = json.load(response)
    if observation["status"] != "OBSERVING":
        parser.error("observation session is not active")
    observation_start = datetime.fromisoformat(observation["startedAt"])

print("세션:", session_id)
print(f"첫 {replay_seconds}초 데이터를 재생합니다.")

started_at = time.monotonic()
start_offset_ms = 0 if observation_start is None else max(
    0, int((datetime.now(timezone.utc) - observation_start).total_seconds() * 1000)
)
success_count = 0

for sequence in range(replay_seconds):
    # 시작 후 1초, 2초, 3초 ... 시점에 전송
    target_time = started_at + sequence + 1
    time.sleep(max(0, target_time - time.monotonic()))

    # 이번 1초분 센서값 꺼내기
    bvp_batch = bvp[
        sequence * 64 : (sequence + 1) * 64
    ].reshape(-1).tolist()

    acc_batch = [
        {
            "x": float(row[0]),
            "y": float(row[1]),
            "z": float(row[2]),
        }
        for row in acc[sequence * 32 : (sequence + 1) * 32]
    ]

    eda_batch = eda[
        sequence * 4 : (sequence + 1) * 4
    ].reshape(-1).tolist()

    # SensorBatchRequest에 맞춘 요청 내용
    payload = {
        "subjectId": str(data["subject"]),
        "sessionId": session_id,
        "sequence": sequence,
        "startOffsetMs": start_offset_ms + sequence * 1000,
        "durationMs": 1000,
        "sentAt": datetime.now(timezone.utc).isoformat(),
        "bvp": bvp_batch,
        "acc": acc_batch,
        "eda": eda_batch,
    }
    if args.observation_session_id is not None:
        payload["observationSessionId"] = args.observation_session_id

    try:
        body = json.dumps(payload, allow_nan=False).encode("utf-8")

        http_request = request.Request(
            API_URL,
            data=body,
            headers={"Content-Type": "application/json"},
            method="POST",
        )

        with request.urlopen(http_request, timeout=5) as response:
            response_body = response.read().decode("utf-8")
            print(
                f"sequence={sequence} | "
                f"HTTP {response.status} | {response_body}"
            )

        success_count += 1

    except error.HTTPError as e:
        print(f"서버가 요청을 거절했습니다: HTTP {e.code}")
        print(e.read().decode("utf-8", errors="replace"))
        break

    except error.URLError as e:
        print("서버 연결 오류:", e.reason)
        break

    except (TimeoutError, ValueError) as e:
        print("전송 중 오류:", e)
        break

print(f"전송 종료: {success_count}/{replay_seconds}개 성공")
