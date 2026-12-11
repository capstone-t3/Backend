"""File-based adapter for Spring's Python runner."""

import argparse
import json
from pathlib import Path

from highlight import select


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--event-id", required=True)
    parser.add_argument("--mode", required=True, choices=["HIGHLIGHT"])
    parser.add_argument("--model", required=True)
    parser.add_argument("--input", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    data = json.loads(args.input.read_text(encoding="utf-8"))
    result = select(data.get("transcription"), data.get("environmentalAudio"), data.get("situation"),
                    data["clipStart"], data["clipEnd"])
    result.update(eventId=args.event_id, operation=args.mode, model=args.model)
    args.output.write_text(json.dumps(result, allow_nan=False), encoding="utf-8")


if __name__ == "__main__":
    main()
