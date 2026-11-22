
import joblib
import numpy as np
import pandas as pd

from pathlib import Path
from sklearn.preprocessing import StandardScaler
from sklearn.neighbors import LocalOutlierFactor

BASE_FEATURES = [
    "eda_mean", "eda_std", "eda_slope",
    "acc_mean", "acc_std", "acc_max"
]
HR_FEATURES = BASE_FEATURES + ["bvp_hr"]
ACC_FEATURES = ["acc_mean", "acc_std", "acc_max"]
QUALITY_COL = "bvp_pass_70_min10"


def fit_lof(train, features, min_samples=3):
    train = train.dropna(subset=features)

    if len(train) < min_samples:
        return None

    scaler = StandardScaler()
    X = scaler.fit_transform(train[features])

    model = LocalOutlierFactor(
        n_neighbors=min(5, len(train) - 1),
        novelty=True
    )
    model.fit(X)

    return {
        "scaler": scaler,
        "model": model,
        "features": features
    }


def lof_score(bundle, data):
    X = bundle["scaler"].transform(
        data[bundle["features"]]
    )
    return -bundle["model"].decision_function(X)


def calculate_loo(train, features, min_train=3,
                  quality_only=False):
    scores = []

    for i in range(len(train)):
        heldout = train.iloc[[i]]
        remaining = train.drop(train.index[i])

        if quality_only:
            if not bool(heldout["quality_pass"].iloc[0]):
                continue
            remaining = remaining[remaining["quality_pass"]]

        if heldout[features].isna().any().any():
            continue

        detector = fit_lof(
            remaining, features, min_train
        )

        if detector is not None:
            scores.append(
                float(lof_score(detector, heldout)[0])
            )

    return np.asarray(scores)


def zscore(values, reference):
    center = np.median(reference)
    scale = np.std(reference)

    if not np.isfinite(scale) or scale < 1e-8:
        scale = 1.0

    return (np.asarray(values) - center) / scale


def fit_qualityswitch(train):
    train = train.copy()

    train["quality_pass"] = (
        train[QUALITY_COL]
        .astype(str).str.strip().str.lower().eq("true")
    )

    base = fit_lof(train, BASE_FEATURES)
    base_loo = calculate_loo(train, BASE_FEATURES)

    hr_train = train[
        train["quality_pass"]
        & train[HR_FEATURES].notna().all(axis=1)
    ]

    hr = fit_lof(hr_train, HR_FEATURES, 5)

    hr_loo = calculate_loo(
        train, HR_FEATURES,
        min_train=5,
        quality_only=True
    )

    hr_threshold = (
        float(np.quantile(hr_loo, 0.95))
        if len(hr_loo) >= 3 else None
    )

    if hr is None or hr_threshold is None:
        hr = None
        hr_threshold = None

    return {
        "BASE": base,
        "BASE_threshold": float(
            np.quantile(base_loo, 0.95)
        ),
        "HR": hr,
        "HR_threshold": hr_threshold
    }


