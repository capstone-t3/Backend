"""YAMNet candidates with approximate windows, not sound identities, probabilities or causes."""
import argparse
import csv
import hashlib
import json
import math
import os
from pathlib import Path
import subprocess
import sys

MODEL = "yamnet/1"
SAMPLE_RATE = 16000
WINDOW_MS = 960
HOP_MS = 480
SCORE_MEANING = "MODEL_ACTIVATION_NOT_PROBABILITY"


class AnalysisError(RuntimeError):
    def __init__(self, code):
        super().__init__(code)
        self.code = code


def decode_audio(path, max_seconds=600):
    import numpy as np
    import imageio_ffmpeg
    try:
        # Decode at most limit+0.1 seconds, rejecting oversized clips rather than truncating silently.
        formats = {"wav": "wav", "mp3": "mp3", "m4a": "mov", "mp4": "mov", "mpeg": "mpeg", "mpga": "mp3", "webm": "matroska"}
        extension = path.suffix.lower().lstrip(".")
        if extension not in formats:
            raise AnalysisError("INVALID_AUDIO")
        command = [imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-v", "error", "-protocol_whitelist", "file,pipe",
                   "-f", formats[extension], "-i", str(path),
                   "-map", "0:a:0", "-vn", "-ac", "1", "-ar", str(SAMPLE_RATE),
                   "-t", str(max_seconds + 0.1), "-f", "f32le", "pipe:1"]
        decoded = subprocess.run(command, capture_output=True, timeout=60, check=False)
        if decoded.returncode or not decoded.stdout or len(decoded.stdout) % 4:
            raise AnalysisError("DECODE_FAILED")
        waveform = np.frombuffer(decoded.stdout, dtype="<f4").copy()
    except (OSError, subprocess.TimeoutExpired):
        raise AnalysisError("DECODE_FAILED") from None
    if len(waveform) > max_seconds * SAMPLE_RATE:
        raise AnalysisError("DURATION_LIMIT_EXCEEDED")
    if len(waveform) < 16 or not np.isfinite(waveform).all():
        raise AnalysisError("INVALID_AUDIO")
    return np.clip(waveform, -1.0, 1.0)


def load_model():
    try:
        import tensorflow_hub as hub
        os.environ.setdefault("TFHUB_CACHE_DIR", str(Path(__file__).resolve().parent / ".cache" / "hub"))
        handle = os.environ.get("YAMNET_MODEL_HANDLE", "https://tfhub.dev/google/yamnet/1")
        model = hub.load(handle)
        with open(model.class_map_path().numpy().decode("utf-8"), encoding="utf-8") as file:
            rows = list(csv.DictReader(file))
        if len(rows) != 521 or any(int(row["index"]) != index for index, row in enumerate(rows)):
            raise ValueError("class map mismatch")
        return model, [row["display_name"] for row in rows]
    except ImportError:
        raise AnalysisError("DEPENDENCY_UNAVAILABLE") from None
    except Exception:
        raise AnalysisError("MODEL_UNAVAILABLE") from None


def aggregate_scores(scores, labels, duration_ms, offset_ms, threshold=0.2, top_k=3, max_candidates=100):
    import numpy as np
    scores = np.asarray(scores)
    if scores.ndim != 2 or scores.shape[1] != 521 or len(labels) != 521 or not len(scores):
        raise AnalysisError("INVALID_MODEL_OUTPUT")
    if not np.isfinite(scores).all() or np.any(scores < 0) or np.any(scores > 1):
        raise AnalysisError("INVALID_MODEL_OUTPUT")
    # The model pads short/tail windows. Never report a segment beyond the original clip.
    merged = []
    active = {}
    for frame, row in enumerate(scores):
        start = frame * HOP_MS
        if start >= duration_ms:
            break
        end = min(duration_ms, start + WINDOW_MS)
        selected = sorted(range(521), key=lambda index: (-float(row[index]), index))[:top_k]
        selected = [index for index in selected if float(row[index]) >= threshold]
        for index in selected:
            score = float(row[index])
            if index in active and active[index]["lastFrame"] == frame - 1:
                segment = active[index]
                segment["endOffsetMs"] = offset_ms + end
                segment["score"] = max(segment["score"], score)
                segment["frameCount"] += 1
                segment["lastFrame"] = frame
            else:
                segment = {"classIndex": index, "className": labels[index], "startOffsetMs": offset_ms + start,
                           "endOffsetMs": offset_ms + end, "score": score, "frameCount": 1, "lastFrame": frame}
                active[index] = segment
                merged.append(segment)
        active = {index: value for index, value in active.items() if index in selected}
    truncated = len(merged) > max_candidates
    chosen = sorted(merged, key=lambda value: (-value["score"], value["startOffsetMs"], value["classIndex"]))[:max_candidates]
    for candidate in chosen:
        candidate.pop("lastFrame")
    chosen.sort(key=lambda value: (value["startOffsetMs"], value["classIndex"]))
    return chosen, truncated


