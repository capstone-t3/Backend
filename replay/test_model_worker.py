import unittest
from unittest.mock import patch

import numpy as np

from model_worker import ModelWorker
from test_model_windows import batch


class ModelWorkerTests(unittest.TestCase):
    def test_assembled_window_uses_session_child_and_reports_matching_policy(self):
        calls = []

        def api(base, path, body=None, **kwargs):
            calls.append((path, body))
            if path == "/sessions/2":
                return {"childId": 19, "status": "OBSERVING"}
            if path == "/predict":
                return {"status": "classified", "prob_stress": 0.8, "record": True, "alert": True}
            return {"requestId": 8}

        worker = ModelWorker("backend", "ai", "test-v1", api)
        for second in range(60):
            item = batch(second)
            item["bvp"] = np.sin(2 * np.pi * 1.25 *
                                  (second + np.arange(64) / 64)).tolist()
            window = worker.assembler.accept(item)
        self.assertIsNone(worker.process(window))
        predict = calls[1][1]
        self.assertEqual(predict["child_id"], "child_19")
        self.assertAlmostEqual(predict["window"]["hr_mean"], 75, delta=1)
        self.assertEqual(len(calls), 2)

    @patch("model_worker.extract_features", return_value={})
    def test_warmup_gap_low_scores_and_one_incident_per_alert_run(self, extract):
        events = []
        score = 0.8
        status = "classified"

        def api(base, path, body=None, **kwargs):
            if path.startswith("/sessions/"):
                return {"childId": 19, "status": "OBSERVING"}
            if path == "/predict":
                return {"status": status, "prob_stress": score, "record": True}
            events.append(body)
            return {"requestId": len(events)}

        worker = ModelWorker("backend", "ai", "test-v1", api)

        def process(start, sensor="source"):
            return worker.process({"observationSessionId": 2, "sensorSessionId": sensor, "subjectId": "S2",
                                   "windowStartOffsetMs": start, "windowEndOffsetMs": start + 60000})

        self.assertIsNone(process(0))
        self.assertIsNone(process(60000))
        self.assertEqual(process(120000), {"requestId": 1})
        self.assertIsNone(process(180000))
        score = 0.799
        self.assertIsNone(process(240000))
        score = 0.9
        self.assertIsNone(process(300000))
        self.assertIsNone(process(360000, "different"))
        self.assertIsNone(process(420000))
        status, score = "normal", None
        self.assertIsNone(process(480000))
        status, score = "classified", 0.8
        self.assertIsNone(process(540000))
        self.assertEqual(process(600000), {"requestId": 2})
        self.assertEqual([event["detectedOffsetMs"] for event in events], [180000, 660000])

    def test_ended_session_does_not_infer(self):
        def api(base, path):
            return {"childId": 19, "status": "ENDED"}

        worker = ModelWorker("backend", "ai", "test-v1", api)
        self.assertIsNone(worker.process({"observationSessionId": 2}))
