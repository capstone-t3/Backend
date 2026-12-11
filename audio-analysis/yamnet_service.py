"""Internal YAMNet worker for recordings already stored by Spring."""

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
from threading import BoundedSemaphore

from yamnet_analysis import analyze_request, load_model

STORED_AUDIO = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\.[a-zA-Z0-9]+")


def make_handler(root, loaded_model):
    inference = BoundedSemaphore(1)

    class Handler(BaseHTTPRequestHandler):
        timeout = 15

        def log_message(self, *args):
            pass

        def reply(self, status, result):
            body = json.dumps(result, ensure_ascii=False).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            self.reply(200 if self.path == "/health" else 404, {"ready": self.path == "/health"})

        def do_POST(self):
            if self.path != "/analyze":
                return self.reply(404, {"error": "NOT_FOUND"})
            if not inference.acquire(blocking=False):
                return self.reply(503, {"error": "WORKER_BUSY"})
            try:
                try:
                    size = int(self.headers.get("Content-Length", "0"))
                    if not 0 < size <= 4096:
                        return self.reply(413, {"error": "INVALID_SIZE"})
                    data = json.loads(self.rfile.read(size))
                    filename = data["filename"]
                    event_id, session_id = data["eventId"], data["sessionId"]
                    if not all(isinstance(value, str) and value.isdecimal() for value in (event_id, session_id)):
                        raise ValueError("invalid identifiers")
                    if not STORED_AUDIO.fullmatch(filename):
                        raise ValueError("invalid filename")
                    audio = root / filename
                    if audio.is_symlink() or audio.resolve().parent != root:
                        raise ValueError("invalid path")
                    offset_ms = data["clipStartOffsetMs"]
                except (KeyError, TypeError, ValueError, OSError):
                    return self.reply(400, {"error": "INVALID_INPUT"})
                result = analyze_request(audio, session_id, offset_ms, model_loader=lambda: loaded_model)
                result.update(eventId=event_id, operation="ENVIRONMENT")
                self.reply(200, result)
            finally:
                inference.release()

    return Handler


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8101)
    args = parser.parse_args()
    root = Path(os.environ.get("AUDIO_STORAGE_DIRECTORY") or "./data/event-audio").resolve()
    model = load_model()
    with ThreadingHTTPServer(("127.0.0.1", args.port), make_handler(root, model)) as server:
        server.serve_forever()


if __name__ == "__main__":
    main()
