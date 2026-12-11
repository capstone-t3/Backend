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
            "confirmationQuestion": None,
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
        self.assertEqual(1600, options["max_output_tokens"])

    def test_invented_quote_or_wrong_source_is_rejected(self):
        for source, quote in [("INCIDENT_TRANSCRIPT", "아이의 말"), ("GUARDIAN_DESCRIPTION", "더 할래")]:
            with self.assertRaises(ValueError):
                infer_situation(self.client([{"source": source, "quote": quote}]), {"text": "더 할래"}, "다른 설명", "test-model")

    def test_no_speech_can_be_information_insufficient_not_a_transport_failure(self):
        result = infer_situation(self.client([], True), {"text": ""}, None, "test-model")
        self.assertTrue(result["insufficientInformation"])
        self.assertEqual([], result["evidence"])

    def test_observed_dialogue_is_a_draft_even_when_the_trigger_is_unknown(self):
        transcript = {"text": "지수야 이거 봐. 닭 날개야."}
        client = self.client([{"source": "INCIDENT_TRANSCRIPT", "quote": "닭 날개야"}], insufficient=True)
        draft = infer_situation(client, transcript, None, "test-model")
        self.assertFalse(draft["insufficientInformation"])
        self.assertIsNone(draft["insufficiencyReason"])
        self.assertIn("추가하고 싶은 내용", draft["confirmationQuestion"])

        description = "아이는 낯선 어른을 만난 뒤 불편해했어요."
        client = self.client([{"source": "GUARDIAN_DESCRIPTION", "quote": description}])
        response = client.responses.create.return_value
        summary = json.loads(response.output_text)
        summary["detail"] = "보호자 설명에 따르면 " + description
        response.output_text = json.dumps(summary)
        corrected = infer_situation(client, transcript, description, "test-model")
        payload = json.loads(client.responses.create.call_args.kwargs["input"][0]["content"])
        self.assertEqual(description, payload["guardianDescription"])
        self.assertIn("낯선 어른", corrected["detail"])
        self.assertFalse(corrected["insufficientInformation"])

    def test_sufficient_context_requires_evidence(self):
        with self.assertRaises(ValueError):
            infer_situation(self.client([]), {"text": "더 할래"}, None, "test-model")

    def test_refusal_is_not_information_insufficient(self):
        client = Mock()
        client.responses.create.return_value = SimpleNamespace(status="completed", output_text="")
        with self.assertRaises(RuntimeError):
            infer_situation(client, {"text": "더 할래"}, None, "test-model")

    def test_environmental_candidates_are_passed_as_uncertain_evidence(self):
        environment = {"status": "ANALYZED", "candidates": [{"className": "Whistling", "score": 0.8,
                      "startOffsetMs": 30000, "endOffsetMs": 30960},
                      {"className": "Whistling", "score": 0.5}], "scoreMeaning": "MODEL_ACTIVATION_NOT_PROBABILITY"}
        client = self.client([{"source": "ENVIRONMENTAL_AUDIO", "quote": "Whistling"}])
        result = infer_situation(client, {"text": "더 할래"}, None, "test-model", environment)
        self.assertEqual("ENVIRONMENTAL_AUDIO", result["evidence"][0]["source"])
        payload = json.loads(client.responses.create.call_args.kwargs["input"][0]["content"])
        self.assertEqual({"status": "ANALYZED", "candidates": [{"className": "Whistling", "score": 0.8}]},
                         payload["environmentalAudio"])
        self.assertNotIn("incidentSegments", payload)

    def test_failed_silence_and_unknown_sound_cannot_be_cited_as_observed_sound(self):
        for environment in (None, {"status": "FAILED", "candidates": []}, {"status": "SILENCE", "candidates": []},
                            {"status": "ANALYZED", "candidates": [{"className": "Speech"}]}):
            with self.assertRaises(ValueError):
                infer_situation(self.client([{"source": "ENVIRONMENTAL_AUDIO", "quote": "Whistling"}]),
                                {"text": "더 할래"}, None, "test-model", environment)

    def test_environment_only_requires_insufficient_information(self):
        environment = {"status": "ANALYZED", "candidates": [{"className": "Speech"}]}
        with self.assertRaises(ValueError):
            infer_situation(self.client([{"source": "ENVIRONMENTAL_AUDIO", "quote": "Speech"}]),
                            {"text": ""}, None, "test-model", environment)

    def test_music_and_cry_like_sounds_get_an_observation_without_claiming_a_cause(self):
        client = Mock()
        sounds = {"status": "ANALYZED", "candidates": [
            {"className": "Music", "score": 0.74}, {"className": "Crying, sobbing", "score": 0.61},
            {"className": "Car", "score": 0.11}]}
        result = infer_situation(client, {"text": ""}, None, "test-model", sounds)
        self.assertIn("음악, 울음처럼 들리는 소리", result["detail"])
        self.assertEqual(["Music", "Crying, sobbing"], [item["quote"] for item in result["evidence"]])
        self.assertTrue(result["insufficientInformation"])
        client.responses.create.assert_not_called()

    def test_technical_text_is_kept_out_of_parent_summary(self):
        client = self.client([{"source": "ENVIRONMENTAL_AUDIO", "quote": "Whistling"}])
        response = client.responses.create.return_value
        result = json.loads(response.output_text)
        result.update(title="실랑이 상황", detail="UNKNOWN 30000ms Whistling")
        response.output_text = json.dumps(result)
        env = {"status": "ANALYZED", "candidates": [{"className": "Whistling"}]}
        out = infer_situation(client, {"text": "더 할래"}, None, "test-model", env)
        self.assertEqual("녹음에서 확인한 내용", out["title"])
        self.assertNotIn("UNKNOWN", out["detail"])
        self.assertNotIn("uncertainty", out)
        self.assertEqual("Whistling", out["evidence"][0]["quote"])

    def test_distant_dialogue_and_sound_are_not_supplied_to_summary(self):
        client = self.client([{"source": "INCIDENT_TRANSCRIPT", "quote": "더 할래"}])
        summary = client.responses.create.return_value
        client.responses.create.side_effect = [
            SimpleNamespace(status="completed", output_text='{"group":0}'), summary]
        incident = {"text": "더 할래 택배가 왔어요", "segments": [
            {"text": "더 할래", "startOffsetMs": 1000, "endOffsetMs": 1600},
            {"text": "택배가 왔어요", "startOffsetMs": 40000, "endOffsetMs": 40500}]}
        env = {"status": "ANALYZED", "candidates": [
            {"className": "Whistling", "startOffsetMs": 40000, "endOffsetMs": 40500}]}
        infer_situation(client, incident, None, "test-model", env)
        payload = json.loads(client.responses.create.call_args.kwargs["input"][0]["content"])
        self.assertEqual("더 할래", payload["incidentTranscript"])
        self.assertEqual([], payload["environmentalAudio"]["candidates"])

    def test_broadcast_closing_is_removed_from_mixed_dialogue_and_sound_is_grouped(self):
        client = self.client([{"source": "INCIDENT_TRANSCRIPT", "quote": "더 할래"}])
        summary = client.responses.create.return_value
        client.responses.create.side_effect = [
            SimpleNamespace(status="completed", output_text='{"group":0}'), summary]
        incident = {"text": "이제 정리하자. 더 할래. 시청해주셔서 감사합니다. 내일 배송됩니다.",
                    "segments": [
                        {"text": "이제 정리하자. 더 할래. 시청해주셔서 감사합니다.", "startOffsetMs": 1000, "endOffsetMs": 3000},
                        {"text": "내일 배송됩니다.", "startOffsetMs": 22000, "endOffsetMs": 23000}]}
        environment = {"status": "ANALYZED", "candidates": [
            {"className": "Crying, sobbing", "score": 0.67, "startOffsetMs": 2600, "endOffsetMs": 3500},
            {"className": "Music", "score": 0.96, "startOffsetMs": 22400, "endOffsetMs": 22900}]}
        infer_situation(client, incident, None, "test-model", environment)
        selection, generation = [json.loads(call.kwargs["input"][0]["content"])
                                 for call in client.responses.create.call_args_list]
        self.assertEqual(["이제 정리하자. 더 할래"], selection["groups"][0]["speech"])
        self.assertEqual("Crying, sobbing", selection["groups"][0]["nearbySounds"]["candidates"][0]["className"])
        self.assertEqual("Music", selection["groups"][1]["nearbySounds"]["candidates"][0]["className"])
        self.assertNotIn("감사합니다", generation["incidentTranscript"])
        self.assertNotIn("배송됩니다", generation["incidentTranscript"])

    def test_broadcast_closing_alone_does_not_become_situation_evidence(self):
        line = "시청해 주셔서 감사합니다."
        client = self.client([{"source": "INCIDENT_TRANSCRIPT", "quote": line}])
        with self.assertRaises(ValueError):
            infer_situation(client, {"text": line}, None, "test-model")

    def test_unverified_same_speaker_claim_uses_neutral_observation(self):
        client = self.client([{"source": "INCIDENT_TRANSCRIPT", "quote": "더 할래"}])
        response = client.responses.create.return_value
        draft = json.loads(response.output_text)
        draft["detail"] = "한 화자가 더 할래라고 말했습니다."
        response.output_text = json.dumps(draft)
        out = infer_situation(client, {"text": "더 할래"}, None, "test-model")
        self.assertEqual("녹음에서 “더 할래”라는 말이 들립니다.", out["detail"])


if __name__ == "__main__":
    unittest.main()
