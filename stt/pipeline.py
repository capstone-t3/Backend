"""One bounded STT or LLM operation; Java persists stage results and failure status."""
import argparse
import json
import os
import sys
from pathlib import Path
from ai_common import transcribe
from feedback import FeedbackInputError, extract_feedback
from situation import infer_situation
from processing_errors import classify_error


def write_failure(args, code):
    args.output.write_text(json.dumps({"eventId": str(args.event_id), "operation": args.mode,
                                      "model": args.model, "errorCode": code}), encoding="utf-8")


def run_operation(client, mode, data, audio, model):
    if mode == "TRANSCRIBE":
        return transcribe(client, audio, session_id=data.get("sessionId"), offset_ms=data.get("clipStartOffsetMs", 0))
    if mode == "SITUATION":
        return infer_situation(client, data.get("incidentTranscript"), data.get("guardianContext"), model, data.get("environmentalAudio"))
    if mode == "FEEDBACK":
        result = extract_feedback(client, data["text"], model)
        return {"inputType": data["inputType"], **result}
    raise ValueError("unknown operation")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", required=True, choices=["TRANSCRIBE", "SITUATION", "FEEDBACK"])
    parser.add_argument("--event-id", required=True, type=int)
    parser.add_argument("--model", required=True)
    parser.add_argument("--input", required=True, type=Path)
    parser.add_argument("--audio", type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    if args.output.exists() or not args.output.parent.is_dir() or args.event_id <= 0:
        parser.error("invalid output or event id")
    if not os.environ.get("OPENAI_API_KEY", "").strip():
        write_failure(args, "OPENAI_KEY_MISSING")
        return 3
    try:
        from openai import OpenAI, OpenAIError
    except ImportError:
        write_failure(args, "OPENAI_SDK_UNAVAILABLE")
        return 3
    try:
        data = json.loads(args.input.read_text(encoding="utf-8"))
        with OpenAI(timeout=120.0, max_retries=0) as client:
            result = run_operation(client, args.mode, data, args.audio, args.model)
        result.update(eventId=str(args.event_id), operation=args.mode)
        with args.output.open("x", encoding="utf-8") as output:
            json.dump(result, output, ensure_ascii=False)
    except FeedbackInputError:
        write_failure(args, "AI_INPUT_INVALID")
        return 2
    except (OpenAIError, OSError, ValueError, RuntimeError, TypeError, KeyError, ImportError) as error:
        write_failure(args, classify_error(error))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
