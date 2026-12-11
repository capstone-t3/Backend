import hashlib
import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock
import numpy as np
from yamnet_analysis import analyze, aggregate_scores, AnalysisError, SAMPLE_RATE


class YamnetTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.audio = Path(self.directory.name) / "same.wav"
        self.audio.write_bytes(b"original recording")
        self.labels = [f"class_{index}" for index in range(521)]

    def scores(self, frames=4):
        return np.zeros((frames, 521), dtype=np.float32)

    def test_candidates_merge_only_consecutive_frames_and_keep_session_offsets(self):
        scores = self.scores()
        scores[0, 2], scores[1, 2], scores[3, 2] = 0.3, 0.8, 0.9
        candidates, truncated = aggregate_scores(scores, self.labels, 1800, 30000)
        self.assertEqual(2, len(candidates))
        self.assertEqual((30000, 31440), (candidates[0]["startOffsetMs"], candidates[0]["endOffsetMs"]))
        self.assertAlmostEqual(0.8, candidates[0]["score"], places=6)
        self.assertEqual(2, candidates[0]["frameCount"])
        self.assertEqual(31800, candidates[1]["endOffsetMs"])
        self.assertFalse(truncated)

    def test_low_scoring_nonquiet_audio_is_not_silence(self):
        model = Mock(return_value=(self.scores(), None, None))
        result = analyze(self.audio, "2", 30000, model_loader=lambda: (model, self.labels),
                         decoder=lambda *args: np.full(SAMPLE_RATE, 0.1, dtype=np.float32))
        self.assertEqual("ANALYZED", result["status"])
        self.assertEqual([], result["candidates"])
        self.assertEqual(hashlib.sha256(self.audio.read_bytes()).hexdigest(), result["inputSha256"])
        self.assertEqual("MODEL_ACTIVATION_NOT_PROBABILITY", result["scoreMeaning"])

    def test_silence_is_energy_based_after_successful_model_execution(self):
        model = Mock(return_value=(self.scores(), None, None))
        result = analyze(self.audio, model_loader=lambda: (model, self.labels),
                         decoder=lambda *args: np.zeros(SAMPLE_RATE, dtype=np.float32))
        self.assertEqual("SILENCE", result["status"])
        self.assertTrue(result["modelExecuted"])
        self.assertEqual([], result["candidates"])
        model.assert_called_once()

    def test_unavailable_model_is_failure_even_for_silent_audio(self):
        def missing():
            raise AnalysisError("MODEL_UNAVAILABLE")
        with self.assertRaisesRegex(AnalysisError, "MODEL_UNAVAILABLE"):
            analyze(self.audio, model_loader=missing, decoder=lambda *args: np.zeros(SAMPLE_RATE, dtype=np.float32))

    def test_decoder_error_is_not_silence(self):
        def broken(*args):
            raise AnalysisError("DECODE_FAILED")
        with self.assertRaisesRegex(AnalysisError, "DECODE_FAILED"):
            analyze(self.audio, decoder=broken)

    def test_invalid_scores_and_shapes_are_rejected(self):
        for scores in (np.zeros((1, 2)), np.full((1, 521), np.nan), np.full((1, 521), 1.1), np.zeros((0, 521))):
            with self.assertRaisesRegex(AnalysisError, "INVALID_MODEL_OUTPUT"):
                aggregate_scores(scores, self.labels, 1000, 0)

    def test_topk_and_candidate_limit_are_explicit_and_tail_is_clamped(self):
        scores = self.scores(12)
        for frame in range(12):
            scores[frame, frame * 4:frame * 4 + 4] = [0.9, 0.8, 0.7, 0.6]
        candidates, truncated = aggregate_scores(scores, self.labels, 5300, 0, max_candidates=4)
        self.assertEqual(4, len(candidates))
        self.assertTrue(truncated)
        self.assertTrue(all(item["endOffsetMs"] <= 5300 for item in candidates))
        self.assertFalse(any(item["classIndex"] % 4 == 3 for item in candidates))

    def test_invalid_offset_and_configuration_are_rejected(self):
        for arguments in ({"offset_ms": -1}, {"threshold": float("nan")}, {"silence_dbfs": 0}):
            with self.assertRaisesRegex(AnalysisError, "INVALID_INPUT"):
                analyze(self.audio, **arguments)


if __name__ == "__main__":
    unittest.main()
