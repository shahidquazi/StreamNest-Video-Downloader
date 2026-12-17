#!/usr/bin/env python3
"""Hermetic HTTP-status smoke checks; no calls to third-party platforms.

These verify transport semantics only, not a guarantee that any provider
will permit yt-dlp downloads or lift a real HTTP 429 block.
"""
import threading
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        status = {
            "/ok": 200,
            "/rate-limit": 429,
            "/forbidden": 403,
            "/auth-required": 401,
            "/server-error": 503,
        }.get(self.path, 404)
        self.send_response(status)
        self.send_header("Content-Type", "text/plain")
        if status == 429:
            self.send_header("Retry-After", "120")
        self.end_headers()
        self.wfile.write(f"Status: {status}".encode("ascii"))

    def log_message(self, *_args):
        return


server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
worker = threading.Thread(target=server.serve_forever, daemon=True)
worker.start()
try:
    base = f"http://127.0.0.1:{server.server_address[1]}"
    cases = (("/ok", 200), ("/rate-limit", 429), ("/forbidden", 403),
             ("/auth-required", 401), ("/server-error", 503))
    for path, expected in cases:
        try:
            with urllib.request.urlopen(base + path, timeout=2) as response:
                actual = response.status
        except urllib.error.HTTPError as error:
            actual = error.code
            if actual == 429:
                assert error.headers["Retry-After"] == "120"
        assert actual == expected, f"{path}: got {actual}, expected {expected}"
    print("PASS: locally simulated HTTP 200/401/403/429/503 including Retry-After")
finally:
    server.shutdown()
    server.server_close()
