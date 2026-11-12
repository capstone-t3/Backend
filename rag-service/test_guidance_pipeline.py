import unittest
import json
from pathlib import Path
from unittest.mock import Mock, patch
import guidance_pipeline as pipeline
from retrieval import collect_evidence, MissingEvidence, WhoRetriever


def chunk(key="WHO_1", required=None):
    return {"id": key, "text": "아이에게 충분한 시간을 주세요.", "metadata": {
        "source_title": "WHO CST", "source_url": "https://example.org/who.pdf",
        "pdf_pages": "[12]", "required_context_chunk_ids": required or [],
        "translation_status": "translation_draft", "production_ready": False}}


def ready():
    return {"status": "READY", "summary": "활동 전환 상황", "withheldReason": None, "questions": [],
            "candidates": [{"title": "기다리기", "description": "충분히 기다려 주세요.", "applicableWhen": "활동을 전환할 때",
                            "sources": [{"sourceType": "WHO_CST", "referenceId": "WHO_1", "quote": "충분한 시간을 주세요"}]}]}


def applicability(accepted=True):
    return {"assessments": [{"sourceType": "WHO_CST", "referenceId": "WHO_1",
                             "applicable": accepted, "reason": "현재 상황의 적용 조건 검토"}]}


class GuidanceTests(unittest.TestCase):
    def setUp(self):
        self.data = {"confirmedSituation": {"title": "활동 전환", "detail": "활동 전환 중 기다리는 상황"},
                     "expertInstructions": [], "childProfile": {"avoidMethods": [{"method": "큰소리", "reason": "불편함"}]}}
        self.retriever = Mock()
        self.retriever.retrieve.return_value = ([chunk()], [{"chunkId": "WHO_1", "score": 4.2}])

    @patch.object(pipeline, "structured_output")
    def test_ready_uses_profile_and_metadata_with_separate_review(self, call):
        call.side_effect = [applicability(), ready(), {"approved": True, "reason": "제공 근거와 적용 조건 확인"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("READY", result["status"])
        self.assertEqual([12], result["evidence"][0]["pdfPages"])
        self.assertIn("avoidMethods", call.call_args_list[0].args[-1])
        self.assertEqual(3, call.call_count)

    @patch.object(pipeline, "structured_output")
    def test_unsupported_candidate_is_withheld_by_review(self, call):
        call.side_effect = [applicability(), ready(), {"approved": False, "reason": "지침 충돌"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("WITHHELD", result["status"])
        self.assertEqual([], result["candidates"])

    @patch.object(pipeline, "structured_output")
    def test_irrelevant_top_ranked_chunks_do_not_trigger_generation(self, call):
        call.return_value = applicability(False)
        self.data["childProfile"]["favoriteActivities"] = ["음악"]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("WITHHELD", result["status"])
        self.assertEqual(1, call.call_count)
        self.assertFalse(result["applicability"]["assessments"][0]["applicable"])

    @patch.object(pipeline, "structured_output")
    def test_incomplete_or_duplicate_assessment_is_processing_failure(self, call):
        for assessment in ([], applicability()["assessments"] * 2):
            call.return_value = {"assessments": assessment}
            with self.assertRaises(ValueError):
                pipeline.generate(Mock(), "model", self.data, self.retriever)

    @patch.object(pipeline, "structured_output")
    def test_raw_rejected_transcription_never_reaches_llm(self, call):
        self.data["incidentTranscript"] = {"text": "소리가 커요", "segments": [],
                                           "rawText": "삭제된 원문", "rawSegments": [{"text": "삭제된 원문"}]}
        call.side_effect = [applicability(), ready(), {"approved": True, "reason": "검토 완료"}]
        pipeline.generate(Mock(), "model", self.data, self.retriever)
        for request in call.call_args_list:
            self.assertNotIn("삭제된 원문", request.args[-1])

    @patch.object(pipeline, "structured_output")
    def test_candidate_cannot_cite_rejected_chunk_even_with_a_real_quote(self, call):
        self.retriever.retrieve.return_value = ([chunk(), chunk("WHO_2")], [])
        assessment = applicability(False)
        assessment["assessments"].append({"sourceType": "WHO_CST", "referenceId": "WHO_2",
                                           "applicable": True, "reason": "적용 조건 확인"})
        call.side_effect = [assessment, ready()]
        with self.assertRaisesRegex(ValueError, "inapplicable"):
            pipeline.generate(Mock(), "model", self.data, self.retriever)

    def test_attached_corpus_keeps_unique_ids_pages_urls_and_required_links(self):
        path = Path(__file__).parent / "data" / "chunks_bilingual.jsonl"
        chunks = [json.loads(line) for line in path.read_text(encoding="utf-8-sig").splitlines() if line.strip()]
        ids = {item["chunk_id"] for item in chunks}
        indexed_ids = {item["chunk_id"] for item in chunks if item["translation_status"] == "translation_draft"}
        self.assertEqual(len(chunks), len(ids))
        self.assertTrue(chunks)
        for item in chunks:
            self.assertTrue(item["original_text_en"].strip())
            self.assertTrue(item["translation_ko"].strip())
            self.assertTrue(item["pdf_pages"])
            self.assertTrue(item["source_url"].startswith("https://"))
            self.assertTrue(set(item["required_context_chunk_ids"]).issubset(ids))
            self.assertIn(item["translation_status"], {"translation_draft", "hold_for_review"})
            if item["translation_status"] == "translation_draft":
                self.assertTrue(set(item["required_context_chunk_ids"]).issubset(indexed_ids))
            self.assertFalse(item["production_ready"])

    @patch.object(pipeline, "structured_output")
    def test_expert_only_guidance_requires_applicable_expert(self, call):
        self.retriever.retrieve.return_value = ([], [])
        self.data["expertInstructions"] = [{"referenceId": "SUPPORT_0", "method": "기다리기",
                                            "applicableSituation": "활동 전환"}]
        draft = ready()
        draft["candidates"][0]["sources"] = [{"sourceType": "EXPERT", "referenceId": "SUPPORT_0", "quote": "기다리기"}]
        call.side_effect = [{"assessments": [{"sourceType": "EXPERT", "referenceId": "SUPPORT_0",
                              "applicable": True, "reason": "적용 상황 일치"}]}, draft,
                            {"approved": True, "reason": "전문가 지침 확인"}]
        self.assertEqual("READY", pipeline.generate(Mock(), "model", self.data, self.retriever)["status"])

    @patch.object(pipeline, "structured_output")
    def test_missing_required_evidence_prevents_llm(self, call):
        self.retriever.retrieve.side_effect = MissingEvidence("missing")
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("WITHHELD", result["status"])
        call.assert_not_called()

    @patch.object(pipeline, "structured_output")
    def test_no_retrieved_or_expert_evidence_is_withheld_without_llm(self, call):
        self.retriever.retrieve.return_value = ([], [])
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("WITHHELD", result["status"])
        call.assert_not_called()

    def test_fabricated_reference_and_quote_are_rejected(self):
        evidence = pipeline.evidence_metadata([chunk()])
        for field, value in (("referenceId", "FAKE"), ("quote", "근거에 없는 방법"), ("sourceType", "OTHER")):
            draft = ready()
            draft["candidates"][0]["sources"][0][field] = value
            with self.assertRaises(ValueError):
                pipeline.validate_result(draft, evidence, [])

    def test_expert_citation_must_be_from_profile(self):
        draft = ready()
        draft["candidates"][0]["sources"] = [{"sourceType": "EXPERT", "referenceId": "SUPPORT_0", "quote": "기다리기"}]
        experts = [{"referenceId": "SUPPORT_0", "method": "기다리기", "applicableSituation": "활동 전환"}]
        pipeline.validate_result(draft, [], experts)
        with self.assertRaises(ValueError):
            pipeline.validate_result(draft, [], [])

    def test_candidate_and_withheld_invariants(self):
        for mutate in (lambda x: x.update(candidates=x["candidates"] * 4),
                       lambda x: x.update(status="WITHHELD", withheldReason="근거 부족"),
                       lambda x: x.update(questions=["확인 필요"]),
                       lambda x: x["candidates"][0].update(sources=[])):
            draft = ready()
            mutate(draft)
            with self.assertRaises(ValueError):
                pipeline.validate_result(draft, pipeline.evidence_metadata([chunk()]), [])

    def test_closure_handles_cycles_and_missing_chunks(self):
        chunks = {"A": chunk("A", ["B"]), "B": chunk("B", ["A"])}
        self.assertEqual(["A", "B"], [x["id"] for x in collect_evidence(chunks, ["A"])])
        del chunks["B"]
        with self.assertRaises(MissingEvidence):
            collect_evidence(chunks, ["A"])

    def test_pdf_and_translation_metadata_are_required(self):
        for field, value in (("pdf_pages", "[]"), ("production_ready", True), ("translation_status", "reviewed")):
            source = chunk()
            source["metadata"][field] = value
            with self.assertRaises(ValueError):
                pipeline.evidence_metadata([source])

    def test_search_uses_top20_then_reranks_top3(self):
        retriever = WhoRetriever.__new__(WhoRetriever)
        retriever.chunks = {str(i): chunk(str(i)) for i in range(25)}
        retriever.collection = Mock()
        retriever.collection.query.return_value = {"ids": [[str(i) for i in range(20)]]}
        retriever.embedder = Mock(max_seq_length=100)
        retriever.embedder.tokenizer.return_value = {"input_ids": [1, 2]}
        retriever.embedder.encode.return_value.tolist.return_value = [[1.0]]
        retriever.reranker = Mock()
        retriever.reranker.tokenizer.return_value = {"input_ids": [1, 2]}
        retriever.reranker.predict.return_value = list(range(20))
        selected, ranking = retriever.search("상황")
        self.assertEqual(["19", "18", "17"], selected)
        self.assertEqual(20, retriever.collection.query.call_args.kwargs["n_results"])
        self.assertEqual(20, len(ranking))


if __name__ == "__main__":
    unittest.main()
