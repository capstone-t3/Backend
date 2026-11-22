"""
서버 없이 파이프라인을 직접 검사한다:  python tests/test_local.py
(임시 폴더에 아이 상태를 저장하므로 실제 state/ 는 건드리지 않는다.)
확인하는 것: 평소 윈도우가 쌓이며 모델 단계가 바뀌는지 / 저장 후 복원하면 같은 판단이 나오는지 / 운동, 분류 경로 / 10초 ACC 누락 오류
※ 입력은 직접 만든 가상 윈도우다. 모델이 잘 맞히는지가 아니라 '연결이 맞게 동작하는지'만 본다.
"""
import os
import sys
import tempfile

TMP = tempfile.mkdtemp(prefix="ai_state_")
os.environ["DETECTOR_STATE_DIR"] = TMP
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import pipeline  # noqa: E402
from stages.detector_store import DetectorStore  # noqa: E402

CALM10 = [dict(acc_mean=63.5, acc_std=0.5, acc_max=66.0)] * 6
RUN10 = [dict(acc_mean=70.0, acc_std=25.0, acc_max=250.0)] * 6


def win(i=0, **kw):
    w = dict(acc_mean=63.4, acc_std=1.0, acc_max=75.0, eda_mean=1.0 + 0.01 * (i % 5), eda_std=0.03, eda_slope=0.0,
             hr_mean=80.0, hr_std=8.0, bvp_hr=80.0, bvp_pass_70_min10=True, acc_10s_windows=CALM10)
    w.update(kw)
    return w


STRESSY = win(eda_mean=12.0, eda_std=0.8, acc_std=0.3, acc_max=66.0)       # EDA만 크게 튀는 윈도우 (이상으로 판단되길 기대)
RUNNING = win(acc_mean=70.0, acc_std=25.0, acc_max=250.0, acc_10s_windows=RUN10)
ok = True


def check(name, cond, extra=""):
    global ok
    ok = ok and cond
    print(("통과" if cond else "실패"), "-", name, extra)


# 1) 평소 윈도우가 쌓이며 단계가 바뀐다
stages, n = [], 0
for i in range(80):
    r = pipeline.process("c1", win(i))
    if r["status"] == "normal":
        n = r["stages"]["anomaly"]["normal_count"]
        stages.append(r["stages"]["anomaly"]["active_model"])
    if n >= 15 and i > 20:
        break
check("평소 윈도우가 15개까지 모임", n == 15, f"(모인 개수 {n})")
check("단계가 Population -> Combined 순으로 바뀜", "Population" in stages and "Combined" in stages)
r = pipeline.process("c1", win(99))
check("15개 이후 Personal QualitySwitch 사용", r["stages"]["anomaly"]["active_model"] == "Personal QualitySwitch",
      f"({r['stages']['anomaly']['active_model']})")

# 2) 저장 -> 복원하면 같은 판단
store2 = DetectorStore(state_dir=TMP)
d1, d2 = pipeline.store.get("c1"), store2.get("c1")
check("복원 후 모은 윈도우 개수 같음", len(d1.normal_candidates) == len(d2.normal_candidates))
b = pipeline._to_b_window(STRESSY)
a1, a2 = d1.predict(dict(b)), d2.predict(dict(b))
check("복원 후 같은 이상 점수", abs(a1["anomaly_score"] - a2["anomaly_score"]) < 1e-9 and a1["active_model"] == a2["active_model"],
      f"({a1['anomaly_score']:.4f} / {a2['anomaly_score']:.4f})")

