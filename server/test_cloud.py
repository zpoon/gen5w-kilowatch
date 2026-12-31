#!/usr/bin/env python3
"""Off-line tests for kilowatch_cloud.py: a real server on a free port, self-hosted and
hosted (with a signed Lemon Squeezy webhook). python3 -I server/test_cloud.py"""
import hashlib
import hmac
import http.client
import http.cookiejar
import importlib
import io
import json
import os
import re
import sys
import tempfile
import threading
import time
import unittest
import urllib.parse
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


class Version(unittest.TestCase):
    def test_bumped(self):
        """Docker images others make of the server are built again when its VERSION changes, so an old number there means no updates for them"""
        with open(os.path.join(HERE, "kilowatch_cloud.py"), encoding="utf-8") as f:
            server = re.search(r'^VERSION = "([^"]+)"', f.read(), re.M).group(1)
        with open(os.path.join(HERE, "..", "VERSION"), encoding="utf-8") as f:
            app = f.read().strip()
        self.assertEqual(server, app, "bump VERSION in server/kilowatch_cloud.py with the app's VERSION")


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
        st, _ = b.post("/signup", {"username": "nick", "password": "short"})
        self.assertIn("10 characters", _)
        st, txt = b.post("/signup", {"username": "  ", "password": "correct horse battery"})
        self.assertIn("Use a user name", txt)
        self.assertNotIn("mail", b.get("/signup"))
        b.post("/signup", {"username": "Nick", "password": "correct horse battery"})
        self.assertIn("Link a car", b.get("/"))
        # sign in again, whatever the capitals; an account made with an email, before user names, still works
        b3 = Browser(base)
        self.assertIn("Wrong user name", b3.post("/login", {"username": "nik", "password": "correct horse battery"})[1])
        b3.post("/login", {"username": "nick", "password": "correct horse battery"})
        self.assertIn("Link a car", b3.get("/"))
        k.q("UPDATE accounts SET email='nick@example.com'")
        b3 = Browser(base)
        b3.post("/login", {"username": "Nick@Example.com", "password": "correct horse battery"})
        self.assertIn("Link a car", b3.get("/"))
        # a second sign-up is closed when self-hosted
        b2 = Browser(base)
        self.assertIn("Sign in", b2.get("/signup"))
        st, txt = b2.post("/signup", {"username": "x", "password": "another long one"})
        self.assertEqual(k.q1("SELECT COUNT(*) n FROM accounts")["n"], 1)

        # link the car
        b.post("/link", {"csrf": b.csrf()})
        code = k.q1("SELECT code FROM links")["code"]
        self.assertIn(code, b.get("/"))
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
                                             "month_kwh": 120.4, "month_cost": 9.5, "month_free_kwh": 40.0,
                                             "minutes_left": 550}, tok)
        self.assertEqual((st, r["commands"]), (200, []))
        self.assertNotIn("vin", k.q1("SELECT status FROM cars")["status"], "only known status keys are kept")
        page = b.get("/")
        self.assertIn("9 hr 10 min", page, "time left in hours and minutes, as in the car")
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
        self.assertIn(">63%<", b.get("/"), "63.5 reads 63, as in the car")
        self.assertEqual([c["kind"] for c in r["commands"]], ["stop"])
        self.assertEqual(api(base, "/api/car/status", {"state": "ac"}, tok)[1]["commands"], [], "sent once")
        api(base, "/api/car/ack", {"id": r["commands"][0]["id"], "ok": True, "message": "Limit lowered to 60%"}, tok)
        self.assertIn("Limit lowered to 60%", b.get("/"))

        # sessions
        api(base, "/api/car/session", {"start": 1, "end": 1796000000000, "kind": "ac", "soc0": 52, "soc1": 80,
                                      "kwh": 21.7, "place": "Home"}, tok)
        self.assertIn("21.7 kWh", b.get("/"))
        self.assertIn("<span data-t='1' data-d=1></span> Home", b.get("/"), "under the time it began, in the viewer's own time zone")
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


