"""Receives benchmark events from the example app and appends them to events.jsonl.

Usage: python3 server.py <output dir>
Each event gets the host time in ms ("host_ms"), used to line it up with the memory samples.
"""
import json
import os
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
EVENTS = os.path.join(OUT, "events.jsonl")


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        event = json.loads(body or b"{}")
        event["host_ms"] = time.time() * 1000
        with open(EVENTS, "a") as f:
            f.write(json.dumps(event) + "\n")
        self.send_response(204)
        self.end_headers()

    def log_message(self, *args):
        pass


HTTPServer(("127.0.0.1", 8765), Handler).serve_forever()
