"""Local speech evidence, not speaker identification or proof that no sound exists."""
import math
import os
from pathlib import Path
import subprocess


def inspect_speech(path):
    import imageio_ffmpeg
    import webrtcvad
    mode = int(os.environ.get("STT_VAD_MODE", "1"))
    minimum = int(os.environ.get("STT_MIN_SPEECH_MS", "60"))
    if mode not in range(4) or not 30 <= minimum <= 1000:
        raise ValueError("invalid STT speech gate configuration")
    # Bounded decode. Errors propagate as processing failures, never as silence.
    formats = {"wav": "wav", "mp3": "mp3", "m4a": "mov", "mp4": "mov", "mpeg": "mpeg", "mpga": "mp3", "webm": "matroska"}
    extension = Path(path).suffix.lower().lstrip(".")
    if extension not in formats:
        raise ValueError("STT_UNSUPPORTED_AUDIO")
    result = subprocess.run([
        imageio_ffmpeg.get_ffmpeg_exe(), "-nostdin", "-v", "error",
        "-protocol_whitelist", "file,pipe", "-f", formats[extension], "-i", str(Path(path)),
        "-map", "0:a:0", "-vn", "-ac", "1", "-ar", "16000",
        "-t", "600.1", "-f", "s16le", "pipe:1",
    ], capture_output=True, timeout=60, check=False)
    pcm = result.stdout
    if result.returncode or not pcm or len(pcm) % 2:
        raise RuntimeError("STT_AUDIO_DECODE_FAILED")
    duration = len(pcm) / 32
    if duration > 600000:
        raise ValueError("STT_AUDIO_DURATION_LIMIT")
    vad = webrtcvad.Vad(mode)
    windows = []
    for position in range(0, len(pcm), 960):
        frame = pcm[position:position + 960]
        if vad.is_speech(frame.ljust(960, b"\x00"), 16000):
            windows.append({"startMs": position / 32, "endMs": min(duration, (position + 960) / 32)})
    speech_ms = sum(window["endMs"] - window["startMs"] for window in windows)
    return {"engine": "webrtcvad", "mode": mode, "minimumSpeechMs": minimum,
            "durationMs": math.ceil(duration), "speechMs": round(speech_ms),
            "speechDetected": speech_ms >= minimum, "windows": windows}


def overlaps_speech(start_ms, end_ms, gate):
    # Small margin tolerates decoder timestamp drift without stitching/rebasing the audio.
    return any(start_ms < window["endMs"] + 150 and end_ms > window["startMs"] - 150
               for window in gate["windows"])
