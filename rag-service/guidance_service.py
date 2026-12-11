"""Loopback guidance worker that keeps the WHO retrieval models in memory."""

import argparse
from functools import lru_cache
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import logging
import os
from threading import BoundedSemaphore, Lock

from guidance_pipeline import DRAFT_REPAIR_HINTS, InvalidActionMarker, generate, situation_query
from retrieval import WhoRetriever


class CachedRetriever:
    def __init__(self, retriever):
        self.retriever = retriever
        self.lock = Lock()

    @lru_cache(maxsize=32)
    def _retrieve(self, query):
        return self.retriever.retrieve(query)

    def retrieve(self, query):
        # Torch model inference is shared by prefetch and generation.
        with self.lock:
            return self._retrieve(query)

    def additional_evidence(self, ranking, seen):
        return self.retriever.additional_evidence(ranking, seen)


def make_handler(retriever, client):
    slots = BoundedSemaphore(4)

    class Handler(BaseHTTPRequestHandler):
        timeout = 15

        def log_message(self, *args):
            pass

        def reply(self, status, payload):
            body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            self.reply(200 if self.path == "/health" else 404, {"ready": self.path == "/health"})

        def do_POST(self):
            if self.path not in {"/guidance", "/prefetch"}:
                return self.reply(404, {"error": "NOT_FOUND"})
            if not slots.acquire(blocking=False):
                return self.reply(503, {"error": "WORKER_BUSY"})
            try:
                size = int(self.headers.get("Content-Length", 0))
                if not 0 < size <= 2_000_000:
                    return self.reply(413, {"error": "INPUT_TOO_LARGE"})
                data = json.loads(self.rfile.read(size))
                if self.path == "/prefetch":
                    retriever.retrieve(situation_query(data))
                    return self.reply(200, {"ready": True})
                result = generate(client, data["model"], data["input"], retriever)
                result.update(eventId=str(data["eventId"]), operation="GUIDANCE")
                return self.reply(200, result)
            except Exception as exc:
                codes = {
                    **{message: message for message in DRAFT_REPAIR_HINTS},
                    "invalid preference execution step": "INVALID_PREFERENCE_STEP",
                    "invalid profile adaptation": "INVALID_PROFILE_ADAPTATION",
                    "invalid action steps": "INVALID_ACTION_STEPS",
                    "candidate cites inapplicable evidence": "INAPPLICABLE_CITATION",
                    "preference must change preparation or action": "INVALID_PREFERENCE_TARGET",
                }
                code = ("INTERNAL_ACTION_MARKER" if isinstance(exc, InvalidActionMarker)
                        else codes.get(str(exc), "UNCLASSIFIED") if isinstance(exc, ValueError) else "UNCLASSIFIED")
                logging.warning("Guidance worker failed: %s code=%s", type(exc).__name__, code)
                return self.reply(502, {"error": "GUIDANCE_WORKER_FAILED"})
            finally:
                slots.release()

    return Handler


def main():
    from openai import OpenAI

    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=8100)
    parser.add_argument("--rerank-batch-size", type=int, default=1)
    args = parser.parse_args()
    logging.basicConfig(level=logging.INFO)
    retriever = CachedRetriever(WhoRetriever(os.environ.get("WHO_CST_DB_PATH"), args.rerank_batch_size))
    with OpenAI(timeout=120, max_retries=0) as client:
        with ThreadingHTTPServer(("127.0.0.1", args.port), make_handler(retriever, client)) as server:
            server.serve_forever()


if __name__ == "__main__":
    main()
