"""highlight.select 단위 테스트 (unittest). 가짜 데이터만 사용, 파일을 쓰지 않음.
실행: python -m unittest discover -s audio-analysis -p test_highlight.py
※ 실제 모델 출력이 아니라 저장소 테스트 코드에서 확인한 형식을 흉내 낸 것. 실제 샘플이 생기면 다시 맞출 것.
"""
import codecs
import io
import json
import os
import subprocess
import sys
import unittest

from highlight import main, select

CS, CE = 600000, 900000   # 5분 클립, 끝(CE)이 감지 시각


def trans(segs, status="TRANSCRIBED", cs=CS, ce=CE):
    return {"model": "whisper-1", "status": status, "timebase": "SESSION_RELATIVE", "clipStartOffsetMs": cs, "clipEndOffsetMs": ce,
            "segments": [{"text": t, "speaker": "UNKNOWN", "startOffsetMs": s, "endOffsetMs": e} for t, s, e in segs]}


def env(cands, status="ANALYZED", cs=CS, ce=CE):
    return {"model": "yamnet/1", "status": status, "clipStartOffsetMs": cs, "clipEndOffsetMs": ce,
            "candidates": [{"className": c, "startOffsetMs": s, "endOffsetMs": e, "score": sc} for c, s, e, sc in cands]}


def res(speech=(), sound=(), insufficient=False):
    ev = [{"source": "INCIDENT_TRANSCRIPT", "quote": q} for q in speech] + [{"source": "ENVIRONMENTAL_AUDIO", "quote": q} for q in sound]
    return {"insufficientInformation": insufficient, "evidence": ev}


def types(out):
    return [r["type"] for r in out["highlight"]["reasons"]]


