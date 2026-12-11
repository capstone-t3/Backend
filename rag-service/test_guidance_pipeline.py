import unittest
import json
from pathlib import Path
from unittest.mock import Mock, patch
import guidance_pipeline as pipeline
from retrieval import collect_evidence, MissingEvidence, WhoRetriever
from guidance_service import CachedRetriever
from guidance_pipeline import situation_query


def chunk(key="WHO_1", required=None):
    return {"id": key, "text": "아이에게 충분한 시간을 주세요.", "metadata": {
        "source_title": "WHO CST", "source_url": "https://example.org/who.pdf",
        "pdf_pages": "[12]", "required_context_chunk_ids": required or [],
        "translation_status": "translation_draft", "production_ready": False}}


def ready():
    return {"status": "READY", "summary": "활동 전환 상황", "withheldReason": None, "questions": [],
            "candidates": [{"title": "기다리기", "description": "충분히 기다려 주세요.", "applicableWhen": "활동을 전환할 때",
                            "actions": ["정리 상자를 가리킨 뒤 잠시 기다립니다."], "say": "정리하자.",
                            "profileReferences": [], "rationale": "다음 행동을 보여주고 반응할 시간을 줍니다.",
                            "sources": [{"sourceType": "WHO_CST", "referenceId": "WHO_1", "quote": "충분한 시간을 주세요"}]}]}


def applicability(accepted=True):
    return {"assessments": [{"sourceType": "WHO_CST", "referenceId": "WHO_1",
                             "applicable": accepted, "reason": "현재 상황의 적용 조건 검토"}]}