def analyze(path, session_id=None, offset_ms=0, *, model_loader=load_model, decoder=decode_audio,
            threshold=0.2, silence_dbfs=-60.0, max_seconds=600):
    import numpy as np
    if type(offset_ms) is not int or offset_ms < 0 or not 0 <= threshold <= 1 or not -120 <= silence_dbfs <= -20 or not 1 <= max_seconds <= 600:
        raise AnalysisError("INVALID_INPUT")
    path = Path(path)
    if not path.is_file() or not 0 < path.stat().st_size < 25_000_000:
        raise AnalysisError("INVALID_AUDIO")
    fingerprint = hashlib.sha256(path.read_bytes()).hexdigest()
    waveform = decoder(path, max_seconds)
    duration_ms = max(1, round(len(waveform) * 1000 / SAMPLE_RATE))
    rms = float(np.sqrt(np.mean(np.square(waveform.astype(np.float64)))))
    rms_dbfs = max(-120.0, 20 * math.log10(max(rms, 1e-6)))
    model, labels = model_loader()
    try:
        scores, _, _ = model(waveform)
        if hasattr(scores, "numpy"):
            scores = scores.numpy()
        candidates, truncated = aggregate_scores(scores, labels, duration_ms, offset_ms, threshold)
    except AnalysisError:
        raise
    except Exception:
        raise AnalysisError("INFERENCE_FAILED") from None
    quiet = rms_dbfs <= silence_dbfs
    result = {"model": MODEL, "status": "SILENCE" if quiet else "ANALYZED", "failureCode": None,
              "inputSha256": fingerprint, "timebase": "SESSION_RELATIVE" if session_id is not None else "RECORDING_RELATIVE",
              "clipStartOffsetMs": offset_ms, "clipEndOffsetMs": offset_ms + duration_ms,
              "sampleRateHz": SAMPLE_RATE, "windowMs": WINDOW_MS, "hopMs": HOP_MS,
              "scoreMeaning": SCORE_MEANING, "scoreAggregation": "MAX_OVER_INCLUDED_FRAMES",
              "candidateThreshold": threshold, "topKPerFrame": 3, "maxCandidates": 100,
              "silenceThresholdDbfs": silence_dbfs, "rmsDbfs": rms_dbfs, "modelExecuted": True,
              "candidates": [] if quiet else candidates, "truncated": False if quiet else truncated}
    if session_id is not None:
        result["sessionId"] = str(session_id)
    return result


def failed(code):
    return {"model": MODEL, "status": "FAILED", "failureCode": code, "candidates": [],
            "scoreMeaning": SCORE_MEANING,
            "message": "환경음 분석을 사용할 수 없습니다. STT 전사문과 보호자 설명으로 상황을 확인해 주세요."}


def analyze_request(path, session_id, offset_ms, *, model_loader=load_model):
    try:
        return analyze(path, session_id, offset_ms, model_loader=model_loader,
                       threshold=float(os.environ.get("YAMNET_CANDIDATE_THRESHOLD", "0.2")),
                       silence_dbfs=float(os.environ.get("YAMNET_SILENCE_DBFS", "-60")),
                       max_seconds=int(os.environ.get("YAMNET_MAX_DURATION_SECONDS", "600")))
    except AnalysisError as error:
        return failed(error.code)
    except ImportError:
        return failed("DEPENDENCY_UNAVAILABLE")
    except Exception:
        return failed("ANALYSIS_FAILED")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--audio", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--session-id")
    parser.add_argument("--clip-start-offset-ms", type=int, default=0)
    parser.add_argument("--event-id", default="standalone")
    parser.add_argument("--mode", choices=["ENVIRONMENT"], default="ENVIRONMENT")
    parser.add_argument("--model", choices=[MODEL], default=MODEL)
    parser.add_argument("--input", type=Path)
    args = parser.parse_args()
    if args.output.exists() or not args.output.parent.is_dir() or args.audio.resolve() == args.output.resolve():
        parser.error("output must be a new file in an existing directory")
    try:
        data = json.loads(args.input.read_text(encoding="utf-8")) if args.input else {}
        result = analyze_request(args.audio, data.get("sessionId", args.session_id),
                                 data.get("clipStartOffsetMs", args.clip_start_offset_ms))
    except Exception:
        result = failed("ANALYSIS_FAILED")
    result.update(eventId=str(args.event_id), operation="ENVIRONMENT")
    with args.output.open("x", encoding="utf-8") as output:
        json.dump(result, output, ensure_ascii=False, indent=2)
    print(json.dumps({"status": result["status"], "failureCode": result["failureCode"]}))
    # Server requests consume a structured FAILED result; standalone failures also use a nonzero exit.
    return 0 if args.input or result["status"] != "FAILED" else 1


if __name__ == "__main__":
    sys.exit(main())
