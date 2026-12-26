#!/usr/bin/env python3
"""Off-line tests for kilowatch_cloud.py: a real server on a free port, self-hosted and
hosted (with a signed Lemon Squeezy webhook). python3 -I server/test_cloud.py"""
import hashlib
import hmac
import http.cookiejar
import importlib
import io
import json
import os
import re
import sys
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
import zipfile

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
        # drives: kept, shown against the usual, deleted when the car says so
        d = {"start": 10, "end": 1796000000000, "km": 21.5, "kwh": 5.5, "drive_kwh": 3.5, "climate_kwh": 1.8, "electronics_kwh": 0.2, "battery_kwh": 0,
             "recovered_kwh": 0.87, "from": "Home", "to": "<b>Work", "vs_usual": 22.0, "driving": 6.0, "cost": 0.78, "vin": "NO"}
        self.assertEqual(api(base, "/api/car/drives", {"drives": [d, {"start": "x"}, 5]}, tok)[0], 200)
        api(base, "/api/car/drives", {"drives": [d]}, tok)
        self.assertEqual(k.q1("SELECT count(*) n FROM drives")["n"], 1, "the same drive once")
        self.assertNotIn('"vin"', k.q1("SELECT data FROM drives")["data"])
        page = b.get("/")
        for x in ("Home → &lt;b&gt;Work", "2.4 mi/kWh", "22% more than usual", "driving added 6%", "0.9 kWh recovered"):
            self.assertIn(x, page)
        self.assertEqual(api(base, "/api/car/drives", {"drives": "x"}, tok)[0], 400)

        # backups: only a linked car's, only whole zips; back to any car of the account, and to nobody else
        def raw(path, data=None, token=tok):
            rq = urllib.request.Request(base + path, data=data, headers={"Authorization": "Bearer " + token})
            try:
                with urllib.request.urlopen(rq) as x:
                    return x.status, x.read()
            except urllib.error.HTTPError as x:
                return x.code, x.read()
        z = io.BytesIO()
        with zipfile.ZipFile(z, "w") as f:
            f.writestr("info.txt", "kilowatch-backup 1\n" + "x" * 100000)
        z = z.getvalue()
        self.assertGreater(len(z), 64 * 1024)
        self.assertEqual(raw("/api/car/backup", z)[0], 200)
        self.assertEqual(raw("/api/car/backup", b"not a zip")[0], 400)
        self.assertEqual(raw("/api/car/backup", z[:-40])[0], 400)
        self.assertEqual(raw("/api/car/backup", z, "nope")[0], 401)
        self.assertEqual(raw("/api/car/backups", token="nope")[0], 401)
        lst = json.loads(raw("/api/car/backups")[1])["backups"]
        self.assertEqual(len(lst), 1)
        self.assertEqual(raw("/api/car/backup/%d" % lst[0]["id"])[1], z)
        self.assertEqual(raw("/api/car/backup/999")[0], 404)
        self.assertIn("Delete all backups", b.get("/"))
        with b.op.open(base + "/backup/%d" % lst[0]["id"]) as x:
            self.assertEqual(x.read(), z)
        with self.assertRaises(urllib.error.HTTPError):
            urllib.request.urlopen(base + "/backup/%d" % lst[0]["id"])   # not signed in
        # another account's car sees none of it
        k.q("INSERT INTO accounts (id, email, pw, created) VALUES (77,'o@x','x',0)")
        k.q("INSERT INTO cars (id, account, name, token, created) VALUES (77,77,'other',?,0)", k.sha("other"))
        self.assertEqual(json.loads(raw("/api/car/backups", token="other")[1])["backups"], [])
        self.assertEqual(raw("/api/car/backup/%d" % lst[0]["id"], token="other")[0], 404)
        k.q("DELETE FROM cars WHERE id=77"); k.q("DELETE FROM accounts WHERE id=77")
        # old ones go: the newest 14 stay, and one for each month before
        for i in range(400):
            k.q("INSERT INTO backups (account, car, name, created, data) VALUES (?,?,?,?,?)", 1, car, "x", k.now() - 86400 * (i + 1), b"x")
        k.trim_backups(car)
        self.assertTrue(24 <= k.q1("SELECT count(*) n FROM backups")["n"] <= 26)
        # deleting the drives on the car takes them out of here, backups included
        self.assertEqual(api(base, "/api/car/forget-drives", {}, tok)[0], 200)
        self.assertEqual((k.q1("SELECT count(*) n FROM drives")["n"], k.q1("SELECT count(*) n FROM backups")["n"]), (0, 0))
        # unlinked: nothing stays for a car that gets the same id, but the account keeps the backups
        api(base, "/api/car/drives", {"drives": [d]}, tok); raw("/api/car/backup", z)
        self.assertEqual(api(base, "/api/car/unlink", {}, tok)[0], 200)
        for t in ("cars", "sessions", "drives", "commands"):
            self.assertEqual(k.q1("SELECT count(*) n FROM " + t)["n"], 0, t)
        b.post("/link", {"csrf": b.csrf()})
        tok = api(base, "/api/link", {"code": k.q1("SELECT code FROM links")["code"], "name": "New"})[1]["token"]
        self.assertEqual(len(json.loads(raw("/api/car/backups", token=tok)[1])["backups"]), 1)
        # drives deleted after linking again: also out of the backups from before, which keep the rest
        old = io.BytesIO()
        with zipfile.ZipFile(old, "w") as f:
            for name in ("info.txt", "sessions.csv", "drives.csv"):
                f.writestr(name, name + " text")
        k.q("UPDATE backups SET data=?", old.getvalue())
        k.q("INSERT INTO backups (account, car, name, created, data) VALUES (1, 0, 'x', 5, ?)", b"damaged")
        k.q("INSERT INTO backups (account, car, name, created, data) VALUES (77, 0, 'other', 5, ?)", old.getvalue())
        self.assertEqual(api(base, "/api/car/forget-drives", {}, tok)[0], 200)
        left = json.loads(raw("/api/car/backups", token=tok)[1])["backups"]
        self.assertEqual(len(left), 1)
        with zipfile.ZipFile(io.BytesIO(raw("/api/car/backup/%d" % left[0]["id"], token=tok)[1])) as f:
            self.assertEqual({x: f.read(x) for x in f.namelist()}, {"info.txt": b"info.txt text", "sessions.csv": b"sessions.csv text"})
        self.assertEqual(bytes(k.q1("SELECT data FROM backups WHERE account=77")["data"]), old.getvalue(), "another account's stay as they are")
        k.q("DELETE FROM backups WHERE account=77")
        b.post("/backups/delete", {"csrf": b.csrf()})
        self.assertNotIn("Delete all backups", b.get("/"))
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