class SituationPriorityTests(unittest.TestCase):
    @patch.object(pipeline, "structured_output")
    def test_confirmed_summary_can_generate_without_description_or_preference_action(self, call):
        observed = "마트에서 큰 음악이 나오자 아이가 귀를 막았다."
        candidate = ready()["candidates"][0]
        candidate.update(actions=["음악이 덜 들리는 곳으로 이동합니다.", "아이 곁에서 반응을 기다립니다.",
                                  "주변 사람에게 잠시 공간을 요청합니다."],
                         say="여기 있을까?", preferenceAction={"step": "헤드셋을 건넵니다.", "when": "AFTER"})
        call.side_effect = [
            {"observed": observed, "priority": "IMMEDIATE_DISCOMFORT", "possibleCause": None,
             "evidenceQuote": observed, "soundDistress": True, "confirmationQuestion": None},
            {"assessments": [
                {"sourceType": "WHO_CST", "referenceId": "WHO_1", "applicable": True, "reason": "공간 확보"},
                {"sourceType": "WHO_CST", "referenceId": pipeline.PUBLIC_DISTRESS_EVIDENCE["referenceId"],
                 "applicable": False, "reason": "추가 인용 없음"},
            ]},
            {"decisions": {"activities:0": {"decision": "USE", "reason": "조건부 선호"}}},
            {**ready(), "candidates": [candidate]}, {"approved": True, "reason": "확인된 요약 근거"},
        ]
        retriever = Mock()
        retriever.retrieve.return_value = ([chunk()], [])
        result = pipeline.generate(Mock(), "model", {
            "confirmedSituation": {"title": "마트", "detail": observed, "guardianContext": None},
            "expertInstructions": [], "responseHistory": [{"id": "1", "score": 1}],
            "childProfile": {"activities": ["헤드셋 착용"],
                             "behaviorTypes": ["ATTENTION", "ACCESS_TO_ITEM_OR_ACTIVITY"]},
        }, retriever)
        self.assertEqual("READY", result["status"])
        self.assertEqual(candidate["actions"], result["actionPlan"]["actions"])
        self.assertNotIn("activities:0", result["candidates"][0]["profileReferences"])
        self.assertIsNone(result["actionPlan"]["confirmationQuestion"])

    def test_internal_action_placeholder_is_removed_and_targets_are_remapped(self):
        candidate = ready()["candidates"][0]
        candidate.update(actions=["곁에 머뭅니다.", "PREPARE", "헤드셋을 건넵니다."],
                         prepare=None, profileAdaptations=[
                             {"profileId": "speechLevel:0", "target": "ACTION_2", "change": "placeholder"},
                             {"profileId": "supportMethods:0", "target": "ACTION_3", "change": "헤드셋 제안"},
                         ])
        formatted = pipeline.format_candidate(candidate, {"speechLevel:0": "짧은 말", "supportMethods:0": "헤드셋"})
        self.assertEqual(["곁에 머뭅니다.", "헤드셋을 건넵니다."], formatted["actions"])
        self.assertEqual("ACTION_2", formatted["profileAdaptations"][0]["target"])
        self.assertEqual(["supportMethods:0"], formatted["profileReferences"])
        self.assertNotIn("PREPARE", formatted["description"])

    @patch.object(pipeline, "structured_output")
    def test_tentative_reaction_to_unfamiliar_approach_can_get_an_action_plan(self, call):
        guardian = "시장에서 낯선 분이 말을 거니까 갑자기 당황한것 같아요"
        candidate = ready()["candidates"][0]
        candidate.update(actions=["보호자가 대신 짧게 답해 대화를 잠시 멈춥니다.", "아이 곁에서 반응할 시간을 줍니다."],
                         say="천천히 해도 돼.", sources=[])
        call.side_effect = [
            {"observed": guardian, "priority": "CLARIFY", "possibleCause": None, "evidenceQuote": None,
             "soundDistress": False, "confirmationQuestion": "낯선 사람 때문이 맞나요?"},
            {**ready(), "candidates": [candidate]}, {"approved": True, "reason": "원인 확정 없이 대화 부담을 줄임"},
        ]
        retriever = Mock()
        retriever.retrieve.return_value = ([], [])
        result = pipeline.generate(Mock(), "model", {
            "confirmedSituation": {"title": "시장", "detail": guardian, "guardianContext": guardian},
            "expertInstructions": [], "childProfile": {"behaviorTypes": ["SENSORY_AVOIDANCE"]},
        }, retriever)
        self.assertEqual("READY", result["status"])
        self.assertEqual("IMMEDIATE_DISCOMFORT", result["situationAssessment"]["priority"])
        self.assertEqual(candidate["actions"][0], result["actionPlan"]["actions"][0])
        self.assertIsNone(result["actionPlan"]["confirmationQuestion"])

    @patch.object(pipeline, "structured_output")
    def test_confirmed_request_without_sources_or_profile_can_be_supported(self, call):
        observed = "아이가 시계를 가리키며 달라고 했어요."
        candidate = ready()["candidates"][0]
        candidate.update(actions=["가리킨 시계가 맞는지 확인합니다.", "지금 보여 줄 수 있는지 짧게 알려 줍니다."],
                         say="이 시계 볼까?", sources=[])
        draft = {**ready(), "candidates": [candidate]}
        call.side_effect = [
            {"observed": observed, "priority": "EXPRESSED_REQUEST", "possibleCause": "시계를 보고 싶을 수 있어요.",
             "evidenceQuote": observed, "soundDistress": False, "confirmationQuestion": None},
            draft, {"approved": True, "reason": "원인과 관계없이 실제 요청을 확인할 수 있음"},
        ]
        retriever = Mock()
        retriever.retrieve.return_value = ([], [])
        result = pipeline.generate(Mock(), "model", {
            "confirmedSituation": {"title": "시계 요청", "detail": observed,
                                   "guardianContext": "시계가 보고 싶었던 것 같아요."},
            "expertInstructions": [], "childProfile": {"behaviorTypes": ["SENSORY_AVOIDANCE"]},
        }, retriever)
        self.assertEqual("READY", result["status"])
        self.assertEqual("OBSERVATION", result["guidanceBasis"])
        self.assertEqual([], result["candidates"][0]["sources"])
        self.assertEqual(candidate["actions"], result["actionPlan"]["actions"])

    @patch.object(pipeline, "structured_output")
    def test_current_signal_controls_priority_and_profile_changes_the_plan(self, call):
        cases = [
            ("마트에서 큰 음악이 나오자 귀를 막았다.", "IMMEDIATE_DISCOMFORT", True,
             "큰 음악이 불편했을 수 있습니다.", ["음악이 덜 들리는 곳으로 함께 이동합니다.",
              "가려는 방향을 손으로 보여 주고 따라올 시간을 줍니다."], "조용한 곳, 갈까?"),
            ("조용한 곳에서 장난감을 가리켰다.", "EXPRESSED_REQUEST", False,
             "가리킨 장난감을 원할 수 있습니다.", ["장난감을 함께 가리켜 원하는 물건이 맞는지 확인합니다.",
              "지금 쓸 수 있는지 알려 주고, 어렵다면 가능한 물건 하나를 보여 줍니다."], "이거 원해?"),
            ("큰 음악이 나오자 귀를 막으면서 장난감을 가리켰다.", "IMMEDIATE_DISCOMFORT", True,
             "소리가 불편하고 장난감도 원할 수 있습니다.", ["음악이 덜 들리는 곳으로 함께 이동합니다.",
              "장난감을 가리켜 원하는 것이 맞는지 확인합니다.",
              "지금 쓸 수 있는지 알려 주고, 어렵다면 가능한 물건 하나를 보여 줍니다."], "조용한 곳, 갈까?"),
        ]
        for observed, priority, sound, cause, actions, say in cases:
            with self.subTest(priority=priority, observed=observed):
                retriever = Mock()
                retriever.retrieve.return_value = ([], [])
                stages = []

                def model_response(client, model, schema, name, instructions, raw):
                    stages.append(name)
                    payload = json.loads(raw)
                    if name == "guidance_situation":
                        self.assertNotIn("childProfile", payload)
                        return {"observed": observed, "priority": priority, "possibleCause": cause,
                                "evidenceQuote": observed, "soundDistress": sound, "confirmationQuestion": None}
                    if name == "evidence_applicability":
                        return {"assessments": [{"sourceType": "WHO_CST", "referenceId": reference["referenceId"],
                                                 "applicable": False, "reason": "해당 조치의 적용 조건 불충족"}
                                                for reference in payload["evidence"]]}
                    if name == "profile_preference_applicability":
                        self.assertEqual(priority, payload["situationAssessment"]["priority"])
                        return {"decisions": {"activities:0": {
                            "decision": "USE" if sound else "EXCLUDE", "reason": "검증용 선호 판단"}}}
                    if name == "event_guidance":
                        self.assertEqual(priority, payload["situationAssessment"]["priority"])
                        self.assertEqual("EXCLUDE", payload["preferenceDecisions"]["activities:0"]["decision"])
                        self.assertIn("가리키기", payload["profileFacts"]["communicationMethods:0"])
                        candidate = {"title": "첫 행동", "applicableWhen": observed, "actions": actions, "say": say,
                                     "prepare": None, "whoPrinciple": "확인한 요청이나 불편에 반응합니다.",
                                     "additionalChecks": [], "rationale": "관찰된 행동을 먼저 지원합니다.",
                                     "sourceQuoteIds": [], "profileAdaptations": [
                                         {"profileId": "speechLevel:0", "target": "SAY", "change": say},
                                         {"profileId": "communicationMethods:0", "target": "ACTION_2", "change": actions[1]},
                                     ]}
                        return {"status": "READY", "withheldReason": None, "questions": [], "candidates": [candidate]}
                    self.assertEqual("guidance_review", name)
                    self.assertEqual(actions[0], payload["draft"]["candidates"][0]["actions"][0])
                    return {"approved": True, "reason": "현재 우선순위와 표현 방식 확인"}

                call.side_effect = model_response
                data = {"confirmedSituation": {"title": "관찰", "detail": "아이의 반응", "guardianContext": observed},
                        "expertInstructions": [],
                        "childProfile": {"behaviorTypes": ["SENSORY_AVOIDANCE", "ACCESS_TO_ITEM_OR_ACTIVITY"],
                                         "activities": ["노래 듣기"], "stimuli": ["큰 음악"],
                                         "speechLevel": "짧은 말", "communicationMethods": ["가리키기"]}}
                result = pipeline.generate(Mock(), "model", data, retriever)
                self.assertEqual("guidance_situation", stages[0])
                self.assertEqual(["profile_preference_applicability", "event_guidance", "guidance_review"], stages[-3:])
                self.assertEqual({"situationSummary": observed, "possibleCause": cause, "actions": actions, "say": say,
                                  "confirmationQuestion": None}, result["actionPlan"])

    @patch.object(pipeline, "structured_output")
    def test_unclear_situation_asks_before_retrieval_or_generation(self, call):
        question = "아이가 직전에 소리 쪽을 피했나요, 원하는 물건을 가리켰나요?"
        call.return_value = {"observed": "아이가 갑자기 울었다.", "priority": "CLARIFY",
                             "possibleCause": None, "evidenceQuote": None,
                             "soundDistress": False, "confirmationQuestion": question}
        retriever = Mock()
        result = pipeline.generate(Mock(), "model", {
            "confirmedSituation": {"title": "울음", "detail": "아이가 갑자기 울었다."},
            "expertInstructions": [], "environmentalAudio": {"candidates": [{"className": "Music"}]},
        }, retriever)
        self.assertEqual("WITHHELD", result["status"])
        self.assertEqual(question, result["actionPlan"]["confirmationQuestion"])
        self.assertEqual([], result["actionPlan"]["actions"])
        self.assertIsNone(result["actionPlan"]["possibleCause"])
        retriever.retrieve.assert_not_called()
        self.assertEqual(1, call.call_count)

    @patch.object(pipeline, "structured_output")
    def test_sound_candidate_cannot_ground_an_unconfirmed_cause(self, call):
        call.return_value = {"observed": "아이가 음악에 귀를 막았다.", "priority": "IMMEDIATE_DISCOMFORT",
                             "possibleCause": "음악이 불편했을 수 있습니다.", "evidenceQuote": "큰 음악",
                             "soundDistress": True, "confirmationQuestion": None}
        retriever = Mock()
        result = pipeline.generate(Mock(), "model", {
            "confirmedSituation": {"title": "울음", "detail": "아이가 갑자기 울었다."},
            "expertInstructions": [], "environmentalAudio": {"candidates": [{"className": "큰 음악"}]},
        }, retriever)
        self.assertEqual("WITHHELD", result["status"])
        self.assertIsNone(result["actionPlan"]["possibleCause"])
        self.assertIsNotNone(result["actionPlan"]["confirmationQuestion"])
        retriever.retrieve.assert_not_called()

    @patch.object(pipeline, "structured_output")
    def test_crying_alone_cannot_trigger_a_generic_plan(self, call):
        observed = "아이가 갑자기 울었다."
        call.return_value = {"observed": observed, "priority": "OTHER_OBSERVED_NEED",
                             "possibleCause": None, "evidenceQuote": observed,
                             "soundDistress": False, "confirmationQuestion": None}
        retriever = Mock()
        result = pipeline.generate(Mock(), "model", {
            "confirmedSituation": {"title": "울음", "detail": observed + " 직전 상황은 알 수 없다."},
            "expertInstructions": [],
        }, retriever)
        self.assertEqual("WITHHELD", result["status"])
        self.assertEqual(observed, result["actionPlan"]["situationSummary"])
        self.assertTrue(result["actionPlan"]["confirmationQuestion"])
        retriever.retrieve.assert_not_called()


