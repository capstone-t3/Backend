import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock, patch

from transcribe import transcribe_clip


class TranscriptionTests(unittest.TestCase):
    def setUp(self):
        probe = patch("transcribe.inspect_speech", return_value={"durationMs": 3000,
                      "speechDetected": True, "windows": [{"startMs": 0, "endMs": 3000}]})
        self.gate = probe.start()
        self.addCleanup(probe.stop)
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.audio = Path(self.temp.name) / "clip.wav"
        self.audio.write_bytes(b"fake audio; model is mocked")

    def model(self, segments):
        client = Mock()
        client.audio.transcriptions.create.return_value = SimpleNamespace(
            duration=3.0, segments=segments,
            text=" ".join(segment.text.strip() for segment in segments),
        )
        return client

    def test_offsets_and_unknown_speaker(self):
        model = self.model([SimpleNamespace(start=0.5, end=2.0, text=" 더 할래 ")])
        result = transcribe_clip(model, self.audio, "session-1", 30000)
        self.assertEqual(result["segments"], [{
            "startOffsetMs": 30500, "endOffsetMs": 32000,
            "text": "더 할래", "speaker": "UNKNOWN",
        }])
        self.assertEqual(result["clipEndOffsetMs"], 33000)
        options = model.audio.transcriptions.create.call_args.kwargs
        self.assertEqual(options["language"], "ko")
        self.assertEqual(options["model"], "whisper-1")
        self.assertEqual(options["response_format"], "verbose_json")
        self.assertEqual(options["timestamp_granularities"], ["segment"])
        self.assertTrue(options["file"].closed)

    def test_no_speech_is_explicit(self):
        result = transcribe_clip(self.model([]), self.audio, "session-1", 0)
        self.assertEqual(result["status"], "NO_SPEECH_DETECTED")
        self.assertEqual(result["text"], "")
        self.assertEqual(result["segments"], [])

    def test_invalid_metadata_does_not_invoke_model(self):
        model = self.model([])
        for session, offset in [(" ", 0), ("session-1", -1)]:
            with self.assertRaises(ValueError):
                transcribe_clip(model, self.audio, session, offset)
        model.audio.transcriptions.create.assert_not_called()

    def test_missing_audio_does_not_invoke_model(self):
        model = self.model([])
        with self.assertRaises(ValueError):
            transcribe_clip(model, self.audio.with_name("missing.wav"), "s", 0)
        model.audio.transcriptions.create.assert_not_called()

    def test_api_error_is_not_returned_as_success(self):
        model = Mock()
        model.audio.transcriptions.create.side_effect = RuntimeError("request failed")
        with self.assertRaises(RuntimeError):
            transcribe_clip(model, self.audio, "s", 0)

    def test_invalid_duration_is_rejected(self):
        model = self.model([])
        model.audio.transcriptions.create.return_value.duration = float("nan")
        with self.assertRaises(ValueError):
            transcribe_clip(model, self.audio, "s", 0)

    def test_no_speech_skips_whisper_including_hallucinated_thanks(self):
        self.gate.return_value.update(speechDetected=False, windows=[])
        model = self.model([SimpleNamespace(start=0, end=2, text="고맙습니다")])
        result = transcribe_clip(model, self.audio, "s", 0)
        self.assertEqual("", result["text"])
        self.assertFalse(result["quality"]["whisperExecuted"])
        model.audio.transcriptions.create.assert_not_called()

    def test_rejected_text_is_preserved_but_not_used_for_analysis(self):
        model = self.model([SimpleNamespace(start=0, end=2, text="고맙습니다",
                                           no_speech_prob=0.95, avg_logprob=-1.8)])
        result = transcribe_clip(model, self.audio, "s", 0)
        self.assertEqual("고맙습니다", result["rawText"])
        self.assertEqual("", result["text"])
        self.assertEqual("NO_USABLE_TRANSCRIPT", result["quality"]["status"])

    def test_actual_thanks_is_not_a_blacklisted_word(self):
        result = transcribe_clip(self.model([SimpleNamespace(start=0, end=2, text="고맙습니다")]), self.audio, "s", 0)
        self.assertEqual("고맙습니다", result["text"])

    def test_segment_without_speech_overlap_is_excluded(self):
        self.gate.return_value["windows"] = [{"startMs": 2000, "endMs": 3000}]
        model = self.model([SimpleNamespace(start=0, end=1, text="고맙습니다"),
                            SimpleNamespace(start=2, end=3, text="소리가 커요")])
        result = transcribe_clip(model, self.audio, "s", 30000)
        self.assertEqual("소리가 커요", result["text"])
        self.assertEqual(32000, result["segments"][0]["startOffsetMs"])

    def test_decode_failure_is_not_no_speech(self):
        self.gate.side_effect = RuntimeError("STT_AUDIO_DECODE_FAILED")
        with self.assertRaises(RuntimeError):
            transcribe_clip(self.model([]), self.audio, "s", 0)


if __name__ == "__main__":
    unittest.main()
