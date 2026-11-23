import unittest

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
                return {"record": True, "alert": False}
            return {"requestId": 8}

        worker = ModelWorker("backend", "ai", "test-v1", "record", api)
        for second in range(60):
            item = batch(second)
            item["bvp"] = np.sin(2 * np.pi * 1.25 *
                                  (second + np.arange(64) / 64)).tolist()
            window = worker.assembler.accept(item)
        self.assertEqual(worker.process(window), {"requestId": 8})
        predict, event = calls[1][1], calls[2][1]
        self.assertEqual(predict["child_id"], "child_19")
        self.assertAlmostEqual(predict["window"]["hr_mean"], 75, delta=1)
        self.assertEqual(predict["request_id"], event["resultId"])
        self.assertEqual(event["detectedOffsetMs"], 62500)
        worker.event_policy = "alert"
        self.assertIsNone(worker.process(window))
        self.assertEqual(calls[-1][1]["request_id"], event["resultId"])

    def test_ended_session_does_not_infer(self):
        def api(base, path):
            return {"childId": 19, "status": "ENDED"}

        worker = ModelWorker("backend", "ai", "test-v1", "alert", api)
        self.assertIsNone(worker.process({"observationSessionId": 2}))
