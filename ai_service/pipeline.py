"""
세 단계 파이프라인 (친구 통합 모델의 순서를 그대로 따른다)

  1) 이상 탐지(LOF) -> 평소와 같으면 여기서 끝 (status=normal). 평소 윈도우는 아이별로 모아서 개인 모델을 키운다.
  2) 운동 판별(XGBoost, 10초 ACC 6개) -> 운동이면 끝 (status=exercise)
  3) 스트레스 분류(내 RF)            -> status=classified, record/alert 판단

※ 이전에 '운동 -> 이상 탐지 -> 분류'라고 생각했지만, 친구 코드는 '이상 탐지 -> 운동 -> 분류' 순서다(운동 판별은 이상으로 나온 윈도우에만 실행).
   팀에서 이 순서가 맞는지 확인할 것.

평소 기준(개인 EDA 보정에 쓰는 baseline)
  요청에 baseline이 있으면 그것을 쓰고, 없으면 이 아이의 '평소로 판단된 윈도우'(최대 15개) 평균을 쓴다(5개 이상일 때).
  그것도 없으면 학습 평균(default)이고 baseline_source="default"로 표시한다.
  ※ 자동으로 모은 윈도우가 정말 평소인지는 검증하지 않았다. 처음 몇 분에 스트레스였다면 기준이 오염될 수 있다.

판단 기준 (환경변수로 바꿀 수 있음, 값은 임시값이고 근거가 없다)
  STRESS_RECORD_TH (기본 0.4): 스트레스 확률이 이 값 이상이면 record=True  -> 앱이 녹음을 시작하는 신호
  STRESS_ALERT_TH  (기본 0.8): 스트레스 확률이 이 값 이상이면 alert=True   -> 보호자 알림
※ 평가 숫자(BalAcc 0.861 등)는 기준 0.5에서 잰 것이라 기준을 바꾸면 달라진다.
※ prob_stress는 '스트레스일 확률'이지 스트레스의 세기(정도)가 아니다.
"""
import math
import os

from stages import integrated_model_updated as im
from stages.detector_store import DetectorStore
from stages.stress import StressModel, make_baseline

HERE = os.path.dirname(os.path.abspath(__file__))
MODEL_PATH = os.environ.get("STRESS_MODEL", os.path.join(HERE, "models", "final_model.joblib"))
RECORD_TH = float(os.environ.get("STRESS_RECORD_TH", 0.4))
ALERT_TH = float(os.environ.get("STRESS_ALERT_TH", 0.8))
MIN_BASELINE_WINDOWS = int(os.environ.get("MIN_BASELINE_WINDOWS", 5))

_stress = StressModel(MODEL_PATH)
store = DetectorStore()


def _to_b_window(w):
    """서버 요청 윈도우 -> 친구 코드가 기대하는 dict"""
    hr = w.get("bvp_hr")
    if hr is None:
        hr = w.get("hr_mean")           # bvp_hr가 없으면 hr_mean을 같은 값으로 본다 (팀 확인 필요)
    b = {k: float(w[k]) for k in im.BASE_FEATURES}
    b["bvp_hr"] = float("nan") if hr is None else float(hr)
    b[im.QUALITY_COL] = bool(w.get(im.QUALITY_COL))
    b["acc_10s_windows"] = w.get("acc_10s_windows")
    if w.get("acc_raw") is not None:
        b["acc_raw"] = w["acc_raw"]
        b["acc_fs"] = w.get("acc_fs") or 32
    return b


def _classify(window, baseline, quality_pass=True):
    cw = {k: window[k] for k in ["acc_mean", "acc_std", "acc_max", "eda_mean", "eda_std", "eda_slope"]}
    hr_ok = quality_pass and window.get("hr_mean") is not None and window.get("hr_std") is not None
    cw["hr_mean"] = window.get("hr_mean") if hr_ok else None
    cw["hr_std"] = window.get("hr_std") if hr_ok else None
    cl = _stress.predict(cw, baseline=baseline)
    p = cl["prob_stress"]
    return {"record": p >= RECORD_TH, "alert": p >= ALERT_TH, "prob_stress": p, "used_hr": cl["used_hr"],
            "record_threshold": RECORD_TH, "alert_threshold": ALERT_TH}


def classify_only(window, baseline=None):
    """3단계만 실행 (테스트/연결 확인용). 아이 상태를 건드리지 않는다."""
    out = _classify(window, baseline)
    out.update({"status": "classified", "baseline_source": "request" if baseline else "default"})
    return out


def process(child_id, window, baseline=None, request_id=None):
    with store.lock:
        det = store.get(child_id)
        fingerprint = store.fingerprint(window, baseline) if request_id else None
        previous = store.result(child_id, request_id, fingerprint)
        if previous is not None:
            return previous
        try:
            result = _predict(det, child_id, window, baseline)
            store.save(child_id, request_id, fingerprint, result)
        except Exception:
            store.evict(child_id)
            raise
        return result


def _predict(det, child_id, window, baseline):
    an = det.predict(_to_b_window(window))
    if an["next_step"] == "normal" and det.normal_candidates:
        for k in ("acc_raw", "acc_10s_windows", "acc_fs"):
            det.normal_candidates[-1].pop(k, None)
    step = an["next_step"]
    stages = {"anomaly": {"is_anomaly": an["anomaly"], "score": an["anomaly_score"], "threshold": an["threshold"],
                          "active_model": an["active_model"], "normal_count": an["normal_count_after"]}}
    base_out = {"child_id": child_id, "record": False, "alert": False, "prob_stress": None, "stages": stages}
    if step == "normal":
        return {**base_out, "status": "normal"}
    if step == "need_acc_10s":
        raise ValueError("이상으로 판단된 윈도우에는 acc_raw(60초 3축 ACC, 1920x3) 또는 acc_10s_windows(10초 특징 6개)가 필요합니다")
    stages["exercise"] = {"is_exercise": an["is_exercise"], "votes": an["votes"], "probabilities": an["probabilities"]}
    if step == "exercise":
        return {**base_out, "status": "exercise"}

    if baseline is not None:
        base, source = baseline, "request"
    elif len(det.normal_candidates) >= MIN_BASELINE_WINDOWS:
        base, source = make_baseline(det.normal_candidates), f"auto({len(det.normal_candidates)} windows)"
    else:
        base, source = None, "default"
    out = _classify(window, base, quality_pass=bool(window.get(im.QUALITY_COL)))
    return {**base_out, **out, "status": "classified", "baseline_source": source}