class GuidanceTests(unittest.TestCase):
    def test_prefetch_result_is_reused_only_for_the_matching_query(self):
        class Retriever:
            def __init__(self):
                self.queries = []

            def retrieve(self, query):
                self.queries.append(query)
                return query

        retriever = Retriever()
        cached = CachedRetriever(retriever)
        draft = {"title": "놀이 전환", "detail": "놀이가 끝난 뒤 울음", "guardianContext": None}
        corrected = {**draft, "guardianContext": "정리 방송이 나온 직후 귀를 막았어요"}
        initial_query = situation_query(draft)
        corrected_query = situation_query(corrected)
        self.assertEqual(cached.retrieve(initial_query), cached.retrieve(initial_query))
        self.assertNotEqual(cached.retrieve(corrected_query), initial_query)
        self.assertEqual(retriever.queries, [initial_query, corrected_query])

    def setUp(self):
        self.data = {"confirmedSituation": {"title": "활동 전환", "detail": "활동 전환 중 기다리는 상황"},
                     "expertInstructions": [], "childProfile": {"avoidMethods": [{"method": "큰소리", "reason": "불편함"}]}}
        self.retriever = Mock()
        self.retriever.retrieve.return_value = ([chunk()], [{"chunkId": "WHO_1", "score": 4.2}])
        assessment = patch.object(pipeline, "assess_situation", return_value={
            "observed": "활동 전환 상황", "priority": "OTHER_OBSERVED_NEED",
            "possibleCause": None, "soundDistress": False, "confirmationQuestion": None,
        })
        assessment.start()
        self.addCleanup(assessment.stop)

    @patch.object(pipeline, "structured_output")
    def test_public_distress_uses_action_evidence_and_registered_profile(self, call):
        self.data["confirmedSituation"] = {"title": "마트에서 불편을 보임", "detail": "마트에서 울면서 귀를 막았다"}
        self.data["childProfile"]["discomfortSignals"] = ["낯선 장소에서 귀 막음"]
        self.data["childProfile"]["supportMethods"] = [
            {"method": "익숙한 헤드셋", "applicableSituation": "혼잡한 매장"}]
        record = pipeline.PUBLIC_DISTRESS_EVIDENCE
        assessment = applicability(False)
        assessment["assessments"].extend(applicability()["assessments"])
        assessment["assessments"][1]["referenceId"] = record["referenceId"]
        draft = ready()
        candidate = draft["candidates"][0]
        candidate.update(actions=["아동 곁에서 주변 사람에게 잠시 물러서 달라고 말합니다."],
                         say=None, profileReferences=["discomfortSignals:0"],
                         rationale="마트에서 나타난 귀 막음이 등록된 불편 신호와 일치합니다.")
        candidate.pop("sources")
        candidate["sourceQuoteIds"] = ["Q2"]
        call.side_effect = [assessment, draft, {"approved": True, "reason": "검토 완료"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual(["discomfortSignals:0"], result["candidates"][0]["profileReferences"])
        self.assertIn("물러서", result["candidates"][0]["description"])
        self.assertNotIn("헤드셋", result["candidates"][0]["description"])
        self.assertEqual(result["candidates"][0]["sources"], [
            {"sourceType": "WHO_CST", "referenceId": record["referenceId"],
             "quote": "아동에게 공간을 주되 가까이에 있습니다."}])

    def test_unknown_profile_fact_cannot_appear_in_response(self):
        candidate = ready()["candidates"][0]
        candidate["profileReferences"] = ["supportMethods:0"]
        with self.assertRaisesRegex(ValueError, "unknown profile reference"):
            pipeline.format_candidate(candidate, {})

    @patch.object(pipeline, "structured_output")
    def test_confirmed_sound_distress_overrides_song_use(self, call):
        facts = {"activities:0": "티니핑 노래 듣기"}
        call.return_value = {"decisions": {"activities:0": {"decision": "USE", "reason": "선호 활동"}}}
        quiet = {"confirmedSituation": {"title": "정리 전환", "detail": "조용한 집에서 정리한다."}}
        noisy = {"confirmedSituation": {"title": "마트 방송", "detail": "큰 소리에 귀를 막고 울었다."}}
        self.assertEqual("USE", pipeline.assess_preferences(None, "model", quiet, facts)["activities:0"]["decision"])
        decision = pipeline.assess_preferences(None, "model", noisy, facts)
        self.assertEqual("EXCLUDE", decision["activities:0"]["decision"])
        self.assertIn("소리 자극", decision["activities:0"]["reason"])

    def test_preference_must_change_a_real_preparation_or_action(self):
        candidate = ready()["candidates"][0]
        candidate.update(prepare=None, whoPrinciple="전환 전에 예고합니다.", additionalChecks=[],
                         profileAdaptations=[{"profileId": "activities:0", "target": "SAY", "change": "노래를 언급함"}])
        facts = {"activities:0": "티니핑 노래 듣기"}
        use = {"activities:0": {"decision": "USE", "reason": "전환 신호"}}
        with self.assertRaisesRegex(ValueError, "preference must change preparation or action"):
            pipeline.format_candidate(candidate, facts, use)
        candidate["profileAdaptations"][0]["target"] = "ACTION_2"
        with self.assertRaisesRegex(ValueError, "invalid profile adaptation"):
            pipeline.format_candidate(candidate, facts, use)

    @patch.object(pipeline, "structured_output")
    def test_selected_song_follows_the_initial_action(self, call):
        self.data["childProfile"]["activities"] = ["티니핑 노래 듣기"]
        draft = ready()
        candidate = draft["candidates"][0]
        candidate.update(prepare="휴대폰 준비", whoPrinciple="전환을 짧게 안내합니다.", additionalChecks=[],
                         profileAdaptations=[], preferenceAction={"when": "AFTER",
                         "step": "등록된 선호를 전환 신호로 활용합니다."})
        call.side_effect = [
            applicability(),
            {"decisions": {"activities:0": {"decision": "USE", "reason": "익숙한 전환 신호"}}},
            draft,
            {"approved": True, "reason": "등록된 선호와 적용 조건 확인"},
        ]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        selected = result["candidates"][0]
        self.assertIn("정리 상자", selected["actions"][0])
        self.assertIn("아이가 원하고 재생할 기기가 있으면", selected["actions"][1])
        self.assertIn("작은 소리로 잠깐 재생", selected["actions"][1])
        self.assertEqual(["activities:0"], selected["profileReferences"])
        self.assertEqual("ACTION_2", selected["profileAdaptations"][0]["target"])

    @patch.object(pipeline, "structured_output")
    def test_catalog_video_is_optional_and_requires_separate_review_approval(self, call):
        self.data["childProfile"]["activities"] = ["팽이 돌리기"]
        for approved in (True, False):
            draft = ready()
            draft["candidates"][0].update(
                prepare=None, whoPrinciple="활동을 짧게 예고합니다.", additionalChecks=[],
                profileAdaptations=[], preferenceAction={"when": "AFTER", "step": "팽이를 짧게 돌려 봅니다."})
            call.side_effect = [applicability(),
                                {"decisions": {"activities:0": {"decision": "USE", "reason": "선호 확인"}}},
                                draft, {"approved": True, "reason": "검토 완료", "videoAppropriate": approved}]
            result = pipeline.generate(Mock(), "model", self.data, self.retriever)
            self.assertEqual("READY", result["status"])
            self.assertEqual("eaN5Wij6DkU" if approved else None, result["candidates"][0].get("youtubeVideoId"))

    @patch.object(pipeline, "structured_output")
    def test_ready_uses_profile_and_metadata_with_separate_review(self, call):
        call.side_effect = [applicability(), ready(), {"approved": True, "reason": "제공 근거와 적용 조건 확인"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("READY", result["status"])
        self.assertEqual([12], result["evidence"][0]["pdfPages"])
        self.assertIn("avoidMethods", call.call_args_list[0].args[-1])
        self.assertEqual(3, call.call_count)

    @patch.object(pipeline, "structured_output")
    def test_retries_only_drafting_when_internal_action_marker_leaks(self, call):
        invalid = ready()
        invalid["candidates"][0]["say"] = "ACTION_2"
        call.side_effect = [applicability(), invalid, ready(), {"approved": True, "reason": "검토 완료"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("READY", result["status"])
        self.retriever.retrieve.assert_called_once()
        self.assertEqual(["evidence_applicability", "event_guidance", "event_guidance", "guidance_review"],
                         [request.args[3] for request in call.call_args_list])

    @patch.object(pipeline, "structured_output")
    def test_reused_helpful_rating_requires_one_candidate_and_review(self, call):
        self.data["responseHistory"] = [{"id": "12", "score": 1, "title": "기다리기",
                                        "situation": "놀이 정리"}]
        draft = ready()
        draft["reusedHelpfulRatingId"] = "12"
        call.side_effect = [applicability(), draft, {"approved": True, "reason": "현재에도 적용 가능"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("12", result["reusedHelpfulRatingId"])
        self.assertEqual(1, len(result["candidates"]))
        self.assertIn("과거 긍정 평가", call.call_args.args[-2])
        draft = ready()
        draft["reusedHelpfulRatingId"] = "12"
        draft["candidates"].append(ready()["candidates"][0])
        call.side_effect = [applicability(), draft, draft]
        with self.assertRaisesRegex(ValueError, "history reuse requires one candidate"):
            pipeline.generate(Mock(), "model", self.data, self.retriever)
        call.side_effect = [applicability(), draft, ready(), {"approved": True, "reason": "검토 완료"}]
        recovered = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("READY", recovered["status"])
        self.assertNotIn("reusedHelpfulRatingId", recovered)

    @patch.object(pipeline, "structured_output")
    def test_unsupported_candidate_is_withheld_by_review(self, call):
        call.side_effect = [applicability(), ready(), {"approved": False, "reason": "지침 충돌"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("WITHHELD", result["status"])
        self.assertEqual([], result["candidates"])

    @patch.object(pipeline, "structured_output")
    def test_observation_only_uses_applicable_expert_without_searching_who(self, call):
        self.data["observationOnly"] = True
        self.data["expertInstructions"] = [{"referenceId": "SUPPORT_0", "method": "잠시 기다려 주세요.",
                                           "applicableSituation": "활동 전환 중"}]
        assessment = {"assessments": [{"sourceType": "EXPERT", "referenceId": "SUPPORT_0",
                                       "applicable": True, "reason": "활동 전환이 확인됨"}]}
        draft = ready()
        draft["candidates"][0]["sources"] = [{"sourceType": "EXPERT", "referenceId": "SUPPORT_0",
                                              "quote": "잠시 기다려 주세요"}]
        call.side_effect = [assessment, draft, {"approved": True, "reason": "지침 적용 조건이 관찰됨"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.retriever.retrieve.assert_not_called()
        self.assertEqual("EXPERT", result["candidates"][0]["sources"][0]["sourceType"])

    @patch.object(pipeline, "structured_output")
    def test_rechecks_lower_ranked_evidence_when_first_pass_has_no_applicable_sources(self, call):
        ranking = [{"chunkId": f"WHO_{number}", "score": 5 - number} for number in range(1, 5)]
        self.retriever.retrieve.return_value = ([chunk()], ranking)
        self.retriever.additional_evidence.return_value = [chunk("WHO_4")]
        second_assessment = applicability()
        second_assessment["assessments"][0]["referenceId"] = "WHO_4"
        draft = ready()
        draft["candidates"][0]["sources"][0]["referenceId"] = "WHO_4"
        call.side_effect = [applicability(False), second_assessment, draft,
                            {"approved": True, "reason": "낮은 순위의 후보가 현재 상황에 적용됨"}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.retriever.additional_evidence.assert_called_once_with(ranking, {"WHO_1"})
        self.assertEqual("READY", result["status"])
        self.assertEqual(["WHO_1", "WHO_4"], [item["referenceId"] for item in result["evidence"]])
        self.assertEqual([False, True], [item["applicable"] for item in result["applicability"]["assessments"]])

    @patch.object(pipeline, "structured_output")
    def test_irrelevant_top_ranked_chunks_do_not_trigger_generation(self, call):
        call.return_value = applicability(False)
        self.data["childProfile"] = {"favoriteActivities": ["음악"]}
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
        self.data["childProfile"] = {}
        self.retriever.retrieve.side_effect = MissingEvidence("missing")
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("WITHHELD", result["status"])
        call.assert_not_called()

    @patch.object(pipeline, "structured_output")
    def test_insufficient_situation_is_withheld_without_llm(self, call):
        self.data["observationOnly"] = True
        self.retriever.retrieve.return_value = ([], [])
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("WITHHELD", result["status"])
        call.assert_not_called()

    @patch.object(pipeline, "structured_output")
    def test_profile_guidance_without_applicable_who(self, call):
        self.data["childProfile"]["behaviorTypes"] = ["SENSORY_SEEKING"]
        self.data["childProfile"]["activities"] = ["팽이 돌리기"]
        self.data["confirmedSituation"] = {"title": "마트에서 활동 중단",
                                            "detail": "안내 방송에 귀를 막았다. 팽이는 없고 손잡이를 돌리려 한다."}
        draft = ready()
        candidate = draft["candidates"][0]
        candidate.pop("sources")
        quiet = "방송이 덜 들리는 쪽으로 아이와 함께 이동해 보세요."
        substitute = "아이가 계속 돌리고 싶어 하면 손에 있는 안전하고 조용한 물건을 돌려 볼 수 있게 건네세요."
        candidate.update(sourceQuoteIds=[], actions=[quiet], prepare=None, whoPrinciple="",
                         profileAdaptations=[{"profileId": "behaviorTypes:0", "target": "ACTION_2", "change": substitute}],
                         preferenceAction={"when": "AFTER", "step": substitute})
        # The preference also has an optional video, which the review can suppress.
        candidate["whoPrinciple"] = "현재 관찰과 등록된 활동을 바탕으로 제안합니다."
        assessment = applicability(False)
        assessment["assessments"].append({"sourceType": "WHO_CST",
                                           "referenceId": pipeline.PUBLIC_DISTRESS_EVIDENCE["referenceId"],
                                           "applicable": False, "reason": "반응이 매우 강하다는 단서 부족"})
        call.side_effect = [assessment,
                            {"decisions": {"activities:0": {"decision": "USE", "reason": "회전 대안"}}},
                            draft, {"approved": True, "reason": "프로필 기반 검토", "videoAppropriate": False}]
        result = pipeline.generate(Mock(), "model", self.data, self.retriever)
        self.assertEqual("PROFILE", result["guidanceBasis"])
        self.assertEqual([], result["candidates"][0]["sources"])
        self.assertEqual([quiet, substitute], result["candidates"][0]["actions"])
        self.assertEqual(["behaviorTypes:0", "activities:0"], result["candidates"][0]["profileReferences"])
        payload = json.loads(call.call_args_list[2].args[-1])
        self.assertEqual("SENSORY_SEEKING", payload["profileFacts"]["behaviorTypes:0"])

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