class HighlightTest(unittest.TestCase):
    def inside_clip(self, out, cs=CS, ce=CE):
        h = out["highlight"]
        self.assertGreaterEqual(h["startOffsetMs"], cs)
        self.assertLessEqual(h["endOffsetMs"], ce)
        self.assertLess(h["startOffsetMs"], h["endOffsetMs"])

    def test_evidence_cry_and_nearby_speech_are_one_highlight(self):
        out = select(trans([("그만 해", 700000, 702000), ("싫어 싫어", 703000, 705000), ("이제 가자", 706000, 708000), ("숙제 해야지", 850000, 853000)]),
                     env([("Crying, sobbing", 704000, 710000, 0.7), ("Screaming", 860000, 862000, 0.4)]), res(speech=["싫어 싫어"]))
        self.assertEqual(out["status"], "OK")
        h = out["highlight"]
        self.assertTrue(698000 <= h["startOffsetMs"] <= 701000)
        self.assertGreaterEqual(h["endOffsetMs"], 710000)
        self.assertIn("EVIDENCE_SPEECH", types(out))
        self.assertIn("NEARBY_SPEECH", types(out))
        self.inside_clip(out)

    def test_sound_candidate_when_no_evidence(self):
        out = select(trans([]), env([("Screaming", 780000, 784000, 0.8)]), res(insufficient=True))
        self.assertEqual(out["status"], "OK")
        self.assertEqual(out["highlight"]["reasons"][0]["label"], "비명소리 후보")

    def test_env_failed_still_uses_stt_evidence(self):
        out = select(trans([("안 먹어", 640000, 642000), ("먹기 싫어", 643000, 646000)]), env([], status="FAILED"), res(speech=["먹기 싫어"]))
        self.assertEqual(out["status"], "OK")
        self.assertTrue(638000 <= out["highlight"]["startOffsetMs"] <= 641000)

    def test_evidence_beats_cry_when_far_apart(self):
        out = select(trans([("자꾸 그래", 620000, 623000)]), env([("Crying, sobbing", 800000, 806000, 0.9)]), res(speech=["자꾸 그래"]))
        self.assertEqual(out["status"], "OK")
        self.assertEqual(out["highlight"]["reasons"][0]["type"], "EVIDENCE_SPEECH")

    def test_tie_prefers_later_cluster_closer_to_detection(self):
        out = select(trans([]), env([("Screaming", 650000, 653000, 0.8), ("Screaming", 850000, 853000, 0.8)]), res(insufficient=True))
        self.assertGreaterEqual(out["highlight"]["startOffsetMs"], 840000)

    # ---- 인용 매칭 (실제 evidence 형식) ----
    def test_partial_quote_of_one_segment(self):
        out = select(trans([("나 싫어 이제 가자", 700000, 704000)]), env([]), res(speech=["싫어"]))
        self.assertIn("EVIDENCE_SPEECH", types(out))

    def test_quote_spanning_two_segments(self):
        out = select(trans([("싫어 싫어", 700000, 702000), ("이제 가자", 702500, 704000), ("딴 이야기", 800000, 802000)]), env([]),
                     res(speech=["싫어 싫어 이제 가자"]))
        ev = [r for r in out["highlight"]["reasons"] if r["type"] == "EVIDENCE_SPEECH"]
        self.assertEqual(len(ev), 2)
        self.assertLess(out["highlight"]["endOffsetMs"], 800000)

    def test_quote_does_not_match_across_word_boundary(self):
        # 공백을 지우고 이어 붙이면 "싫어이제" 안의 "어이"가 걸리던 문제
        out = select(trans([("싫어", 700000, 701000), ("이제 가자", 800000, 802000)]), None, res(speech=["어이"]))
        self.assertEqual(out["status"], "FALLBACK_BEFORE_DETECTION")

    def test_punctuation_does_not_glue_words(self):
        out = select(trans([("싫어,이제 가자", 700000, 703000)]), None, res(speech=["어이"]))
        self.assertEqual(out["status"], "FALLBACK_BEFORE_DETECTION")
        out = select(trans([("싫어, 이제 가자!", 700000, 703000)]), None, res(speech=["싫어 이제"]))
        self.assertIn("EVIDENCE_SPEECH", types(out))

    def test_repeated_quote_picks_one_closer_to_detection(self):
        out = select(trans([("싫어", 650000, 651000), ("싫어", 850000, 851000)]), None, res(speech=["싫어"]))
        self.assertEqual(out["status"], "OK")
        self.assertGreaterEqual(out["highlight"]["startOffsetMs"], 840000)

    def test_environmental_audio_evidence_is_not_treated_as_speech(self):
        # 근거 소리 quote 는 className 원문. 전사에 비슷한 글자가 있어도 발화 근거로 쓰면 안 된다.
        out = select(trans([("Crying sobbing", 700000, 702000)]), env([("Crying, sobbing", 760000, 764000, 0.6)]), res(sound=["Crying, sobbing"]))
        self.assertNotIn("EVIDENCE_SPEECH", types(out))
        r = [x for x in out["highlight"]["reasons"] if x["type"] == "SOUND_CANDIDATE"][0]
        self.assertTrue(r["citedByLlm"])

    def test_cited_sound_outside_distress_list_is_used(self):
        out = select(trans([]), env([("Slam", 700000, 701000, 0.5)]), res(sound=["Slam"]))
        self.assertEqual(out["status"], "OK")
        self.assertEqual(out["highlight"]["reasons"][0]["label"], "소리 후보")

    def test_insufficient_information_ignores_quotes(self):
        out = select(trans([("싫어 싫어", 700000, 702000)]), env([]), res(speech=["싫어 싫어"], insufficient=True))
        self.assertEqual(out["status"], "FALLBACK_BEFORE_DETECTION")

    # ---- 실제 YAMNet 처럼 연속 프레임이 하나로 합쳐진 경우 ----
    def test_one_long_candidate_is_cut_to_max_length(self):
        out = select(trans([]), env([("Crying, sobbing", 700000, 760000, 0.8)]), res(insufficient=True))
        h = out["highlight"]
        self.assertEqual(out["status"], "OK")
        self.assertLessEqual(h["endOffsetMs"] - h["startOffsetMs"], 20000)
        self.assertTrue(700000 <= h["startOffsetMs"] and h["endOffsetMs"] <= 760000)

    def test_score_boundary_around_threshold(self):
        for score, expected in [(0.25, "FALLBACK_BEFORE_DETECTION"), (0.30, "OK"), (0.35, "OK")]:
            with self.subTest(score=score):
                out = select(trans([]), env([("Crying, sobbing", 750000, 752000, score)]), res(insufficient=True))
                self.assertEqual(out["status"], expected)

    def test_irrelevant_sound_is_ignored(self):
        out = select(trans([], status="NO_SPEECH_DETECTED"), env([("Whistling", 650000, 651000, 0.9)]), res(insufficient=True))
        self.assertEqual(out["status"], "FALLBACK_BEFORE_DETECTION")
        self.assertEqual(out["highlight"]["startOffsetMs"], CE - 10000)
        self.assertEqual(out["highlight"]["endOffsetMs"], CE)

    def test_anchor_outside_clip_is_ignored(self):
        out = select(trans([]), env([("Screaming", 950000, 952000, 0.9)]), res(insufficient=True))
        self.assertEqual(out["status"], "FALLBACK_BEFORE_DETECTION")
        self.inside_clip(out)

    def test_anchor_partly_outside_clip_is_clamped(self):
        out = select(trans([]), env([("Screaming", 895000, 905000, 0.9)]), res(insufficient=True))
        self.assertEqual(out["status"], "OK")
        self.inside_clip(out)

    def test_null_score_candidate_is_skipped(self):
        out = select(None, env([("Screaming", 700000, 701000, None)]), None)
        self.assertEqual(out["status"], "FALLBACK_BEFORE_DETECTION")

    def test_candidate_without_offsets_is_skipped(self):
        e = env([("Screaming", 780000, 784000, 0.8)])
        e["candidates"].append({"className": "Screaming", "score": 0.9})
        out = select(None, e, None)
        self.assertEqual(out["status"], "OK")
        self.assertEqual(out["highlight"]["reasons"][0]["startOffsetMs"], 780000)

    def test_explicit_clip_range_wins(self):
        out = select(trans([], ce=895000), env([], ce=900000), None, clip_start=CS, clip_end=895000)
        self.assertEqual(out["highlight"]["endOffsetMs"], 895000)

    def test_inferred_clip_range_uses_overlap_when_results_disagree(self):
        out = select(trans([], ce=895000), env([], ce=900000), None)
        self.assertEqual(out["highlight"]["endOffsetMs"], 895000)

    def test_invalid_clip_range_raises(self):
        with self.assertRaises(ValueError):
            select(None, None, None, 900000, 900000)

    def test_clip_shorter_than_tail(self):
        out = select(trans([], cs=890000, ce=896000), env([], cs=890000, ce=896000), res(insufficient=True))
        self.assertEqual(out["status"], "FALLBACK_BEFORE_DETECTION")
        self.assertEqual(out["highlight"]["startOffsetMs"], 890000)
        self.assertEqual(out["highlight"]["endOffsetMs"], 896000)
        self.inside_clip(out, 890000, 896000)

    def test_missing_results_are_not_the_same_as_failed(self):
        self.assertEqual(select(None, None, None, CS, CE)["status"], "FALLBACK_BEFORE_DETECTION")
        out = select(None, env([("Screaming", 780000, 784000, 0.8)]), None)          # STT 결과 없음(None)
        self.assertEqual(out["status"], "OK")
        out = select(trans([("싫어 싫어", 700000, 702000)]), None, res(speech=["싫어 싫어"]))  # 환경음 결과 없음(None)
        self.assertEqual(out["status"], "OK")

    def test_unknown_clip_range_raises(self):
        with self.assertRaises(ValueError):
            select(None, None, None)

    def test_always_one_highlight_inside_clip(self):
        cases = [(trans([]), env([]), res(insufficient=True)),
                 (trans([("싫어 싫어", 600000, 601000)]), env([("Screaming", 898000, 900000, 0.9)]), res(speech=["싫어 싫어"]))]
        for t, e, r in cases:
            out = select(t, e, r)
            self.assertIsInstance(out["highlight"], dict)
            self.inside_clip(out)


