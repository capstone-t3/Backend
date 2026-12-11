"""Shared transcription and structured-output calls. No retries and no source generation."""
import json
import logging
import time
from transcribe import transcribe_clip, transcribe_recording


def transcribe(client, audio, *, session_id=None, offset_ms=0):
    if session_id is not None:
        return transcribe_clip(client, audio, str(session_id), offset_ms)
    return {"timebase": "RECORDING_RELATIVE", **transcribe_recording(client, audio)}


def structured_output(client, model, schema, name, instructions, data, *, max_output_tokens=4096):
    options = dict(model=model, instructions=instructions, input=[{"role": "user", "content": data}],
                   text={"format": {"type": "json_schema", "name": name, "strict": True, "schema": schema}},
                   store=False, max_output_tokens=max_output_tokens)
    if model == "gpt-5.6-luna":
        options["reasoning"] = {"effort": "none"}
    if model == "gpt-4.1-mini" and name in {"event_guidance", "guidance_review"}:
        options["temperature"] = 0
    started = time.monotonic()
    try:
        response = client.responses.create(**options)
    finally:
        logging.getLogger(__name__).info("stage=%s duration_ms=%d", name, (time.monotonic() - started) * 1000)
    if response.status != "completed" or not response.output_text:
        raise RuntimeError("model response refused or incomplete")
    result = json.loads(response.output_text)
    if not isinstance(result, dict) or set(result) != set(schema["required"]):
        raise ValueError("invalid structured output shape")
    return result
