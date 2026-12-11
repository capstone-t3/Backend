import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

from feedback import FeedbackInputError, extract_feedback, process_feedback


class FeedbackTests(unittest.TestCase):
    def setUp(self):
        probe = patch("transcribe.inspect_speech", return_value={"durationMs": 3000,
                      "speechDetected": True, "windows": [{"startMs": 0, "endMs": 3000}]})
        probe.start()
        self.addCleanup(probe.stop)

    def client(self, action, response_evidence, outcome, outcome_evidence):
        client = Mock()
        client.responses.create.return_value = SimpleNamespace(status="completed", output_text=json.dumps({
            "actualResponse": action, "responseEvidence": response_evidence,
            "outcome": outcome, "outcomeEvidence": outcome_evidence,
        }, ensure_ascii=False))
        return client

    def test_supported_results_preserve_source_and_use_strict_schema(self):
        # Upstream is mocked: these tests verify the extraction contract, not live model accuracy.
        cases = [
            ("조용한 방으로 옮겼더니 진정됐어요", "조용한 방으로 이동", "조용한 방으로 옮겼더니", "EFFECTIVE", "진정됐어요"),
            ("해봤는데 달라진 게 없어요", None, None, "INEFFECTIVE", "달라진 게 없어요"),
            ("잘 모르겠어요", None, None, "UNKNOWN", None),
            ("조용한 방으로 옮겼어요", "조용한 방으로 이동", "조용한 방으로 옮겼어요", "UNKNOWN", None),
            ("아까 힘들어 보인 게 아니었어요", None, None, "FALSE_ALARM", "힘들어 보인 게 아니었어요"),
        ]
        for text, action, action_quote, outcome, outcome_quote in cases:
            with self.subTest(outcome=outcome, text=text):
                client = self.client(action, action_quote, outcome, outcome_quote)
                result = process_feedback(client, 10, "test-model", text=text)
                self.assertEqual(result["transcript"], text)
                self.assertEqual(result["actualResponse"], action)
                self.assertEqual(result["outcome"], outcome)
                self.assertEqual(result["inputType"], "TEXT")
                options = client.responses.create.call_args.kwargs
                self.assertFalse(options["store"])
                self.assertTrue(options["text"]["format"]["strict"])
                self.assertEqual(options["input"], [{"role": "user", "content": text}])
                client.audio.transcriptions.create.assert_not_called()

    def test_audio_is_transcribed_before_extraction(self):
        client = self.client("조용한 방으로 이동", "방으로 옮겼더니", "EFFECTIVE", "진정됐어요")
        client.audio.transcriptions.create.return_value = SimpleNamespace(text="방으로 옮겼더니 진정됐어요", duration=3.0,
            segments=[SimpleNamespace(start=0, end=3, text="방으로 옮겼더니 진정됐어요")])
        with tempfile.TemporaryDirectory() as directory:
            audio = Path(directory) / "feedback.wav"
            audio.write_bytes(b"test recording")
            result = process_feedback(client, 10, "test-model", audio=audio)
        self.assertEqual(result["inputType"], "AUDIO")
        self.assertEqual(result["eventId"], "10")
        options = client.audio.transcriptions.create.call_args.kwargs
        self.assertEqual(options["model"], "whisper-1")
        self.assertEqual(options["language"], "ko")
        self.assertTrue(options["file"].closed)

    def test_no_speech_does_not_trigger_extraction(self):
        client = Mock()
        client.audio.transcriptions.create.return_value = SimpleNamespace(text=" ", duration=3.0, segments=[])
        with tempfile.TemporaryDirectory() as directory:
            audio = Path(directory) / "feedback.wav"
            audio.write_bytes(b"test recording")
            with self.assertRaises(FeedbackInputError):
                process_feedback(client, 10, "test-model", audio=audio)
        client.responses.create.assert_not_called()

    def test_blank_or_oversized_text_does_not_call_model(self):
        client = Mock()
        for text in [None, "", " ", "가" * 5001]:
            with self.assertRaises(FeedbackInputError):
                extract_feedback(client, text, "test-model")
        client.responses.create.assert_not_called()

    def test_outcome_without_source_evidence_is_rejected(self):
        for quote in [None, "", "원문에 없는 효과"]:
            with self.assertRaises(ValueError):
                extract_feedback(self.client(None, None, "EFFECTIVE", quote), "방으로 옮겼어요", "test-model")

    def test_action_without_source_evidence_is_rejected(self):
        with self.assertRaises(ValueError):
            extract_feedback(self.client("헤드셋 제공", "헤드셋을 줬어요", "UNKNOWN", None), "잘 모르겠어요", "test-model")

    def test_refusal_or_incomplete_result_is_not_saved_as_unknown(self):
        client = Mock()
        for status, text in [("incomplete", "{}"), ("completed", "")]:
            client.responses.create.return_value = SimpleNamespace(status=status, output_text=text)
            with self.assertRaises(RuntimeError):
                extract_feedback(client, "잘 모르겠어요", "test-model")

    def test_invalid_shape_or_label_is_rejected(self):
        client = Mock()
        for output in ['{}', '{"unexpected":1}', 'not json']:
            client.responses.create.return_value = SimpleNamespace(status="completed", output_text=output)
            with self.assertRaises(ValueError):
                extract_feedback(client, "잘 모르겠어요", "test-model")
        with self.assertRaises(ValueError):
            extract_feedback(self.client(None, None, "RECOVERED", None), "잘 모르겠어요", "test-model")

    def test_missing_audio_does_not_call_stt(self):
        client = Mock()
        with tempfile.TemporaryDirectory() as directory:
            with self.assertRaises(FeedbackInputError):
                process_feedback(client, 10, "test-model", audio=Path(directory) / "missing.wav")
        client.audio.transcriptions.create.assert_not_called()


if __name__ == "__main__":
    unittest.main()
