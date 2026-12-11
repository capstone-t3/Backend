"""
서버가 켜진 상태에서 실행:  python tests/test_client.py [서버주소]
1) /classify : golden.json의 입력 10건 -> 확률이 기대값과 같은지 (내 분류 모델만 검사, 이상탐지/운동 단계는 건너뜀)
2) /predict  : 전체 파이프라인 경로 (평소 / 운동 / 분류 / 오류)를 가상 윈도우로 검사
※ 가상 윈도우는 '연결이 맞게 동작하는지'만 보는 용도다. 모델 성능과 무관하다.
"""
import json
import os
import sys
import urllib.error
import urllib.request

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:8000"
HERE = os.path.dirname(__file__)
CALM10 = [dict(acc_mean=63.5, acc_std=0.5, acc_max=66.0)] * 6
RUN10 = [dict(acc_mean=70.0, acc_std=25.0, acc_max=250.0)] * 6
ok = True


def call(method, path, body=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method, headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status, json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8") or "{}")


def check(name, cond, extra=""):
    global ok
    ok = ok and cond
    print(("통과" if cond else "실패"), "-", name, extra)


def win(i=0, **kw):
    w = dict(acc_mean=63.4, acc_std=1.0, acc_max=75.0, eda_mean=1.0 + 0.01 * (i % 5), eda_std=0.03, eda_slope=0.0,
             hr_mean=80.0, hr_std=8.0, bvp_hr=80.0, bvp_pass_70_min10=True, acc_10s_windows=CALM10)
    w.update(kw)
    return w


def main():
    print("health:", call("GET", "/health")[1])
    cases = json.load(open(os.path.join(HERE, "golden.json"), encoding="utf-8"))
    worst, bad = 0.0, 0
    for c in cases:
        _, out = call("POST", "/classify", {"window": c["window"], "baseline": c["baseline"]})
        p = c["expected"]["prob_stress"]
        worst = max(worst, abs(out["prob_stress"] - p))
        if out["used_hr"] != c["expected"]["used_hr"] or out["record"] != (p >= 0.4) or out["alert"] != (p >= 0.8):
            bad += 1
    check(f"/classify golden {len(cases)}건", worst < 1e-6 and bad == 0, f"(최대 확률 차이 {worst:.2e}, 불일치 {bad}건)")

    cid = "client_test"
    call("DELETE", f"/children/{cid}")
    stress = win(eda_mean=12.0, eda_std=0.8, acc_std=0.3, acc_max=66.0)
    code, r = call("POST", "/predict", {"child_id": cid, "window": win(0)})
    check("평소 윈도우 -> normal", code == 200 and r["status"] == "normal" and not r["record"], f"({r.get('status')})")
    code, r = call("POST", "/predict", {"child_id": cid, "window": win(acc_mean=70.0, acc_std=25.0, acc_max=250.0, acc_10s_windows=RUN10)})
    check("운동 윈도우 -> exercise", code == 200 and r["status"] == "exercise" and r["prob_stress"] is None, f"({r.get('status')})")
    code, r = call("POST", "/predict", {"child_id": cid, "window": stress})
    check("이상 윈도우 -> classified", code == 200 and r["status"] == "classified", f"(확률 {r.get('prob_stress')}, 기준값 {r.get('baseline_source')})")
    if r.get("status") == "classified":
        p = r["prob_stress"]
        check("record/alert가 기준과 일치", r["record"] == (p >= 0.4) and r["alert"] == (p >= 0.8))
    code, r = call("POST", "/predict", {"child_id": cid, "window": dict(stress, acc_10s_windows=None)})
    check("이상인데 10초 ACC 없음 -> 422", code == 422)
    import random
    random.seed(1)
    calm_raw = [[random.gauss(0, 0.3), random.gauss(0, 0.3), 63.5 + random.gauss(0, 0.3)] for _ in range(1920)]
    import math
    run_raw = [[135 + 115 * math.sin(2 * math.pi * 2 * i / 32), 0.0, 0.0] for i in range(1920)]
    code, r = call("POST", "/predict", {"child_id": cid, "window": dict(stress, acc_10s_windows=None, acc_raw=calm_raw)})
    check("acc_raw(조용한 신호) -> classified", code == 200 and r["status"] == "classified", f"({r.get('status')})")
    code, r = call("POST", "/predict", {"child_id": cid, "window": win(acc_mean=70.0, acc_std=25.0, acc_max=250.0, acc_10s_windows=None, acc_raw=run_raw)})
    check("acc_raw(크게 흔들리는 신호) -> exercise", code == 200 and r["status"] == "exercise", f"({r.get('status')})")
    code, r = call("POST", "/predict", {"child_id": cid, "window": dict(stress, acc_10s_windows=None, acc_raw=calm_raw[:100])})
    check("acc_raw 크기 틀림 -> 422", code == 422)
    code, r = call("POST", "/predict", {"child_id": cid, "window": {"acc_mean": 0.1}})
    check("필수 값 누락 -> 422", code == 422)
    code, r = call("POST", "/predict", {"child_id": "../bad", "window": win(0)})
    check("잘못된 child_id -> 422", code == 422)
    code, r = call("GET", f"/children/{cid}")
    check("아이 상태 조회", code == 200 and r["normal_count"] >= 1, f"({r})")
    call("DELETE", f"/children/{cid}")
    print("\n모두 통과" if ok else "\n확인 필요")


if __name__ == "__main__":
    main()
