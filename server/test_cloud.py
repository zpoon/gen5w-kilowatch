#!/usr/bin/env python3
"""Off-line tests for kilowatch_cloud.py: a real server on a free port, self-hosted and
hosted (with a signed Lemon Squeezy webhook). python3 -I server/test_cloud.py"""
import hashlib
import hmac
import http.cookiejar
import importlib
import json
import os
import re
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
SECRET = "whsec-test"


def start(mode):
    d = tempfile.mkdtemp()
    os.environ.update(KW_DB=os.path.join(d, "t.db"), KW_MODE=mode, LS_WEBHOOK_SECRET=SECRET,
                      LS_CHECKOUT_URL="https://example.lemonsqueezy.com/buy/abc", KW_SECURE="0")
    import kilowatch_cloud as k
    k = importlib.reload(k)
    k._db = None
    srv = k.ThreadingHTTPServer(("127.0.0.1", 0), k.Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return k, srv, "http://127.0.0.1:%d" % srv.server_address[1]


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **kw):
        return None


class Browser:
    def __init__(self, base):
        self.base = base
        self.jar = http.cookiejar.CookieJar()
        self.op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def get(self, path):
        with self.op.open(self.base + path) as r:
            return r.read().decode()

    def post(self, path, data, origin=None):
        body = "&".join("%s=%s" % (k, urllib.request.quote(str(v))) for k, v in data.items()).encode()
        req = urllib.request.Request(self.base + path, data=body)
        if origin:
            req.add_header("Origin", origin)
        try:
            with self.op.open(req) as r:
                return r.status, r.read().decode()
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode()

    def csrf(self):
        m = re.search(r"name=csrf value='([0-9a-f]+)'", self.get("/"))
        return m.group(1) if m else ""


def api(base, path, obj, token=None):
    req = urllib.request.Request(base + path, data=json.dumps(obj).encode(), headers={"Content-Type": "application/json"})
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


