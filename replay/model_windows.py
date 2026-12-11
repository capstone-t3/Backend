"""Assemble raw WESAD-compatible one-second batches, without guessing feature preprocessing."""
import math
from collections import OrderedDict


RATES = {"bvp": 64, "acc": 32, "eda": 4}


def number(value):
    return type(value) in (int, float) and math.isfinite(value)


class RawWindowAssembler:
    def __init__(self, max_streams=128):
        self.streams = OrderedDict()
        self.max_streams = max_streams

    def accept(self, payload):
        observation = payload.get("observationSessionId")
        source, subject = payload.get("sessionId"), payload.get("subjectId")
        if type(observation) is not int or observation <= 0 or not isinstance(source, str) or not source.strip() \
                or not isinstance(subject, str) or not subject.strip():
            raise ValueError("EXPLICIT_OBSERVATION_BINDING_REQUIRED")
        sequence, start, duration = payload.get("sequence"), payload.get("startOffsetMs"), payload.get("durationMs")
        if type(sequence) is not int or sequence < 0 or type(start) is not int or start < 0 or type(duration) is not int or duration != 1000:
            raise ValueError("ONE_SECOND_BATCH_REQUIRED")
        for key, count in RATES.items():
            values = payload.get(key)
            if not isinstance(values, list) or len(values) != count:
                raise ValueError("INVALID_SAMPLE_COUNT")
            if key == "acc":
                if any(not isinstance(row, dict) or any(not number(row.get(axis)) for axis in ("x", "y", "z")) for row in values):
                    raise ValueError("INVALID_ACC")
            elif any(not number(value) for value in values):
                raise ValueError("INVALID_SENSOR_VALUE")
        key = (source, subject)
        if key not in self.streams:
            if len(self.streams) >= self.max_streams:
                self.streams.popitem(last=False)
            self.streams[key] = {"observation": observation, "sequence": -1, "end": None, "batches": []}
        state = self.streams[key]
        if state["observation"] != observation:
            raise ValueError("OBSERVATION_BINDING_CHANGED")
        self.streams.move_to_end(key)
        if sequence <= state["sequence"]:
            return None
        if state["end"] is not None and (sequence != state["sequence"] + 1 or start != state["end"]):
            state["batches"] = []
            if start < state["end"]:
                raise ValueError("OVERLAPPING_SENSOR_BATCH")
        state["sequence"], state["end"] = sequence, start + duration
        state["batches"].append({"start": start, "bvp": payload["bvp"].copy(), "eda": payload["eda"].copy(),
                                  "acc": [[row["x"], row["y"], row["z"]] for row in payload["acc"]]})
        if len(state["batches"]) < 60:
            return None
        rows = state["batches"]; state["batches"] = []
        return {"observationSessionId": observation, "sensorSessionId": source, "subjectId": subject,
                "windowStartOffsetMs": rows[0]["start"], "windowEndOffsetMs": state["end"],
                "sampleRatesHz": RATES.copy(),
                **{signal: [value for row in rows for value in row[signal]] for signal in RATES}}