# 3) 경로: 분류 / 운동 / 오류
r = pipeline.process("c2", STRESSY)
check("이상 + 운동 아님 -> classified", r["status"] == "classified" and r["prob_stress"] is not None, f"(확률 {r.get('prob_stress')})")
check("record/alert가 기준과 일치", r["record"] == (r["prob_stress"] >= pipeline.RECORD_TH) and r["alert"] == (r["prob_stress"] >= pipeline.ALERT_TH))
check("평소 윈도우 5개 미만이면 기준값은 default", r["baseline_source"] == "default")
r = pipeline.process("c2", RUNNING)
check("이상 + 운동 -> exercise (분류 안 함)", r["status"] == "exercise" and r["prob_stress"] is None and not r["record"])
try:
    pipeline.process("c2", win(acc_10s_windows=None, eda_mean=12.0, eda_std=0.8, acc_std=0.3, acc_max=66.0))
    check("이상인데 10초 ACC 없으면 오류", False)
except ValueError:
    check("이상인데 10초 ACC 없으면 오류", True)

# 4) 평소 윈도우 5개 이상이면 자동 기준값
r = pipeline.process("c1", STRESSY)
check("평소 윈도우가 쌓인 아이는 자동 기준값 사용", r["status"] != "classified" or r["baseline_source"].startswith("auto"), f"({r.get('baseline_source')})")
# 5) 심박 품질 미달이면 분류기가 심박을 쓰지 않음
r = pipeline.process("c3", win(eda_mean=12.0, eda_std=0.8, acc_std=0.3, acc_max=66.0, bvp_pass_70_min10=False))
check("품질 미달이면 심박 모델 미사용", r["status"] == "classified" and r["used_hr"] is False)

# 6) 원시 ACC(acc_raw, 1920x3)로 운동 판별 (팀원 코드가 10초 특징 6개를 자동 추출)
import numpy as np  # noqa: E402
_rng = np.random.default_rng(1)
CALM_RAW = np.stack([_rng.normal(0, 0.3, 1920), _rng.normal(0, 0.3, 1920), 63.5 + _rng.normal(0, 0.3, 1920)], 1).tolist()
_mag = 135 + 115 * np.sin(2 * np.pi * 2 * np.arange(1920) / 32)
RUN_RAW = np.stack([_mag, np.zeros(1920), np.zeros(1920)], 1).tolist()
r = pipeline.process("c4", win(eda_mean=12.0, eda_std=0.8, acc_std=0.3, acc_max=66.0, acc_10s_windows=None, acc_raw=CALM_RAW))
check("acc_raw(조용한 신호) -> classified", r["status"] == "classified", f"(운동 투표 {r['stages']['exercise']['votes']}/6)")
r = pipeline.process("c4", win(acc_mean=70.0, acc_std=25.0, acc_max=250.0, acc_10s_windows=None, acc_raw=RUN_RAW))
check("acc_raw(크게 흔들리는 신호) -> exercise", r["status"] == "exercise", f"(운동 투표 {r['stages']['exercise']['votes']}/6)")
try:
    pipeline.process("c4", win(eda_mean=12.0, eda_std=0.8, acc_std=0.3, acc_max=66.0, acc_10s_windows=None, acc_raw=CALM_RAW[:100]))
    check("acc_raw 크기가 틀리면 오류", False)
except ValueError:
    check("acc_raw 크기가 틀리면 오류", True)
r = pipeline.process("c5", win(0, acc_10s_windows=None, acc_raw=CALM_RAW))
d5 = pipeline.store.get("c5")
check("평소 윈도우에는 원시 ACC를 남기지 않음", r["status"] == "normal" and "acc_raw" not in d5.normal_candidates[-1])
first = pipeline.process("dedupe", win(), request_id="window-1")
pipeline.store.evict("dedupe")
second = pipeline.process("dedupe", win(), request_id="window-1")
check("상태 복원 후 재전송은 동일 응답이며 기준선을 중복 갱신하지 않음",
      first == second and pipeline.store.info("dedupe")["normal_count"] == 1)
try:
    pipeline.process("dedupe", win(1), request_id="window-1")
    check("다른 입력의 요청 ID 재사용 거부", False)
except ValueError:
    check("다른 입력의 요청 ID 재사용 거부", True)

print("\n모두 통과" if ok else "\n확인 필요")
sys.exit(0 if ok else 1)