class Safe(unittest.TestCase):
    """what someone on the internet, or a car that isn't what it says, can try"""

    def setUp(self):
        self.k, self.srv, self.base = start("self")
        self.k.Handler.tries.clear()

    def ask(self, method, path, data=None, headers=None):
        c = http.client.HTTPConnection(self.base[7:], timeout=10)
        js = path.startswith("/api/")
        body = None if data is None else json.dumps(data) if js else urllib.parse.urlencode(data)
        c.request(method, path, body, {"Content-Type": "application/json" if js else "application/x-www-form-urlencoded", **(headers or {})})
        r = c.getresponse()
        return r.status, r.read().decode(), r.headers

    PW = "correct horse battery"

    def owner(self):
        st, _, h = self.ask("POST", "/signup", {"username": "nick", "password": self.PW})
        self.assertEqual(st, 303)
        ck = {"Cookie": h["Set-Cookie"].split(";")[0]}
        return ck, re.search(r"name=csrf value='(\w+)", self.ask("GET", "/", headers=ck)[1]).group(1)

    def linked(self, ck, csrf):
        self.ask("POST", "/link", {"csrf": csrf}, ck)
        r = self.ask("POST", "/api/link", {"code": self.k.q1("SELECT code FROM links")["code"]})
        return {"Authorization": "Bearer " + json.loads(r[1])["token"]}

    def test_tries(self):
        self.k.SCRYPT_P = 1          # quicker: a hundred of them
        self.owner()
        login = lambda pw, h=None: self.ask("POST", "/login", {"username": "nick", "password": pw}, h)
        # a header of one's own is no way round it
        n = sum("Too many" in login("wrong", {"Fly-Client-IP": "1.2.3.%d" % i})[1] for i in range(15))
        self.assertEqual(n, 5)
        self.assertIn("Too many", login(self.PW)[1], "not even with the right one for now")
        # behind a proxy each visitor has their own tries: only the address the proxy added counts
        self.assertEqual(login(self.PW, {"X-Forwarded-For": "9.9.9.9"})[0], 303)
        n = sum("Too many" in login("wrong", {"X-Forwarded-For": "%d.1.1.1, 8.8.8.8" % (i + 1)})[1] for i in range(15))
        self.assertEqual(n, 5)
        n = sum("Too many" in login("wrong", {"X-Forwarded-For": "2001:db8:1:2::%x" % (i + 1)})[1] for i in range(15))
        self.assertEqual(n, 5, "one home's IPv6 addresses together")
        # and together no more than TRIES_PEER through one proxy
        self.k.TRIES_PEER = 30
        self.assertIn("Too many", login("wrong", {"X-Forwarded-For": "7.7.7.7"})[1])
        self.k.TRIES_PEER = 200
        # signing in clears that address's
        self.k.Handler.tries.clear()
        for _ in range(3):
            for _ in range(8):
                login("wrong")
            self.assertEqual(login(self.PW)[0], 303)
        # link codes the same
        n = [self.ask("POST", "/api/link", {"code": "000000"}, {"Fly-Client-IP": "3.3.3.%d" % i})[0] for i in range(15)]
        self.assertEqual(n, [403] * 10 + [429] * 5)

    def test_setup(self):
        away = {"X-Forwarded-For": "8.8.8.8"}
        self.assertEqual(self.ask("GET", "/signup", headers=away)[0], 403)
        self.assertEqual(self.ask("POST", "/signup", {"username": "thief", "password": self.PW}, away)[0], 403)
        self.assertEqual(self.k.q1("SELECT count(*) n FROM accounts")["n"], 0)
        for home in ("192.168.1.5", "100.101.1.2", "fe80::1"):
            self.assertEqual(self.ask("GET", "/signup", headers={"X-Forwarded-For": home})[0], 200, home)
        # two at the same moment: one owner
        ts = [threading.Thread(target=self.ask, args=("POST", "/signup", {"username": "n%d" % i, "password": self.PW})) for i in range(6)]
        for t in ts:
            t.start()
        for t in ts:
            t.join()
        self.assertEqual(self.k.q1("SELECT count(*) n FROM accounts")["n"], 1)

    def test_passwords(self):
        ck, csrf = self.owner()
        # stored the old way: still right, and stored the new way after signing in
        salt = b"s" * 16
        self.k.q("UPDATE accounts SET pw=?", "scrypt$%s$%s" % (salt.hex(), hashlib.scrypt(self.PW.encode(), salt=salt, n=2 ** 14, r=8, p=1).hex()))
        self.assertIn("Wrong", self.ask("POST", "/login", {"username": "nick", "password": "wrong"})[1])
        other = {"Cookie": self.ask("POST", "/login", {"username": "nick", "password": self.PW})[2]["Set-Cookie"].split(";")[0]}
        self.assertEqual(len(self.k.q1("SELECT pw FROM accounts")["pw"].split("$")), 4)
        # a name that isn't there takes as long as one that is
        def ms(name):
            self.k.Handler.tries.clear()
            t = time.time()
            self.ask("POST", "/login", {"username": name, "password": "wrong"})
            return time.time() - t
        self.assertGreater(min(ms("nobody") for _ in range(3)), min(ms("nick") for _ in range(3)) * 0.5)
        # a new name and password need the one now, and sign the others out
        self.k.Handler.tries.clear()
        change = lambda **f: self.ask("POST", "/account", dict({"csrf": csrf, "username": "zed", "password": self.PW, "new": ""}, **f), ck)
        self.assertIn("isn&#x27;t the password", change(password="wrong")[1])
        self.assertIn("10 characters", change(new="short")[1])
        self.assertEqual(self.ask("POST", "/account", {"username": "zed", "password": self.PW}, ck)[2]["Location"], "/login", "no csrf token")
        self.assertEqual(self.k.q1("SELECT email FROM accounts")["email"], "nick")
        self.assertEqual(change()[0], 303)
        self.assertEqual(self.ask("GET", "/", headers=other)[0], 200, "only the name: they stay")
        self.assertEqual(change(new="another long password")[0], 303)
        self.assertEqual(self.ask("GET", "/", headers=other)[0], 303)
        self.assertEqual(self.ask("GET", "/", headers=ck)[0], 200)
        self.assertEqual(self.ask("POST", "/login", {"username": "zed", "password": "another long password"})[0], 303)

    def test_history(self):
        """the API returns a car's sessions and drives newest first, one page at a time, and never another account's"""
        ck, csrf = self.owner()
        car = self.linked(ck, csrf)
        for i in range(1, 6):
            self.ask("POST", "/api/car/session", {"start": i * 1000, "kwh": i}, car)
        self.ask("POST", "/api/car/drives", {"drives": [{"start": i * 1000, "km": i} for i in range(1, 4)]}, car)
        cid = self.k.q1("SELECT id FROM cars")["id"]

        def get(path, h=ck):
            st, body, _ = self.ask("GET", path, headers=h)
            return st, json.loads(body)
        st, r = get("/api/cars/%d/sessions" % cid)
        self.assertEqual((st, [s["start"] for s in r["sessions"]], r["more"]), (200, [5000, 4000, 3000, 2000, 1000], False))
        self.assertEqual(r["sessions"][0], {"start": 5000, "kwh": 5}, "as the car sent it")
        r = get("/api/cars/%d/sessions?limit=2" % cid)[1]
        self.assertEqual(([s["start"] for s in r["sessions"]], r["more"]), ([5000, 4000], True))
        r = get("/api/cars/%d/sessions?limit=2&before=4000" % cid)[1]
        self.assertEqual(([s["start"] for s in r["sessions"]], r["more"]), ([3000, 2000], True))
        r = get("/api/cars/%d/sessions?limit=2&before=2000" % cid)[1]
        self.assertEqual(([s["start"] for s in r["sessions"]], r["more"]), ([1000], False))
        self.assertEqual([d["km"] for d in get("/api/cars/%d/drives?limit=200" % cid)[1]["drives"]], [3, 2, 1])
        for bad in ("limit=0", "limit=201", "limit=x", "before=0", "before=-5", "before=1.5",
                    "limit=", "before=", "before", "before=%C2%B2", "before=" + "9" * 30):
            self.assertEqual(get("/api/cars/%d/drives?%s" % (cid, bad))[0], 400, bad)
        self.assertEqual(get("/api/cars/%d/sessions" % cid, {}), (401, {"error": "login"}))
        # another account's car and a car that doesn't exist both get 404
        self.k.q("INSERT INTO accounts (id, email, pw, created) VALUES (77,'o@x','x',0)")
        self.k.q("INSERT INTO cars (id, account, name, token, created) VALUES (77,77,'other',?,0)", self.k.sha("other"))
        self.k.q("INSERT INTO sessions (car, start, data) VALUES (77, 1, '{}')")
        for path in ("/api/cars/77/sessions", "/api/cars/78/drives", "/api/cars/x/sessions"):
            self.assertEqual(get(path)[0], 404, path)
        # the page's Stop form uses the same lookup, so an id too long for SQLite redirects like an unknown car
        self.assertEqual(self.ask("POST", "/car/%s/stop" % ("9" * 20), {"csrf": csrf}, ck)[0], 303)

    def test_page(self):
        ck, csrf = self.owner()
        st, page, h = self.ask("GET", "/", headers=ck)
        script = re.search("<script>(.*?)</script>", page, re.S).group(1)
        import base64
        self.assertIn("'sha256-%s'" % base64.b64encode(hashlib.sha256(script.encode()).digest()).decode(), h["Content-Security-Policy"])
        self.assertEqual((page.count("<script"), len(re.findall(r"\son\w+=", page))), (1, 0), "the browser runs nothing but that script")
        self.assertNotIn("Python", h["Server"])
        # the cookie: HTTPS only when a proxy says that's what the browser used
        login = lambda h: self.ask("POST", "/login", {"username": "nick", "password": self.PW}, h)[2]["Set-Cookie"]
        self.assertNotIn("Secure", login({}))
        self.assertIn("; Secure", login({"X-Forwarded-Proto": "https"}))
        # what a car sends can't put anything in the page, or break it
        car = self.linked(ck, csrf)
        bad = [{"range": 5, "range_unit": "<script>x"}, {"battery": "abc", "power_kw": [1], "charging": True, "minutes_left": "x"}, {"place": "x" * 9000},
               {"battery": 1e300, "month_kwh": 5, "month_cost": "x"}, {"state": {"a": 1}, "smart_charging": "planned", "smart_limit": "x"}]
        for s in bad:
            self.assertEqual(self.ask("POST", "/api/car/status", s, car)[0], 200)
            st, page, _ = self.ask("GET", "/", headers=ck)
            self.assertEqual((st, "<script>x" in page), (200, False), str(s)[:60])
        self.assertEqual(self.ask("POST", "/api/car/session", {"start": 5, "end": "x", "soc0": "<b>", "kwh": [1], "place": "<b>"}, car)[0], 200)
        self.assertEqual(self.ask("POST", "/api/car/session", {"start": 10 ** 30}, car)[0], 400)
        self.assertEqual(self.ask("POST", "/api/car/drives", {"drives": [{"start": 5, "km": "x", "kwh": True, "from": "<b>"}]}, car)[0], 200)
        st, page, _ = self.ask("GET", "/", headers=ck)
        self.assertEqual((st, "<b>" in page), (200, False))
        # a car nobody knows can be sent away
        cid = self.k.q1("SELECT id FROM cars")["id"]
        self.assertIn("/car/%d/delete" % cid, page)
        self.ask("POST", "/car/%d/delete" % cid, {"csrf": csrf}, ck)
        self.assertEqual(self.ask("POST", "/api/car/status", {}, car)[0], 401)

    def test_large(self):
        z = io.BytesIO()
        with zipfile.ZipFile(z, "w", zipfile.ZIP_DEFLATED) as f:
            f.writestr("info.txt", b"0" * (self.k.MAX_UNPACKED + 1))
        self.assertLess(len(z.getvalue()), 1 << 20)
        self.assertFalse(self.k.whole_backup(z.getvalue()), "small, but huge once unpacked")

    def test_process(self):
        """as it's really started: the data for its own user only, and only so many connections"""
        import socket
        import subprocess
        d = tempfile.mkdtemp()
        db = os.path.join(d, "t.db")
        open(db, "w").close()
        os.chmod(db, 0o644)
        s = socket.socket(); s.bind(("127.0.0.1", 0)); port = s.getsockname()[1]; s.close()
        p = subprocess.Popen([sys.executable, "-I", os.path.join(HERE, "kilowatch_cloud.py")], stderr=subprocess.DEVNULL,
                             env=dict(os.environ, KW_DB=db, KW_PORT=str(port), KW_MODE="self"))
        def up():
            try:
                return urllib.request.urlopen("http://127.0.0.1:%d/healthz" % port, timeout=5).read() == b"ok"
            except OSError:
                return False
        try:
            for _ in range(100):
                if up():
                    break
                time.sleep(0.1)
            self.assertEqual({os.stat(os.path.join(d, f)).st_mode & 0o77 for f in os.listdir(d)}, {0})
            idle = [socket.create_connection(("127.0.0.1", port)) for _ in range(self.k.MAX_CONNECTIONS)]
            time.sleep(0.3)
            self.assertFalse(up(), "full")
            for c in idle:
                c.close()
            time.sleep(0.5)
            self.assertTrue(up(), "and room again")
        finally:
            p.kill()
            p.wait()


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
