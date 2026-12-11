"""Read-only account model visibility check. Never prints the key or sends a completion."""
import json
import os
import sys


def main():
    if not os.environ.get("OPENAI_API_KEY", "").strip():
        print(json.dumps({"status": "NOT_CONFIGURED", "reason": "OPENAI_API_KEY is missing"}))
        return 3
    from openai import OpenAI, OpenAIError
    status = {}
    with OpenAI(timeout=20.0, max_retries=0) as client:
        for model in (os.environ.get("OPENAI_LLM_MODEL", "gpt-5.6-luna"), "whisper-1"):
            try:
                client.models.retrieve(model)
                status[model] = "VISIBLE"
            except OpenAIError as error:
                status[model] = type(error).__name__
    print(json.dumps(status))
    return 0 if all(value == "VISIBLE" for value in status.values()) else 1


if __name__ == "__main__":
    sys.exit(main())
