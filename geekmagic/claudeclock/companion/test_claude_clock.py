"""Тесты помощника: фальшивый сервер Anthropic, фальшивые часы, журналы Claude Code.
Запуск: python -m unittest test_claude_clock -v   (из папки companion)"""

import json
import os
import tempfile
import threading
import time
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

os.environ["NO_PROXY"] = os.environ["no_proxy"] = "127.0.0.1,localhost"
import claude_clock as cc  # noqa: E402

NOW = time.time()
USAGE = {
    "five_hour": {"utilization": 42.0,
                  "resets_at": time.strftime("%Y-%m-%dT%H:%M:%S.000+00:00", time.gmtime(int(NOW) + 7200))},
    "seven_day": {"utilization": 18.4, "resets_at": "2099-01-05T10:00:00+00:00"},
    "seven_day_opus": {"utilization": 9, "resets_at": None},
    "seven_day_fable": {"utilization": 27.2, "resets_at": None},
    "seven_day_sonnet": None,
    "seven_day_oauth_apps": {"utilization": 1},
    "extra_usage": {"is_enabled": False},
}


class Server:
    def __init__(self, handler):
        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.srv.server_port}"

    def stop(self):
        self.srv.shutdown()
        self.srv.server_close()


def usage_handler(state):
    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def do_GET(self):
            state["auth"] = self.headers.get("Authorization")
            code = state.get("code", 200)
            body = json.dumps(USAGE).encode() if code == 200 else b"{}"
            self.send_response(code)
            if code == 429:
                self.send_header("Retry-After", "120")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
    return H


def clock_handler(received):
    class H(BaseHTTPRequestHandler):
        def log_message(self, *a):
            pass

        def do_POST(self):
            body = self.rfile.read(int(self.headers["Content-Length"]))
            received.append((self.path, self.headers.get("X-Token"), json.loads(body)))
            self.send_response(200)
            self.send_header("Content-Length", "2")
            self.end_headers()
            self.wfile.write(b"ok")

        def do_GET(self):
            body = json.dumps({"m": "ClaudeClock"}).encode()
            self.send_response(200)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
    return H


def log_line(ts, msg_id, req, inp, out, cache_w=0, cache_r=0):
    iso = time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime(ts))
    return json.dumps({"type": "assistant", "timestamp": iso, "requestId": req,
                       "message": {"id": msg_id, "usage": {"input_tokens": inp, "output_tokens": out,
                                                           "cache_creation_input_tokens": cache_w,
                                                           "cache_read_input_tokens": cache_r}}}) + "\n"


class CompanionTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.home = Path(self.tmp.name)
        (self.home / ".credentials.json").write_text(json.dumps({"claudeAiOauth": {
            "accessToken": "tok-123", "expiresAt": int((NOW + 3600) * 1000),
            "subscriptionType": "max", "rateLimitTier": "default_claude_max_5x"}}))
        proj = self.home / "projects" / "demo"
        proj.mkdir(parents=True)
        self.log = proj / "s1.jsonl"
        self.log.write_text(
            log_line(NOW - 600, "m1", "r1", 100, 50, 10, 1000)
            + log_line(NOW - 590, "m1", "r1", 100, 80, 10, 1000)      # тот же ответ дописан — считается один раз
            + log_line(NOW - 40 * 3600, "old", "r0", 9999, 9999)      # позавчера — не сегодня
            + "not json\n"
            + json.dumps({"type": "user", "message": {"role": "user"}}) + "\n")
        self.state = {}
        self.usage = Server(usage_handler(self.state))
        self.cfg = dict(cc.DEFAULTS, claude_home=str(self.home), refresh_with_cli=False)

    def tearDown(self):
        self.usage.stop()
        self.tmp.cleanup()

    def comp(self, **kw):
        return cc.Companion(dict(self.cfg, **kw), usage_url=self.usage.url)

    def test_payload_has_session_week_and_preferred_models(self):
        p = self.comp().payload()
        self.assertEqual(self.state["auth"], "Bearer tok-123")
        self.assertEqual(p["error"], "")
        self.assertEqual(p["plan"], "Max 5x")
        self.assertEqual(p["session"]["pct"], 42.0)
        self.assertEqual(p["session"]["reset"], int(NOW) + 7200)
        self.assertEqual([b["label"] for b in p["bars"]], ["неделя", "Fable", "Opus"])
        today = time.localtime(NOW - 600).tm_yday == time.localtime().tm_yday
        self.assertEqual(p["tokens_today"], 1190 if today else 0)
        self.assertEqual(p["tokens_session"], 100 + 80 + 10 + 1000)

    def test_cache_reads_can_be_excluded_and_logs_are_read_incrementally(self):
        c = self.comp(count_cache_reads=False)
        self.assertEqual(c.payload()["tokens_session"], 190)
        with self.log.open("a") as f:
            f.write(log_line(time.time(), "m2", "r2", 5, 5))
        self.assertEqual(c.payload()["tokens_session"], 200)
        self.assertGreater(c.tokens.offsets[self.log], 0)

    def test_missing_login_and_rejected_token_become_short_errors(self):
        (self.home / ".credentials.json").unlink()
        p = self.comp().payload()
        self.assertEqual(p["error"], "нет входа в Claude Code")
        self.assertIsNone(p["session"]["pct"])
        self.assertIn("tokens_today", p)
        (self.home / ".credentials.json").write_text(json.dumps({"claudeAiOauth": {"accessToken": "x"}}))
        self.state["code"] = 401
        self.assertEqual(self.comp().payload()["error"], "войдите в Claude Code заново")
        for text in ("нет входа в Claude Code", "войдите в Claude Code заново", "Anthropic просит подождать"):
            self.assertLessEqual(len(text.encode()), 63, "влезает в поле ошибки на часах")

    def test_rate_limit_keeps_last_numbers(self):
        c = self.comp()
        first = c.payload()
        self.state["code"] = 429
        c.last_usage = c.last_usage  # уже есть прошлое чтение
        second = c.payload()
        self.assertEqual(second["session"], first["session"])
        self.assertGreater(c.backoff_until, time.time() + 60)

    def test_sends_to_clock_with_token(self):
        received = []
        clock = Server(clock_handler(received))
        try:
            host = clock.url.removeprefix("http://")
            cfg_file = self.home / "config.json"
            cc.save_config(cfg_file, dict(self.cfg, clock=host, token="s3"))
            old = cc.USAGE_URL
            cc.Companion.__init__.__defaults__ = (self.usage.url,)
            try:
                self.assertEqual(cc.main(["--config", str(cfg_file), "--once"]), 0)
            finally:
                cc.Companion.__init__.__defaults__ = (old,)
            path, token, body = received[0]
            self.assertEqual((path, token), ("/api/claude", "s3"))
            self.assertEqual(body["session"]["pct"], 42.0)
            (HERE_OUT / "payload.json").write_text(json.dumps(body, ensure_ascii=False))
        finally:
            clock.stop()

    def test_iso_and_epoch_parsing(self):
        self.assertEqual(cc.to_epoch("1970-01-01T00:01:00Z"), 60)
        self.assertEqual(cc.to_epoch(1_700_000_000_000), 1_700_000_000)
        self.assertEqual(cc.to_epoch(None), 0)
        self.assertEqual(cc.to_epoch("garbage"), 0)


HERE_OUT = Path(__file__).resolve().parent.parent / "firmware" / "sim" / "out"
HERE_OUT.mkdir(parents=True, exist_ok=True)

if __name__ == "__main__":
    unittest.main()
