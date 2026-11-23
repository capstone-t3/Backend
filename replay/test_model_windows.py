import unittest
from model_windows import RawWindowAssembler


def batch(sequence, session=2, source="watch-wesad-test"):
    return {"observationSessionId": session, "sessionId": source, "subjectId": "S2", "sequence": sequence,
            "startOffsetMs": 2500 + sequence * 1000, "durationMs": 1000,
            "bvp": [float(sequence)] * 64, "eda": [1.0] * 4, "acc": [{"x": 1.0, "y": 2.0, "z": 63.0} for _ in range(32)]}


class WindowTests(unittest.TestCase):
    def test_sixty_seconds_and_original_session_time_are_preserved(self):
        assembler = RawWindowAssembler()
        for index in range(59): self.assertIsNone(assembler.accept(batch(index)))
        result = assembler.accept(batch(59))
        self.assertEqual((2500,62500), (result["windowStartOffsetMs"],result["windowEndOffsetMs"]))
        self.assertEqual((3840,1920,240),(len(result["bvp"]),len(result["acc"]),len(result["eda"])))
        self.assertEqual([1.0,2.0,63.0],result["acc"][0])

    def test_missing_second_resets_incomplete_window_without_padding(self):
        assembler = RawWindowAssembler()
        for index in range(30): assembler.accept(batch(index))
        for index in range(31,90): self.assertIsNone(assembler.accept(batch(index)))
        result = assembler.accept(batch(90))
        self.assertEqual(33500,result["windowStartOffsetMs"])

    def test_duplicate_does_not_add_samples(self):
        assembler = RawWindowAssembler(); assembler.accept(batch(0)); assembler.accept(batch(0))
        for index in range(1,59): self.assertIsNone(assembler.accept(batch(index)))
        self.assertEqual(3840,len(assembler.accept(batch(59))["bvp"]))

    def test_streams_are_separate_and_binding_cannot_change(self):
        assembler = RawWindowAssembler(); assembler.accept(batch(0))
        with self.assertRaisesRegex(ValueError,"BINDING_CHANGED"): assembler.accept(batch(1,session=3))
        self.assertIsNone(assembler.accept(batch(0,session=3,source="other")))

    def test_invalid_shape_and_nonfinite_values_never_become_normal(self):
        for key in ("bvp","eda"):
            item=batch(0); item[key][0]=float("nan")
            with self.assertRaises(ValueError): RawWindowAssembler().accept(item)
        item=batch(0); item["acc"].pop()
        with self.assertRaises(ValueError): RawWindowAssembler().accept(item)
