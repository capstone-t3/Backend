import json
import unittest
from types import SimpleNamespace
from unittest.mock import Mock
from situation import infer_situation


class SituationTests(unittest.TestCase):
    def client(self, evidence, insufficient=False):
        client = Mock()
        client.responses.create.return_value = SimpleNamespace(status="completed", output_text=json.dumps({
            "title": "상황 추정", "detail": "관찰 가능한 발화만 정리", "evidence": evidence,
            "insufficientInformation": insufficient, "insufficiencyReason": "정보 부족" if insufficient else None,
        }, ensure_ascii=False))
        return client

    def test_incident_quotes_and_parent_corrections_have_distinct_sources(self):
        client = self.client([{"source": "INCIDENT_TRANSCRIPT", "quote": "더 할래"},
                              {"source": "GUARDIAN_DESCRIPTION", "quote": "장난감이 고장났어요"}])
        result = infer_situation(client, {"text": "더 할래"}, "장난감이 고장났어요", "gpt-5.6-luna")
        self.assertEqual(2, len(result["evidence"]))
        options = client.responses.create.call_args.kwargs
        self.assertEqual({"effort": "none"}, options["reasoning"])
        self.assertFalse(options["store"])
        self.assertNotIn("tools", options)

    def test_invented_quote_or_wrong_source_is_rejected(self):
        for source, quote in [("INCIDENT_TRANSCRIPT", "아이의 말"), ("GUARDIAN_DESCRIPTION", "더 할래")]:
            with self.assertRaises(ValueError):
                infer_situation(self.client([{"source": source, "quote": quote}]), {"text": "더 할래"}, "다른 설명", "test-model")

    def test_no_speech_can_be_information_insufficient_not_a_transport_failure(self):
        result = infer_situation(self.client([], True), {"text": ""}, None, "test-model")
        self.assertTrue(result["insufficientInformation"])
        self.assertEqual([], result["evidence"])

    def test_sufficient_context_requires_evidence(self):
        with self.assertRaises(ValueError):
            infer_situation(self.client([]), {"text": "더 할래"}, None, "test-model")

    def test_refusal_is_not_information_insufficient(self):
        client = Mock()
        client.responses.create.return_value = SimpleNamespace(status="completed", output_text="")
        with self.assertRaises(RuntimeError):
            infer_situation(client, {"text": "더 할래"}, None, "test-model")


if __name__ == "__main__":
    unittest.main()
