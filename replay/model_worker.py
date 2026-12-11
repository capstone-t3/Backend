"""Read E4 batches from Redis and send model detections to Spring."""

import argparse
import json
import logging
import os
import time
import uuid
from collections import OrderedDict
from urllib import error, request

from model_features import extract_features
from model_windows import RawWindowAssembler


log = logging.getLogger(__name__)
ALERT_SCORE = 0.8
MIN_ALERT_WINDOWS = 2
WARMUP_MS = 180_000


def call_api(base, path, body=None, *, retry_statuses=()):
    data = None if body is None else json.dumps(body, allow_nan=False).encode("utf-8")
    req = request.Request(base.rstrip("/") + path, data=data,
                          headers={"Content-Type": "application/json"})
    for attempt in range(5):
        try:
            with request.urlopen(req, timeout=20) as response:
                return json.load(response)
        except error.HTTPError as exc:
            exc.close()
            retry = exc.code >= 500 or exc.code == 429 or exc.code in retry_statuses
            if not retry or attempt == 4:
                raise
        except (error.URLError, OSError):
            if attempt == 4:
                raise
        log.warning("HTTP request failed. Retrying %s", req.method)
        time.sleep(2)


class ModelWorker:
    def __init__(self, backend_url, ai_url, model_version, api=call_api):
        self.backend_url = backend_url
        self.ai_url = ai_url
        self.model_version = model_version
        self.api = api
        self.assembler = RawWindowAssembler()
        self.alert_runs = OrderedDict()

    def session(self, session_id):
        try:
            return self.api(self.backend_url, f"/sessions/{session_id}")
        except error.HTTPError as exc:
            if exc.code == 404:
                return None
            raise

    def process(self, window):
        session_id = window["observationSessionId"]
        session = self.session(session_id)
        if session is None or session["status"] != "OBSERVING":
            return None
        child = session["childId"]
        if type(child) is not int or child <= 0:
            raise ValueError("INVALID_CHILD_ID")
        identity = json.dumps([
            session_id, window["sensorSessionId"], window["subjectId"],
            window["windowStartOffsetMs"], window["windowEndOffsetMs"], self.model_version,
        ])
        result_id = str(uuid.uuid5(uuid.NAMESPACE_URL, identity))
        result = self.api(self.ai_url, "/predict", {
            "child_id": f"child_{child}",
            "request_id": result_id,
            "window": extract_features(window),
        })
        status = result.get("status")
        score = result.get("prob_stress")
        if status not in {"normal", "exercise", "classified"} or (
                status == "classified" and (type(score) not in (int, float) or not 0 <= score <= 1)):
            raise ValueError("INVALID_MODEL_RESPONSE")
        key = (session_id, window["sensorSessionId"], window["subjectId"])
        start, end = window["windowStartOffsetMs"], window["windowEndOffsetMs"]
        last_end, count, sent = self.alert_runs.get(key, (-1, 0, False))
        if end <= last_end:
            return None
        if status != "classified" or score < ALERT_SCORE:
            self.alert_runs.pop(key, None)
            return None
        if start != last_end:
            count, sent = 0, False
        count = min(count + 1, MIN_ALERT_WINDOWS)
        event = None
        if count == MIN_ALERT_WINDOWS and end >= WARMUP_MS and not sent:
            event = self.deliver(window, result_id, session_id)
            sent = True
        self.alert_runs[key] = (end, count, sent)
        self.alert_runs.move_to_end(key)
        if len(self.alert_runs) > self.assembler.max_streams:
            self.alert_runs.popitem(last=False)
        return event

    def deliver(self, window, result_id, session_id):
        try:
            return self.api(self.backend_url, "/api/v1/stress-detections", {
                "resultId": result_id,
                "observationSessionId": session_id,
                "sensorSessionId": window["sensorSessionId"],
                "subjectId": window["subjectId"],
                "detectedOffsetMs": window["windowEndOffsetMs"],
                "origin": "MODEL",
                "modelName": self.model_version,
            # The final batch can arrive before its end time or its receipt commits.
            }, retry_statuses=(400, 409))
        except error.HTTPError as exc:
            if exc.code != 409:
                raise
            current = self.session(session_id)
            if current is not None and current["status"] == "OBSERVING":
                raise
            log.info("Observation ended before detection delivery")
            return None


def main():
    import redis

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--redis-url", default=os.getenv("REDIS_URL", "redis://localhost:6379/0"))
    parser.add_argument("--stream", default="sensor:stream")
    parser.add_argument("--start-id", default="0-0", help="Read batches newer than this Redis Stream ID")
    parser.add_argument("--backend-url", default="http://127.0.0.1:8080")
    parser.add_argument("--ai-url", default="http://127.0.0.1:8000")
    parser.add_argument("--model-version", required=True)
    parser.add_argument("--event-policy", choices=("alert",), default="alert",
                        help="Only alert-qualified windows may create incidents")
    args = parser.parse_args()
    if not args.model_version.strip() or len(args.model_version) > 255:
        parser.error("--model-version must contain 1 to 255 characters")

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    worker = ModelWorker(args.backend_url, args.ai_url, args.model_version)
    with redis.Redis.from_url(args.redis_url, decode_responses=True,
                              socket_connect_timeout=5, socket_timeout=10) as client:
        # Rebuild partial windows from retained batches. Both APIs deduplicate completed windows.
        cursor = args.start_id
        while True:
            try:
                streams = client.xread({args.stream: cursor}, count=100, block=5000)
            except (redis.exceptions.ConnectionError, redis.exceptions.TimeoutError):
                log.warning("Redis unavailable. Retrying from the last processed batch")
                time.sleep(2)
                continue
            for _, messages in streams:
                for message_id, fields in messages:
                    try:
                        payload = json.loads(fields["payload"])
                        if not isinstance(payload, dict):
                            raise ValueError("INVALID_PAYLOAD")
                        window = worker.assembler.accept(payload)
                    except (ValueError, KeyError):
                        log.warning("Skipping invalid or unbound sensor batch %s", message_id)
                    else:
                        if window is not None:
                            event = worker.process(window)
                            if event is not None:
                                log.info("Detection delivered for batch %s", message_id)
                    cursor = message_id


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