class IntegratedStressDetector:

    def __init__(self, population_bundle, exercise_model):
        self.population_bundle = population_bundle
        self.exercise_model = exercise_model
        self.normal_candidates = []

        self.personal_bundle = None
        self.personal_loo = None
        self.pop_cal = None
        self.combined_threshold = None
        self.qualityswitch_bundle = None

    def update_model(self):
        count = len(self.normal_candidates)

        if count < 5:
            return

        train = pd.DataFrame(self.normal_candidates)

        if count < 15:
            self.personal_bundle = fit_lof(
                train, BASE_FEATURES
            )

            self.personal_loo = calculate_loo(
                train, BASE_FEATURES
            )

            self.pop_cal = lof_score(
                self.population_bundle, train
            )

            combined_cal = (
                0.50 * zscore(self.pop_cal, self.pop_cal)
                + 0.50 * zscore(
                    self.personal_loo, self.personal_loo
                )
            )

            self.combined_threshold = float(
                np.quantile(combined_cal, 0.95)
            )

        elif count == 15:
            self.qualityswitch_bundle = fit_qualityswitch(
                train
            )

    def predict_exercise(self, acc_windows):
        if acc_windows is None or len(acc_windows) != 6:
            return None

        X = pd.DataFrame(acc_windows)

        expected = getattr(
            self.exercise_model, "feature_names_in_", None
        )

        features = (
            list(expected)
            if expected is not None
            else ACC_FEATURES
        )

        X = X[features]

        probs = self.exercise_model.predict_proba(X)[:, 1]
        votes = int(np.sum(probs >= 0.9))

        return {
            "is_exercise": votes >= 6,
            "votes": votes,
            "probabilities": probs.tolist()
        }

    def predict(self, window, baseline=None):
        # baseline 인자는 향후 초기 정상 데이터 연동용
        # 현재는 자동 수집 방식 사용

        count = len(self.normal_candidates)
        data = pd.DataFrame([window])

        if count < 5:
            active_model = "Population"

            score = float(
                lof_score(self.population_bundle, data)[0]
            )
            threshold = 0.0

        elif count < 15:
            active_model = "Combined"

            pop_score = lof_score(
                self.population_bundle, data
            )[0]

            per_score = lof_score(
                self.personal_bundle, data
            )[0]

            score = float(
                0.50 * zscore(
                    [pop_score], self.pop_cal
                )[0]
                + 0.50 * zscore(
                    [per_score], self.personal_loo
                )[0]
            )

            threshold = self.combined_threshold

        else:
            active_model = "Personal QualitySwitch"
            bundle = self.qualityswitch_bundle

            quality_pass = str(
                window.get(QUALITY_COL, False)
            ).strip().lower() == "true"

            use_hr = (
                quality_pass
                and bundle["HR"] is not None
                and all(
                    pd.notna(window.get(f))
                    for f in HR_FEATURES
                )
            )

            if use_hr:
                detector = bundle["HR"]
                threshold = bundle["HR_threshold"]
            else:
                detector = bundle["BASE"]
                threshold = bundle["BASE_threshold"]

            score = float(lof_score(detector, data)[0])

        anomaly = bool(score > threshold)

        result = {
            "active_model": active_model,
            "anomaly": anomaly,
            "anomaly_score": score,
            "threshold": float(threshold),
            "normal_count_before": count
        }

        if not anomaly:
            if count < 15:
                self.normal_candidates.append(dict(window))
                self.update_model()

            result["next_step"] = "normal"

        else:
            acc_windows = window.get("acc_10s_windows")

            # 10초 특징이 없으면 원시 ACC에서 자동 추출
            if acc_windows is None and window.get("acc_raw") is not None:
                acc_windows = extract_acc_10s_windows(
                    window["acc_raw"],
                    fs=window.get("acc_fs", 32)
                )

            exercise = self.predict_exercise(acc_windows)

            if exercise is None:
                result["next_step"] = "need_acc_10s"
            else:
                result.update(exercise)
                result["next_step"] = (
                    "exercise"
                    if exercise["is_exercise"]
                    else "stress_amusement"
                )

        result["normal_count_after"] = len(
            self.normal_candidates
        )

        return result


def initialize(model_dir="deployment/models"):
    model_dir = Path(model_dir)

    population = joblib.load(
        model_dir / "population_lof.joblib"
    )

    exercise = joblib.load(
        model_dir / "exercise_xgboost.joblib"
    )

    return IntegratedStressDetector(population, exercise)


def extract_acc_10s_windows(acc_raw, fs=32):
    """
    60초 3축 ACC -> 10초 특징 6개

    acc_raw: shape (1920, 3), fs=32Hz
    """
    acc_raw = np.asarray(acc_raw, dtype=float)

    window_size = int(10 * fs)
    expected_samples = window_size * 6

    if acc_raw.shape != (expected_samples, 3):
        raise ValueError(
            f"ACC shape은 ({expected_samples}, 3)이어야 합니다. "
            f"현재: {acc_raw.shape}"
        )

    if not np.isfinite(acc_raw).all():
        raise ValueError("ACC에 NaN 또는 무한대가 있습니다.")

    magnitude = np.linalg.norm(acc_raw, axis=1)

    results = []

    for i in range(6):
        segment = magnitude[
            i * window_size:(i + 1) * window_size
        ]

        results.append({
            "acc_mean": float(np.mean(segment)),
            "acc_std": float(np.std(segment, ddof=1)),
            "acc_max": float(np.max(segment))
        })

    return results
