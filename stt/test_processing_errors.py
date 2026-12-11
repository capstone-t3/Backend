import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock, patch

from openai import APIStatusError, APIConnectionError, APITimeoutError
from processing_errors import classify_error, SpeechProcessingError
import pipeline


class ProcessingErrorTests(unittest.TestCase):
    def test_upstream_status_is_classified_without_serializing_body(self):
        for status, code in [(400, "OPENAI_REQUEST_REJECTED"), (401, "OPENAI_AUTHENTICATION_FAILED"),
                             (403, "OPENAI_PERMISSION_DENIED"), (404, "OPENAI_RESOURCE_UNAVAILABLE"),
                             (429, "OPENAI_RATE_LIMITED"), (500, "OPENAI_UPSTREAM_FAILED")]:
            error = Mock(spec=APIStatusError, status_code=status)
            self.assertEqual(code, classify_error(error))
        self.assertEqual("OPENAI_TIMEOUT", classify_error(Mock(spec=APITimeoutError)))
        self.assertEqual("OPENAI_CONNECTION_FAILED", classify_error(Mock(spec=APIConnectionError)))

    def test_local_errors_do_not_become_unknown_outcomes(self):
        self.assertEqual("STT_AUDIO_DECODE_FAILED", classify_error(SpeechProcessingError("STT_AUDIO_DECODE_FAILED")))
        self.assertEqual("AI_DEPENDENCY_UNAVAILABLE", classify_error(ImportError("private path")))
        self.assertEqual("AI_INPUT_OR_RESULT_INVALID", classify_error(ValueError("private transcript")))

    def test_cli_writes_safe_correlated_failure_for_decode_error(self):
        with tempfile.TemporaryDirectory() as directory:
            source, output = Path(directory) / "input.json", Path(directory) / "output.json"
            source.write_text("{}", encoding="utf-8")
            argv = ["pipeline.py", "--mode", "TRANSCRIBE", "--event-id", "28", "--model", "test-model",
                    "--input", str(source), "--output", str(output)]
            with patch.object(sys, "argv", argv), patch.dict(os.environ, {"OPENAI_API_KEY": "test-only"}), \
                 patch("openai.OpenAI"), patch.object(pipeline, "run_operation", side_effect=SpeechProcessingError("STT_AUDIO_DECODE_FAILED")):
                self.assertEqual(1, pipeline.main())
            self.assertEqual({"eventId": "28", "operation": "TRANSCRIBE", "model": "test-model",
                              "errorCode": "STT_AUDIO_DECODE_FAILED"}, json.loads(output.read_text(encoding="utf-8")))

    def test_missing_key_is_separate_runtime_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "output.json"
            argv = ["pipeline.py", "--mode", "TRANSCRIBE", "--event-id", "28", "--model", "test-model",
                    "--input", str(Path(directory) / "input.json"), "--output", str(output)]
            with patch.object(sys, "argv", argv), patch.dict(os.environ, {"OPENAI_API_KEY": ""}):
                self.assertEqual(3, pipeline.main())
            self.assertEqual("OPENAI_KEY_MISSING", json.loads(output.read_text(encoding="utf-8"))["errorCode"])
