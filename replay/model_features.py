"""Convert a validated 60-second E4 window into the detection API contract."""

import numpy as np
from scipy.signal import find_peaks, butter, sosfiltfilt


def heart_rate(bvp, fs):
    signal = np.asarray(bvp, dtype=float)
    if np.ptp(signal) == 0:
        return None, None
    band = butter(3, [0.5, 8], btype="bandpass", fs=fs, output="sos")
    filtered = sosfiltfilt(band, signal)
    peaks, _ = find_peaks(filtered, distance=round(0.3 * fs),
                          prominence=0.5 * np.std(filtered))
    intervals = np.diff(peaks) / fs
    valid = intervals[(intervals >= 0.3) & (intervals <= 2.0)]
    if len(valid) < 10 or len(valid) / len(intervals) < 0.7:
        return None, None
    bpm = 60 / valid
    return float(np.mean(bpm)), float(np.std(bpm, ddof=1))


def extract_features(window):
    rates = window["sampleRatesHz"]
    acc = np.linalg.norm(window["acc"], axis=1)
    eda = np.asarray(window["eda"], dtype=float)
    time = np.arange(len(eda)) / rates["eda"]
    hr, hr_std = heart_rate(window["bvp"], rates["bvp"])
    return {
        "acc_mean": float(np.mean(acc)),
        "acc_std": float(np.std(acc, ddof=1)),
        "acc_max": float(np.max(acc)),
        "eda_mean": float(np.mean(eda)),
        "eda_std": float(np.std(eda, ddof=1)),
        "eda_slope": float(np.polyfit(time, eda, 1)[0]),
        "hr_mean": hr,
        "hr_std": hr_std,
        "bvp_hr": hr,
        "bvp_pass_70_min10": hr is not None,
        "acc_raw": window["acc"],
        "acc_fs": rates["acc"],
    }