class SelfHosted(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.k, cls.srv, cls.base = start("self")

    def test_flow(self):
        k, base = self.k, self.base
        b = Browser(base)
        self.assertIn("Create the owner account", b.get("/"))
        st, _ = b.post("/signup", {"email": "nick@example.com", "password": "short"})
        self.assertIn("10 characters", _)
        b.post("/signup", {"email": "Nick@Example.com", "password": "correct horse battery"})
        self.assertIn("Link a car", b.get("/"))
        # a second sign-up is closed when self-hosted
        b2 = Browser(base)
        self.assertIn("Sign in", b2.get("/signup"))
        st, txt = b2.post("/signup", {"email": "x@example.com", "password": "another long one"})
        self.assertEqual(k.q1("SELECT COUNT(*) n FROM accounts")["n"], 1)

        # link the car
        b.post("/link", {"csrf": b.csrf()})
        code = k.q1("SELECT code FROM links")["code"]
        self.assertIn(code, b.get("/?code=" + code))
        st, r = api(base, "/api/link", {"code": "000000" if code != "000000" else "111111", "name": "Ioniq 5"})
        self.assertEqual(st, 403)
        st, r = api(base, "/api/link", {"code": code, "name": "Ioniq 5"})
        self.assertEqual(st, 200)
        tok = r["token"]
        self.assertEqual(api(base, "/api/link", {"code": code})[0], 403, "a code works once")

        # status, then a stop queued from the page reaches the car on its next check-in
        st, r = api(base, "/api/car/status", {"state": "ac", "battery": 63.0, "power_kw": 6.6, "charging": True,
                                             "control": True, "stopped": False, "vin": "SHOULD-NOT-BE-KEPT",
                                             "precondition": "on", "full_charge": "monthly", "full_charge_back": "AC 80%",
                                             "month_kwh": 120.4, "month_cost": 9.5, "month_free_kwh": 40.0}, tok)
        self.assertEqual((st, r["commands"]), (200, []))
        self.assertNotIn("vin", k.q1("SELECT status FROM cars")["status"], "only known status keys are kept")
        page = b.get("/")
        self.assertIn("63%", page)
        self.assertIn("Warming the battery", page)
        self.assertIn("then back to AC 80%", page)
        self.assertIn("40.0 kWh free", page)
        self.assertIn("Stop charging", page)
        car = k.q1("SELECT id FROM cars")["id"]
        self.assertEqual(b.post("/car/%d/stop" % car, {"csrf": "wrong"})[0], 200)   # redirected to login, nothing queued
        self.assertIsNone(k.q1("SELECT id FROM commands"))
        self.assertEqual(b.post("/car/%d/stop" % car, {"csrf": b.csrf()}, origin="https://evil.example")[0], 403)
        b.post("/car/%d/stop" % car, {"csrf": b.csrf()})
        self.assertIn("waiting for the car", b.get("/"))
        st, r = api(base, "/api/car/status", {"state": "ac", "battery": 63.5}, tok)
        self.assertEqual([c["kind"] for c in r["commands"]], ["stop"])
        self.assertEqual(api(base, "/api/car/status", {"state": "ac"}, tok)[1]["commands"], [], "sent once")
        api(base, "/api/car/ack", {"id": r["commands"][0]["id"], "ok": True, "message": "Limit lowered to 60%"}, tok)
        self.assertIn("Limit lowered to 60%", b.get("/"))

        # sessions
        api(base, "/api/car/session", {"start": 1, "end": 1796000000000, "kind": "ac", "soc0": 52, "soc1": 80,
                                      "kwh": 21.7, "place": "Home"}, tok)
        self.assertIn("21.7 kWh", b.get("/"))
        # someone else's token
        self.assertEqual(api(base, "/api/car/status", {}, "nope")[0], 401)
        self.assertEqual(b.get("/healthz") if False else urllib.request.urlopen(base + "/healthz").read(), b"ok")


class Hosted(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.k, cls.srv, cls.base = start("hosted")

    def hook(self, obj, secret=SECRET):
        raw = json.dumps(obj).encode()
        sig = hmac.new(secret.encode(), raw, hashlib.sha256).hexdigest()
        req = urllib.request.Request(self.base + "/webhooks/lemonsqueezy", data=raw, headers={"X-Signature": sig})
        try:
            with urllib.request.urlopen(req) as r:
                return r.status
        except urllib.error.HTTPError as e:
            return e.code

    def test_paywall(self):
        k, base = self.k, self.base
        b = Browser(base)
        b.post("/signup", {"email": "a@example.com", "password": "a long password"})
        page = b.get("/")
        self.assertIn("Subscribe", page)
        self.assertIn("checkout[custom][account_id]=1", page)
        self.assertNotIn("Link a car", page, "no linking before paying")
        acct = k.q1("SELECT id FROM accounts")["id"]
        k.q("INSERT INTO links (code, account, expires) VALUES ('123456', ?, ?)", acct, k.now() + 600)
        st, r = api(base, "/api/link", {"code": "123456"})
        tok = r["token"]
        self.assertEqual(api(base, "/api/car/status", {"battery": 50}, tok)[0], 402, "unpaid: refused")

        ev = {"meta": {"event_name": "subscription_created", "custom_data": {"account_id": str(acct)}},
              "data": {"id": "sub_1", "attributes": {"status": "active", "renews_at": "2099-01-01T00:00:00.000000Z",
                                                      "user_email": "a@example.com"}}}
        self.assertEqual(self.hook(ev, "wrong secret"), 401)
        self.assertEqual(self.hook(ev), 200)
        self.assertEqual(api(base, "/api/car/status", {"battery": 50}, tok)[0], 200, "paid: works")
        self.assertIn("Paid until Jan 01, 2099", b.get("/"))

        ev["meta"]["event_name"] = "subscription_expired"
        self.hook(ev)
        self.assertEqual(api(base, "/api/car/status", {"battery": 50}, tok)[0], 402, "expired: refused again")

        # matched by email when there's no custom data
        ev = {"meta": {"event_name": "subscription_payment_success"},
              "data": {"id": "sub_1", "attributes": {"status": "active", "renews_at": "2098-06-01T00:00:00Z", "user_email": "A@example.com "}}}
        self.hook(ev)
        self.assertEqual(api(base, "/api/car/status", {"battery": 51}, tok)[0], 200)

        b2 = Browser(base)
        b2.post("/signup", {"email": "b@example.com", "password": "another long password"})
        self.assertIn("Subscribe", b2.get("/"), "open sign-up when hosted")
        # (random tokens on the page, the sign-out form's csrf, can hold "51" by chance)
        page = re.sub(r"[0-9a-f]{16,}", "", b2.get("/"))
        self.assertNotIn("51", page, "accounts don't see each other's cars")


if __name__ == "__main__":
    unittest.main(verbosity=2)
