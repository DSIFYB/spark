#!/usr/bin/env python3
import http.client
import json
import threading
import unittest

from mock_provider import AUTH, make_server


class SmokeTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.server = make_server()
        cls.thread = threading.Thread(target=cls.server.serve_forever, daemon=True)
        cls.thread.start()

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()
        cls.thread.join(timeout=3)

    def request(self, route, body=None, auth=AUTH):
        c = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=3)
        headers = {"Authorization": auth, "Content-Type": "application/json"}
        try:
            c.request("POST" if body is not None else "GET",
                      route, None if body is None else json.dumps(body), headers)
            r = c.getresponse()
            return r.status, r.read()
        finally:
            c.close()

    def payload(self, **kw):
        return {"model": "lumen-fixture-text", "stream": True,
                "messages": [{"role": "user", "content": "Сделай тест"}]} | kw

    def read_sse(self, raw):
        lines = [line[6:] for line in raw.decode("utf-8").splitlines() if line.startswith("data: ")]
        return [json.loads(line) for line in lines if line != "[DONE]"], lines[-1]

    def test_auth(self):
        self.assertEqual(self.request("/v1/models", auth="Bearer wrong")[0], 401)
        self.assertEqual(self.request("/v1/chat/completions", self.payload(), auth="")[0], 401)

    def test_models(self):
        status, content = self.request("/v1/models")
        self.assertEqual(status, 200)
        entries = json.loads(content)["data"]
        self.assertEqual(len(entries), 3)
        self.assertEqual(entries[0]["reasoning_efforts"], ["low", "medium", "high"])
        self.assertTrue(entries[1]["supports_images"])
        self.assertNotIn("supports_images", entries[2])

    def test_empty_and_malformed(self):
        self.assertEqual(json.loads(self.request("/empty/v1/models")[1])["data"], [])
        self.assertEqual(self.request("/invalid-json/v1/models"), (200, b"{"))

    def test_usage_utf8_and_framing(self):
        for prefix in ("", "/fragment", "/crlf", "/no-usage"):
            status, body = self.request(f"{prefix}/v1/chat/completions", self.payload(reasoning_effort="high"))
            self.assertEqual(status, 200)
            events, final = self.read_sse(body)
            text = "".join(e["choices"][0]["delta"].get("content", "") for e in events if e["choices"])
            self.assertEqual(text, "Привет! 你好 🌙")
            self.assertEqual(final, "[DONE]")
            if prefix != "/no-usage":
                self.assertEqual(events[-1]["usage"]["prompt_tokens_details"]["cached_tokens"], 11)

    def test_unsupported_parameters(self):
        self.assertEqual(self.request("/v1/chat/completions", self.payload(reasoning_effort="xhigh"))[0], 400)
        self.assertEqual(self.request("/v1/chat/completions",
            self.payload(model="lumen-fixture-default", reasoning_effort="high"))[0], 400)

    def test_errors_and_cut(self):
        for prefix, expect in [("rate", 429), ("denied", 403), ("offline", 503)]:
            self.assertEqual(self.request(f"/{prefix}/v1/chat/completions", self.payload())[0], expect)
        status, body = self.request("/cut/v1/chat/completions", self.payload())
        self.assertEqual(status, 200)
        self.assertNotIn(b"[DONE]", body)

    def test_non_stream(self):
        status, body = self.request("/v1/chat/completions", self.payload(stream=False))
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body)["choices"][0]["message"]["content"], "Привет! 你好 🌙")


if __name__ == "__main__":
    unittest.main(verbosity=2)