class CliTest(unittest.TestCase):
    def run_cli(self, payload):
        raw = payload if isinstance(payload, bytes) else json.dumps(payload, ensure_ascii=False).encode("utf-8")
        out, err = io.StringIO(), io.StringIO()
        return main(io.BytesIO(raw), out, err), out.getvalue(), err.getvalue()

    def payload(self, **kw):
        p = {"transcription": trans([("싫어 하지마", 880000, 884000)]), "environmentalAudio": env([]),
             "result": res(speech=["하지마"]), "clipStart": CS, "clipEnd": CE}
        p.update(kw)
        return p

    def test_same_as_select(self):
        p = self.payload()
        code, out, _ = self.run_cli(p)
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(out), select(p["transcription"], p["environmentalAudio"], p["result"], CS, CE))
        self.assertTrue(out.isascii())          # 한글은 이스케이프 -> 호출 측 인코딩과 무관

    def test_db_column_strings_and_bom(self):
        p = self.payload()
        s = self.payload(transcription=json.dumps(p["transcription"]), result=json.dumps(p["result"]))
        code, out, _ = self.run_cli(codecs.BOM_UTF8 +json.dumps(s, ensure_ascii=False).encode("utf-8"))
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(out)["status"], "OK")

    def test_nulls_fall_back(self):
        code, out, _ = self.run_cli({"transcription": None, "environmentalAudio": None, "result": None,
                                     "clipStart": CS, "clipEnd": CE})
        self.assertEqual(code, 0)
        self.assertEqual(json.loads(out)["status"], "FALLBACK_BEFORE_DETECTION")

    def test_clip_inferred_when_omitted(self):
        code, out, _ = self.run_cli(self.payload(clipStart=None, clipEnd=None))
        self.assertEqual(code, 0)

    def test_input_errors_exit_2(self):
        bad = [b"not json", b"[]", json.dumps(self.payload(result="{broken")).encode(),
               json.dumps(self.payload(result=[1])).encode(),
               json.dumps({"transcription": None, "environmentalAudio": None, "result": None}).encode(),
               json.dumps(self.payload(clipStart=CE, clipEnd=CS)).encode()]
        for raw in bad:
            code, out, err = self.run_cli(raw)
            self.assertEqual((code, out), (2, ""), raw)
            self.assertTrue(err.startswith("highlight:"))

    def test_real_process(self):
        script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "highlight.py")
        p = subprocess.run([sys.executable, script], input=json.dumps(self.payload(), ensure_ascii=False).encode("utf-8"),
                           capture_output=True, timeout=30)
        self.assertEqual(p.returncode, 0, p.stderr)
        self.assertEqual(json.loads(p.stdout)["status"], "OK")

    def test_spring_adapter_selects_sound_without_situation_summary(self):
        from pathlib import Path
        from tempfile import TemporaryDirectory

        script = Path(__file__).with_name("highlight_pipeline.py")
        with TemporaryDirectory() as directory:
            data = Path(directory) / "input.json"
            output = Path(directory) / "result.json"
            payload = self.payload(
                environmentalAudio=env([("Screaming", 880000, 884000, 0.8)]),
                result=res(speech=["하지마"]),
            )
            data.write_text(json.dumps(payload), encoding="utf-8")
            completed = subprocess.run(
                [sys.executable, str(script), "--mode", "HIGHLIGHT", "--model", "highlight-v1",
                 "--event-id", "17", "--input", str(data), "--output", str(output)],
                capture_output=True, timeout=30,
            )
            self.assertEqual(completed.returncode, 0, completed.stderr)
            result = json.loads(output.read_text(encoding="utf-8"))
        self.assertEqual(result["eventId"], "17")
        self.assertEqual(result["status"], "OK")
        self.assertEqual(result["highlight"]["startOffsetMs"], 878000)
        self.assertIn("SOUND_CANDIDATE", types(result))
        self.assertNotIn("EVIDENCE_SPEECH", types(result))

    def test_spring_adapter_uses_situation_evidence_when_provided(self):
        from pathlib import Path
        from tempfile import TemporaryDirectory

        with TemporaryDirectory() as directory:
            data = Path(directory) / "input.json"
            output = Path(directory) / "result.json"
            payload = self.payload(situation=res(speech=["하지마"]))
            data.write_text(json.dumps(payload), encoding="utf-8")
            subprocess.run([sys.executable, str(Path(__file__).with_name("highlight_pipeline.py")),
                            "--mode", "HIGHLIGHT", "--model", "highlight-v1", "--event-id", "17",
                            "--input", str(data), "--output", str(output)], check=True, timeout=30)
            result = json.loads(output.read_text(encoding="utf-8"))
        self.assertEqual(result["status"], "OK")
        self.assertIn("EVIDENCE_SPEECH", types(result))


if __name__ == "__main__":
    unittest.main()
