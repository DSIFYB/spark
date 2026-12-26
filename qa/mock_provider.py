#!/usr/bin/env python3
"""Deterministic, loopback-only fake provider. It never uses real secrets."""
import argparse
import json
import ssl
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

AUTH = "Bearer lumen-fixture-key"
MAX_BODY = 4 * 1024 * 1024
MODELS = [
    {"id": "lumen-fixture-text", "object": "model", "name": "Fixture Text",
     "reasoning_efforts": ["low", "medium", "high"], "supports_images": False, "context_window": 4096},
    {"id": "lumen-fixture-vision", "object": "model", "name": "Fixture Vision",
     "supports_images": True},
    {"id": "lumen-fixture-default", "object": "model"},
]
REASONING_FIXTURES = [
    {"id": "kimi-k3.2-flash", "object": "model", "context_window": 4096, "reasoning_efforts": []},
    {"id": "kimi-k3.1-pro", "object": "model", "supports_reasoning": False},
    {"id": "kimi-k3.2-flash-explicit-empty", "object": "model", "reasoning_efforts": []},
    {"id": "deepseek-flash", "object": "model", "effort": {"supported_levels": ["low", "high", "max"]}},
    {"id": "gpt-6.2-sol", "object": "model", "capabilities": {"reasoning_efforts": ["high", "xhigh"]}},
]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "LumenMock/1"
    sys_version = ""

    def log_message(self, *_):
        # Don't log headers, bodies, or request URLs.
        return

    def send_json(self, status, value):
        raw = json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(raw)
        self.close_connection = True

    def fail(self, status, msg):
        self.send_json(status, {"error": {"message": msg, "type": "qa_fixture"}})

    def verify_key(self):
        if self.headers.get("Authorization") == AUTH:
            return True
        self.fail(401, "Unrecognized fixture token")
        return False

    def do_GET(self):
        if not self.path.endswith("/models"):
            self.fail(404, "Unknown fixture path")
        elif not self.verify_key():
            return
        elif self.path.startswith("/empty/"):
            self.send_json(200, {"object": "list", "data": []})
        elif self.path.startswith("/invalid-json/"):
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", "1")
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(b"{")
            self.close_connection = True
        elif self.path.startswith("/rate/"):
            self.fail(429, "Fixture throttled")
        elif self.path.startswith("/api/llm/v1/"):
            self.send_json(200, {"object": "list", "data": REASONING_FIXTURES})
        else:
            self.send_json(200, {"object": "list", "data": MODELS})

    def reasoning_fixture(self, body):
        model = body.get("model")
        supported = {"kimi-k3.2-flash": {"low", "medium", "high", "xhigh", "max"},
                     "deepseek-flash": {"none", "low", "high", "max"},
                     "gpt-6.2-sol": {"high", "xhigh"},
                     "qa-unknown": {"max"}}
        if model not in supported:
            self.fail(400, "Fixture model not found")
            return
        if "reasoning_effort" in body and body["reasoning_effort"] not in supported[model]:
            self.fail(400, "Fixture did not accept selected reasoning effort")
            return
        if model == "kimi-k3.2-flash" and "temperature" in body:
            self.fail(400, "Fixture Kimi Flash does not accept a temperature")
            return
        if any(key in body for key in ["thinking", "reasoning", "reasoningEffort"]):
            self.fail(400, "Fixture received unexpected non-compatible options")
            return
        wire = {key: body[key] for key in ("model", "reasoning_effort", "temperature") if key in body}
        self.send_json(200, {"choices": [{"index": 0, "message": {
            "role": "assistant", "content": json.dumps(wire, ensure_ascii=False)}, "finish_reason": "stop"}]})

    def do_POST(self):
        if not self.path.endswith("/chat/completions"):
            self.fail(404, "Unknown fixture path")
            return
        if not self.verify_key():
            return
        try:
            count = int(self.headers.get("Content-Length", "-1"))
            if not 0 <= count <= MAX_BODY:
                self.fail(413, "Fixture request too large")
                return
            body = json.loads(self.rfile.read(count))
        except (ValueError, UnicodeError):
            self.fail(400, "Invalid JSON")
            return
        if not isinstance(body, dict):
            self.fail(400, "Expected an object")
            return
        # On the synthetic Lachuga-compatible path only, echo the harmless option
        # fields so the caller can verify exact wire JSON, never messages or auth.
        if self.path.startswith("/api/llm/v1/"):
            self.reasoning_fixture(body)
            return
        model = next((model for model in MODELS if model["id"] == body.get("model")), None)
        messages = body.get("messages")
        if not model or not messages or not isinstance(messages, list):
            self.fail(400, "Expected a supported fixture model and at least one message")
            return
        if any(not isinstance(item, dict) or item.get("role") not in
               {"system", "user", "assistant"} or not isinstance(item.get("content"), (str, list))
               for item in messages):
            self.fail(400, "Invalid message envelope")
            return
        if "reasoning_effort" in body and body["reasoning_effort"] not in model.get("reasoning_efforts", []):
            self.fail(400, "reasoning_effort is not supported on this model")
            return
        if any(isinstance(item["content"], list) and any(
                isinstance(part, dict) and part.get("type") == "image_url" for part in item["content"])
               for item in messages) and not model.get("supports_images"):
            self.fail(400, "image content unsupported")
            return
        if self.path.startswith("/rate/"):
            self.fail(429, "Fixture throttled")
            return
        if self.path.startswith("/denied/"):
            self.fail(403, "Fixture model access denied")
            return
        if self.path.startswith("/offline/"):
            self.fail(503, "Fixture service unavailable")
            return
        text = "Привет! 你好 🌙"
        usage = {"prompt_tokens": 23, "completion_tokens": 8, "total_tokens": 31,
                 "prompt_tokens_details": {"cached_tokens": 11}}

        if self.path.startswith("/json-blocked/"):
            self.send_json(200, {"choices":[{"message":{"content":"Привет"},"finish_reason":"content_filter"}]})
            return
        if body.get("stream") is not True or self.path.startswith("/non-stream/"):
            self.send_json(200, {"id": "chatcmpl-fixture", "object": "chat.completion",
                                 "choices": [{"index": 0, "message": {"role": "assistant", "content": text},
                                              "finish_reason": "stop"}],
                                 "usage": usage})
            return
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        sep = b"\r\n" if self.path.startswith("/crlf/") else b"\n"

        def line(value):
            if isinstance(value, dict):
                value = json.dumps(value, ensure_ascii=False, separators=(",", ":"))
            payload = b"data: " + value.encode("utf-8") + sep + sep
            if self.path.startswith("/fragment/"):
                non_ascii = next((i for i, b in enumerate(payload) if b >= 128), 5)
                for point in (payload[:5], payload[5:non_ascii + 1], payload[non_ascii + 1:]):
                    self.wfile.write(point)
                    self.wfile.flush()
                    time.sleep(.007)
            else:
                self.wfile.write(payload)
                self.wfile.flush()

        def chunk(delta, end=None):
            line({"id": "chatcmpl-fixture", "object": "chat.completion.chunk",
                  "choices": [{"index": 0, "delta": delta, "finish_reason": end}]})

        try:
            self.wfile.write(b": keepalive" + sep + sep)
            chunk({"role": "assistant"})
            chunk({"content": "Привет"})
            if self.path.startswith("/slow/"):
                for _ in range(40):
                    time.sleep(.125)
                    self.wfile.write(b": keepalive" + sep + sep)
                    self.wfile.flush()
            if self.path.startswith("/cut/"):
                return
            if self.path.startswith("/error-empty/"):
                self.wfile.write(b"event: error\n\n")
                line("[DONE]")
                return
            if self.path.startswith("/error-done/"):
                self.wfile.write(b"event: error\n")
                line("[DONE]")
                return
            if self.path.startswith("/error-eof/"):
                self.wfile.write(b"event: error")
                return
            if self.path.startswith("/blocked/"):
                chunk({}, "content_filter")
                line("[DONE]")
                return
            if self.path.startswith("/length/"):
                chunk({}, "length")
                line("[DONE]")
                return
            if self.path.startswith("/stop-eof/"):
                chunk({}, "stop")
                return
            if self.path.startswith("/bad-utf8/"):
                self.wfile.write(b'data: {"choices":[{"delta":{"content":"\xff"}}]}\n\n')
                return
            if self.path.startswith("/trailing-json/"):
                line('{"choices":[{"delta":{"content":"wrong"}}]}{}')
                return
            chunk({"content": "! "})
            chunk({"content": "你好 🌙"})
            chunk({}, "stop")
            if not self.path.startswith("/no-usage/"):
                line({"id": "chatcmpl-fixture", "object": "chat.completion.chunk",
                      "choices": [], "usage": usage})
            line("[DONE]")
        except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
            pass  # Streaming cancellation is expected in QA.


def make_server(port=0, cert=None, key=None):
    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    server.daemon_threads = True
    if cert:
        tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        tls.minimum_version = ssl.TLSVersion.TLSv1_2
        tls.load_cert_chain(cert, key)
        server.socket = tls.wrap_socket(server.socket, server_side=True)
    return server


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=9078)
    parser.add_argument("--cert")
    parser.add_argument("--key")
    args = parser.parse_args()
    if bool(args.cert) != bool(args.key):
        parser.error("--cert and --key are required together")
    with make_server(args.port, args.cert, args.key) as server:
        print(f"Fixture: {'https' if args.cert else 'http'}://127.0.0.1:{server.server_port}/v1", flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
