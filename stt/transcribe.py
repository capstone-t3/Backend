"""Transcribe one event audio clip; timestamps are relative to session start."""

import argparse
import json
import math
import os
import sys
from pathlib import Path
from speech_gate import inspect_speech, overlaps_speech


def transcribe_clip(client, audio_path, session_id, clip_start_offset_ms):
    if not session_id.strip():
        raise ValueError("session_id must not be blank")
    return {"sessionId": session_id, "timebase": "SESSION_RELATIVE",
            **transcribe_recording(client, audio_path, clip_start_offset_ms)}


def transcribe_recording(client, audio_path, clip_start_offset_ms=0):
    """Shared whisper-1 implementation; auxiliary recordings use their own zero-based timeline."""
    if clip_start_offset_ms < 0:
        raise ValueError("clip_start_offset_ms must be nonnegative")
    path = Path(audio_path)
    if not path.is_file() or path.stat().st_size == 0:
        raise ValueError("audio must be a nonempty local file")
    if path.stat().st_size >= 25_000_000:
        raise ValueError("audio must be smaller than 25 MB")

    gate = inspect_speech(path)
    base = {"clipStartOffsetMs": clip_start_offset_ms,
            "clipEndOffsetMs": clip_start_offset_ms + gate["durationMs"], "language": "ko",
            "engine": "openai-api", "model": "whisper-1", "speechDetection": gate}
    if not gate["speechDetected"]:
        return {**base, "status": "NO_SPEECH_DETECTED", "text": "", "segments": [],
                "rawText": None, "rawSegments": [],
                "quality": {"status": "NO_SPEECH_DETECTED", "whisperExecuted": False, "rejectedSegments": []}}

    with path.open("rb") as audio:
        info = client.audio.transcriptions.create(
            model="whisper-1", file=audio, language="ko",
            response_format="verbose_json", timestamp_granularities=["segment"],
        )
    segments = info.segments or []
    duration = float(info.duration)
    if not math.isfinite(duration) or duration <= 0:
        raise ValueError("decoded audio duration must be positive")
    duration_ms = round(duration * 1000)
    utterances = []
    raw_segments = []
    rejected = []
    for segment in segments:
        text = segment.text.strip()
        if not text:
            continue
        start, end = float(segment.start), float(segment.end)
        if not math.isfinite(start) or not math.isfinite(end) or end < start:
            raise ValueError("invalid transcription timestamps")
        # Decoder timestamps can slightly exceed the clip boundary.
        start_ms = max(0, min(duration_ms, round(start * 1000)))
        end_ms = max(start_ms, min(duration_ms, round(end * 1000)))
        metrics = {}
        for key in ("no_speech_prob", "avg_logprob", "compression_ratio"):
            value = getattr(segment, key, None)
            if value is not None:
                value = float(value)
                if not math.isfinite(value):
                    raise ValueError("invalid transcription quality metric")
                metrics[key] = value
        raw_segments.append({"startOffsetMs": clip_start_offset_ms + start_ms,
                             "endOffsetMs": clip_start_offset_ms + end_ms, "text": text, **metrics})
        reason = None
        if not overlaps_speech(start_ms, end_ms, gate):
            reason = "NO_VAD_OVERLAP"
        elif metrics.get("no_speech_prob", 0) > 0.6 and metrics.get("avg_logprob", 0) < -1:
            reason = "NO_SPEECH_AND_LOW_LOGPROB"
        elif metrics.get("compression_ratio", 0) > 2.4 and metrics.get("avg_logprob", 0) < -1:
            reason = "REPETITIVE_LOW_CONFIDENCE"
        if reason:
            rejected.append({"index": len(raw_segments) - 1, "reason": reason})
            continue
        utterances.append({
            "startOffsetMs": clip_start_offset_ms + start_ms,
            "endOffsetMs": clip_start_offset_ms + end_ms,
            "text": text,
            "speaker": "UNKNOWN",
        })
    # Never fall back to the unsegmented raw text after rejecting segments.
    accepted_text = " ".join(item["text"] for item in utterances)
    return {
        **base,
        "clipStartOffsetMs": clip_start_offset_ms,
        "clipEndOffsetMs": clip_start_offset_ms + duration_ms,
        "language": "ko",
        "status": "TRANSCRIBED" if accepted_text else "NO_SPEECH_DETECTED",
        "text": accepted_text,
        "rawText": info.text,
        "rawSegments": raw_segments,
        "quality": {"status": "ACCEPTED" if accepted_text else "NO_USABLE_TRANSCRIPT",
                    "whisperExecuted": True, "rejectedSegments": rejected},
        "segments": utterances,
        "engine": "openai-api",
        "model": "whisper-1",
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio", type=Path)
    parser.add_argument("--session-id", required=True)
    parser.add_argument("--clip-start-offset-ms", type=int, default=0)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.output.resolve() == args.audio.resolve():
        parser.error("output must not overwrite the audio file")
    if args.output.exists():
        parser.error("output already exists; choose a new path")
    if not args.session_id.strip() or args.clip_start_offset_ms < 0:
        parser.error("session-id must be nonblank and clip offset must be nonnegative")
    if not args.audio.is_file() or args.audio.stat().st_size == 0:
        parser.error("audio must be a nonempty local file")
    if args.audio.stat().st_size >= 25_000_000:
        parser.error("audio must be smaller than 25 MB")
    if not args.output.parent.is_dir():
        parser.error("output directory does not exist; create it first")
    if not os.environ.get("OPENAI_API_KEY", "").strip():
        parser.error("OPENAI_API_KEY is not set in this process")

    try:
        from openai import OpenAI, OpenAIError
    except ImportError:
        print("Install dependencies: python -m pip install -r stt/requirements.txt", file=sys.stderr)
        return 1

    try:
        # Disable automatic retries so one CLI run does not silently repeat a paid request.
        with OpenAI(timeout=120.0, max_retries=0) as client:
            result = transcribe_clip(client, args.audio, args.session_id, args.clip_start_offset_ms)
        with args.output.open("x", encoding="utf-8") as output:
            json.dump(result, output, ensure_ascii=False, indent=2)
            output.write("\n")
    except (OpenAIError, OSError, ValueError, RuntimeError) as exc:
        print(f"STT failed ({type(exc).__name__}). Check API access, billing, network and audio file.", file=sys.stderr)
        return 1
    print("Transcription saved. Review the text before using it for context extraction.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
