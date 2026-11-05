"""Connection test only: no model, training, or physiological interpretation."""

import json
import logging
import time
import uuid
from dataclasses import dataclass
from urllib import error, request

WINDOW_MS = 10_000
API_URL = "http://localhost:8080/api/v1/analysis-results"
STREAM_KEY = "sensor:stream"
log = logging.getLogger(__name__)


@dataclass
class SessionWindow:
    sequence: int = -1
    end_ms: int | None = None
    start_ms: int | None = None
    observation_session_id: int | None = None


class DummyAnalyzer:
    def __init__(self):
        self.sessions = {}

    def accept(self, payload):
        subject = payload["subjectId"]
        session = payload["sessionId"]
        sequence = payload["sequence"]
        start = payload["startOffsetMs"]
        duration = payload["durationMs"]
        observation_id = payload.get("observationSessionId")
        if observation_id is not None and (type(observation_id) is not int or observation_id <= 0):
            raise ValueError("observationSessionId must be a positive integer")
        if not all(isinstance(value, str) and value.strip() for value in (subject, session)):
            raise ValueError("subjectId and sessionId must be nonempty strings")
        if not all(type(value) is int for value in (sequence, start, duration)):
            raise ValueError("sequence and offsets must be integers")
        if sequence < 0 or start < 0 or duration <= 0:
            raise ValueError("invalid sequence or time interval")

        window = self.sessions.setdefault((subject, session), SessionWindow(observation_session_id=observation_id))
        if window.observation_session_id != observation_id:
            raise ValueError("observation session binding changed during a replay run")
        if sequence <= window.sequence:
            log.warning("SKIP duplicate/late: subject=%s session=%s sequence=%s", subject, session, sequence)
            return []

        if window.end_ms is not None and (
            sequence != window.sequence + 1 or start != window.end_ms
        ):
            log.warning("RESET incomplete window: subject=%s session=%s expectedSequence=%s "
                        "actualSequence=%s expectedOffset=%s actualOffset=%s",
                        subject, session, window.sequence + 1, sequence, window.end_ms, start)
            window.start_ms = None
            if start < window.end_ms:
                # Do not reuse overlapping time, even when sequence is newer.
                window.sequence = sequence
                return []

        if window.start_ms is None:
            window.start_ms = start
        window.sequence = sequence
        window.end_ms = start + duration
        results = []
        while window.end_ms - window.start_ms >= WINDOW_MS:
            end = window.start_ms + WINDOW_MS
            identity = json.dumps([subject, session, window.start_ms, end, "dummy-v1"],
                                  ensure_ascii=False, separators=(",", ":"))
            results.append({
                "resultId": str(uuid.uuid5(uuid.NAMESPACE_URL, identity)),
                "sessionId": session,
                "subjectId": subject,
                "startOffsetMs": window.start_ms,
                "endOffsetMs": end,
                "state": "DUMMY_TEST",
                "isDummy": True,
            })
            if observation_id is not None:
                results[-1]["observationSessionId"] = observation_id
            window.start_ms = end
        return results


def send_result(result):
    body = json.dumps(result, allow_nan=False).encode("utf-8")
    while True:
        http_request = request.Request(API_URL, data=body,
                                       headers={"Content-Type": "application/json"}, method="POST")
        try:
            with request.urlopen(http_request, timeout=5) as response:
                if not 200 <= response.status < 300:
                    raise RuntimeError(f"unexpected HTTP status: {response.status}")
                log.info("DUMMY sent: HTTP %s | %s", response.status, json.dumps(result))
                return
        except error.HTTPError as exc:
            if 400 <= exc.code < 500:
                raise RuntimeError(f"result rejected: HTTP {exc.code}: "
                                   f"{exc.read().decode('utf-8', errors='replace')}") from exc
            log.warning("Result API HTTP %s; retrying same resultId in 2s", exc.code)
        except (error.URLError, TimeoutError, OSError) as exc:
            log.warning("Result API unavailable: %s; retrying same resultId in 2s", exc)
        time.sleep(2)


def main():
    import redis

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    client = redis.Redis(host="localhost", port=6379, decode_responses=True,
                         socket_connect_timeout=5, socket_timeout=10)
    analyzer = DummyAnalyzer()
    # Like consumer.py, replay retained history on each start. No persistent checkpoint.
    last_id = "0-0"
    try:
        log.info("Redis connected: %s | DUMMY ONLY | window=%sms | reading from %s",
                 client.ping(), WINDOW_MS, last_id)
        while True:
            streams = client.xread({STREAM_KEY: last_id}, count=100, block=5000)
            for _, messages in streams:
                for message_id, fields in messages:
                    # Fail visibly on malformed records instead of silently hiding data loss.
                    for result in analyzer.accept(json.loads(fields["payload"])):
                        send_result(result)
                    last_id = message_id
    except KeyboardInterrupt:
        log.info("Worker stopped")
    finally:
        client.close()


if __name__ == "__main__":
    main()
