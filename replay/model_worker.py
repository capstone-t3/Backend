"""Read E4 batches from Redis and send model detections to Spring."""

import argparse
import json
import logging
import os
import time
import uuid
from urllib import error, request

from model_features import extract_features
from model_windows import RawWindowAssembler


log = logging.getLogger(__name__)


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
    def __init__(self, backend_url, ai_url, model_version, event_policy, api=call_api):
        self.backend_url = backend_url
        self.ai_url = ai_url
        self.model_version = model_version
        self.event_policy = event_policy
        self.api = api
        self.assembler = RawWindowAssembler()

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
        if type(result.get(self.event_policy)) is not bool:
            raise ValueError("INVALID_MODEL_RESPONSE")
        if not result[self.event_policy]:
            return None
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
            if exc.code == 409:
                current = self.session(session_id)
                if current is None or current["status"] != "OBSERVING":
                    log.info("Observation ended before detection delivery")
                    return None
            raise


def main():
    import redis

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--redis-url", default=os.getenv("REDIS_URL", "redis://localhost:6379/0"))
    parser.add_argument("--stream", default="sensor:stream")
    parser.add_argument("--backend-url", default="http://127.0.0.1:8080")
    parser.add_argument("--ai-url", default="http://127.0.0.1:8000")
    parser.add_argument("--model-version", required=True)
    parser.add_argument("--event-policy", choices=("record", "alert"), required=True)
    args = parser.parse_args()
    if not args.model_version.strip() or len(args.model_version) > 255:
        parser.error("--model-version must contain 1 to 255 characters")

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    worker = ModelWorker(args.backend_url, args.ai_url, args.model_version, args.event_policy)
    with redis.Redis.from_url(args.redis_url, decode_responses=True,
                              socket_connect_timeout=5, socket_timeout=10) as client:
        # Rebuild partial windows from retained batches. Both APIs deduplicate completed windows.
        cursor = "0-0"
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
