import tempfile
import unittest
import wave
from pathlib import Path
from unittest.mock import Mock

from speech_gate import inspect_speech
from transcribe import transcribe_clip


class SpeechGateTests(unittest.TestCase):
    def test_real_silent_wav_skips_paid_transcription(self):
        with tempfile.TemporaryDirectory() as directory:
            audio = Path(directory) / "silence.wav"
            with wave.open(str(audio), "wb") as file:
                file.setnchannels(1)
                file.setsampwidth(2)
                file.setframerate(16000)
                file.writeframes(b"\x00\x00" * 48000)
            gate = inspect_speech(audio)
            self.assertFalse(gate["speechDetected"])
            self.assertEqual(3000, gate["durationMs"])
            client = Mock()
            result = transcribe_clip(client, audio, "2", 180000)
            self.assertEqual(183000, result["clipEndOffsetMs"])
            self.assertEqual("NO_SPEECH_DETECTED", result["status"])
            client.audio.transcriptions.create.assert_not_called()

    def test_corrupt_audio_is_failure_not_silence(self):
        with tempfile.TemporaryDirectory() as directory:
            audio = Path(directory) / "broken.wav"
            audio.write_bytes(b"broken audio")
            with self.assertRaisesRegex(RuntimeError, "DECODE_FAILED"):
                inspect_speech(audio)
