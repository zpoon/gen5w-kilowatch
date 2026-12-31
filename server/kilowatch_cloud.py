#!/usr/bin/env python3
"""Kilowatch Cloud: keeps each car's last status, charging sessions and queued stop/resume
requests, so a phone can see the car while its head unit is asleep.

One file, Python standard library only (sqlite3, hashlib.scrypt, http.server), so the same
server runs self-hosted (Docker, a Raspberry Pi, a NAS) and as the hosted service on Fly.io.

How it fits together
- People sign in on the web page. The car is linked with a 6-digit code from that page,
  typed on the car (Kilowatch > Settings > Remote access > Your server); the car then holds its own token.
- The car posts its status while the head unit is awake (and online). Each answer carries
  any stop/resume requests queued from the web page; the car runs them (only if the owner
  allowed it on the car) and reports back. A request waits until the car next checks in.
- Nothing here can reach a sleeping car, and the server never sees the car's location:
  places and geofences stay on the car.
- The car also sends its drive log (distances, energy, names of places) and, about once a day when
  something changed, a backup: a zip with its logs, places (without their position) and settings.
  A car linked to the same account can get it back.

Settings (environment)
  KW_DB            sqlite file (default ./kilowatch.db; /data/kilowatch.db on Fly)
  KW_PORT          port (default 8080)
  KW_MODE          "self" (default): one owner account, made on the first visit, no billing.
                   "hosted": open sign-up, cars work while the account is paid (Lemon Squeezy).
  KW_SECURE        1 to always mark cookies Secure (default 1 when hosted; else it's done by itself when a proxy says HTTPS)
  KW_SETUP_ANYWHERE  1 to let the owner account be made from the internet (default: the home network, Tailscale or this computer only)
  LS_CHECKOUT_URL  Lemon Squeezy checkout link for the yearly product (hosted)
  LS_WEBHOOK_SECRET  signing secret of the Lemon Squeezy webhook (hosted)
  KW_PRICE         price shown on the page (default "$15 a year")

  python3 kilowatch_cloud.py            run the server
"""
import base64
import hashlib
import hmac
import html
import io
import ipaddress
import json
import math
import os
import secrets
import sqlite3
import sys
import threading
import time
import zipfile
import zlib
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, quote, urlparse

VERSION = "0.2.3"
DB = os.environ.get("KW_DB", "kilowatch.db")
MODE = os.environ.get("KW_MODE", "self")
HOSTED = MODE == "hosted"
SECURE = os.environ.get("KW_SECURE", "1" if HOSTED else "0") == "1"
SETUP_ANYWHERE = os.environ.get("KW_SETUP_ANYWHERE", "0") == "1"
CHECKOUT = os.environ.get("LS_CHECKOUT_URL", "")
WEBHOOK_SECRET = os.environ.get("LS_WEBHOOK_SECRET", "")
PRICE = os.environ.get("KW_PRICE", "$15 a year")
COMMAND_TTL = 12 * 3600          # a queued stop/resume no car picked up is dropped after this
LINK_TTL = 15 * 60
SESSION_TTL = 30 * 86400
MAX_BODY = 64 * 1024
MAX_BACKUP = 8 * 1024 * 1024
MAX_UNPACKED = 64 * 1024 * 1024  # one file in a backup; four times that for all of them
MAX_CONNECTIONS = 100
TRIES, TRIES_PEER = 10, 200      # wrong passwords or codes in ten minutes: from one address, and through one proxy
KEEP_BACKUPS = 14                # a car's newest ones, and the last of each of the 12 months before
STATUS_KEYS = {"state", "time", "battery", "limit_ac", "limit_dc", "plugged", "charging", "power_kw", "power_estimated",
               "minutes_left", "range", "range_unit", "session_kwh", "last_session_end", "last_session_kwh",
               "battery_temp_c", "conditioning",
               "control", "stopped", "can_stop", "stop_note", "place", "app_version",
               "precondition", "full_charge", "full_charge_back", "month_kwh", "month_cost", "month_free_kwh",
               "temp_unit", "odometer", "outside_temp_c", "efficiency", "efficiency_unit",
               "battery_health", "charge_port", "smart_charging", "smart_start", "smart_ready", "smart_limit",
               "next_trip_to", "next_trip_battery", "month_drive_distance", "month_drive_kwh"}
SESSION_KEYS = {"start", "end", "kind", "soc0", "soc1", "kwh", "cost", "peak_kw", "estimated", "place"}
DRIVE_KEYS = {"start", "end", "km", "kwh", "drive_kwh", "climate_kwh", "electronics_kwh", "battery_kwh", "losses_kwh", "recovered_kwh",
              "soc0", "soc1", "outside_c", "cost", "from", "to", "vs_usual", "driving", "hard_starts", "hard_braking"}

_lock = threading.Lock()
_db = None


# ------------------------------------------------------------------------- storage

def db():
    global _db
    if _db is None:
        _db = sqlite3.connect(DB, check_same_thread=False, isolation_level=None)
        _db.row_factory = sqlite3.Row
        _db.executescript("""
            PRAGMA journal_mode=WAL;
            CREATE TABLE IF NOT EXISTS accounts (id INTEGER PRIMARY KEY, email TEXT UNIQUE NOT NULL,
                pw TEXT NOT NULL, created INTEGER NOT NULL, paid_until INTEGER NOT NULL DEFAULT 0,
                subscription TEXT NOT NULL DEFAULT '');
            CREATE TABLE IF NOT EXISTS logins (token TEXT PRIMARY KEY, account INTEGER NOT NULL,
                created INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS cars (id INTEGER PRIMARY KEY, account INTEGER NOT NULL,
                name TEXT NOT NULL, token TEXT UNIQUE NOT NULL, created INTEGER NOT NULL,
                last_seen INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT '{}');
            CREATE TABLE IF NOT EXISTS links (code TEXT PRIMARY KEY, account INTEGER NOT NULL,
                expires INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS commands (id INTEGER PRIMARY KEY, car INTEGER NOT NULL,
                kind TEXT NOT NULL, created INTEGER NOT NULL, state TEXT NOT NULL DEFAULT 'pending',
                result TEXT NOT NULL DEFAULT '', done INTEGER NOT NULL DEFAULT 0);
            CREATE TABLE IF NOT EXISTS sessions (id INTEGER PRIMARY KEY, car INTEGER NOT NULL,
                start INTEGER NOT NULL, data TEXT NOT NULL, UNIQUE(car, start));
            CREATE TABLE IF NOT EXISTS drives (id INTEGER PRIMARY KEY, car INTEGER NOT NULL,
                start INTEGER NOT NULL, data TEXT NOT NULL, UNIQUE(car, start));
            CREATE TABLE IF NOT EXISTS backups (id INTEGER PRIMARY KEY, account INTEGER NOT NULL,
                car INTEGER NOT NULL, name TEXT NOT NULL, created INTEGER NOT NULL, data BLOB NOT NULL);
        """)
    return _db


def q(sql, *args):
    with _lock:
        return db().execute(sql, args).fetchall()


def q1(sql, *args):
    r = q(sql, *args)
    return r[0] if r else None


def now():
    return int(time.time())


def forget_car(car, backups=False):
    """a car and all that came from it; an id is used again, so nothing may stay behind for the next car.
    Its backups stay for the account unless asked for: they are what a new link restores from."""
    for t in ("commands", "sessions", "drives") + (("backups",) if backups else ()):
        q("DELETE FROM %s WHERE car=?" % t, car)
    q("UPDATE backups SET car=0 WHERE car=?", car)
    q("DELETE FROM cars WHERE id=?", car)


def forget_in_old_backups(account):
    """the drives out of the backups from before the car was linked again, which nothing ties to it any more; the rest of each stays"""
    for b in q("SELECT id FROM backups WHERE account=? AND car=0", account):
        try:
            out = io.BytesIO()
            with zipfile.ZipFile(io.BytesIO(q1("SELECT data FROM backups WHERE id=?", b["id"])["data"])) as old, \
                    zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as new:
                for name in old.namelist():
                    if name != "drives.csv":
                        new.writestr(name, old.read(name))
        except (zipfile.BadZipFile, zlib.error, EOFError):   # nobody can restore it, and what's in it can't be told
            q("DELETE FROM backups WHERE id=?", b["id"])
        else:
            q("UPDATE backups SET data=? WHERE id=?", out.getvalue(), b["id"])


def trim_backups(car):
    rows = q("SELECT id, created FROM backups WHERE car=? ORDER BY created DESC, id DESC", car)
    keep = {r["id"] for r in rows[:KEEP_BACKUPS]}
    months = []
    for r in rows[KEEP_BACKUPS:]:
        m = datetime.fromtimestamp(r["created"], timezone.utc).strftime("%Y-%m")
        if m not in months and len(months) < 12:
            months.append(m)
            keep.add(r["id"])
    for r in rows:
        if r["id"] not in keep:
            q("DELETE FROM backups WHERE id=?", r["id"])


def sha(s):
    return hashlib.sha256(s.encode()).hexdigest()


SCRYPT_P = 5                             # OWASP's figure for n=2^14, r=8; 1 until 0.2.3 (three parts, no p)
_hashing = threading.Semaphore(2)        # 16 MB and a core each: no more at once, whoever asks


def scrypt(pw, salt, p):
    with _hashing:
        return hashlib.scrypt(pw.encode("utf-8", "replace"), salt=salt, n=2 ** 14, r=8, p=p).hex()


def hash_pw(pw):
    salt = secrets.token_bytes(16)
    return "scrypt$%d$%s$%s" % (SCRYPT_P, salt.hex(), scrypt(pw, salt, SCRYPT_P))


def check_pw(pw, stored):
    try:
        parts = stored.split("$")
        p = int(parts[1]) if len(parts) == 4 else 1
        return hmac.compare_digest(scrypt(pw, bytes.fromhex(parts[-2]), p), parts[-1])
    except Exception:
        return False


NOBODY = "scrypt$%d$%s$%s" % (SCRYPT_P, "00" * 16, "00" * 64)   # checked for a name that isn't there, so it takes as long


def address(s):
    try:
        return ipaddress.ip_address(s.strip())
    except ValueError:
        return None


def at_home(a):
    """this computer, a home network or Tailscale (100.64.0.0/10)"""
    return a is not None and (a.is_private or a.is_loopback or a.is_link_local
                              or a.version == 4 and a in ipaddress.ip_network("100.64.0.0/10"))


def plain(body, keys, most=300):
    """what a car sent, as far as it's known and simple: no lists or objects, text cut, no numbers that aren't"""
    out = {}
    for k, v in body.items():
        if k in keys and (v is None or isinstance(v, (bool, str)) or isinstance(v, (int, float)) and math.isfinite(v) and abs(v) < 1e15):
            out[k] = v[:most] if isinstance(v, str) else v
    return out


def whole_backup(data):
    """a whole zip that doesn't unpack to something huge"""
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            sizes = [i.file_size for i in z.infolist()]
        return max(sizes, default=0) <= MAX_UNPACKED and sum(sizes) <= 4 * MAX_UNPACKED
    except (zipfile.BadZipFile, ValueError, OSError, EOFError, NotImplementedError):
        return False


def active(account):
    """may this account's cars use the server? (always, self-hosted)"""
    return not HOSTED or account["paid_until"] > now()


# ------------------------------------------------------------------------- Lemon Squeezy

def ls_verify(raw, signature):
    if not WEBHOOK_SECRET or not signature:
        return False
    want = hmac.new(WEBHOOK_SECRET.encode(), raw, hashlib.sha256).hexdigest()
    return hmac.compare_digest(want, signature.strip())


def ls_time(s):
    if not s:
        return 0
    try:
        return int(datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp())
    except ValueError:
        return 0


def ls_event(body):
    """apply one webhook event; returns what it did (for the log and tests)"""
    meta = body.get("meta") or {}
    event = meta.get("event_name", "")
    attrs = ((body.get("data") or {}).get("attributes")) or {}
    custom = meta.get("custom_data") or {}
    acct = None
    if str(custom.get("account_id", "")).isdigit():
        acct = q1("SELECT * FROM accounts WHERE id=?", int(custom["account_id"]))
    if acct is None and attrs.get("user_email"):
        acct = q1("SELECT * FROM accounts WHERE email=?", attrs["user_email"].strip().lower())
    if acct is None:
        return "no account"
    sub = str((body.get("data") or {}).get("id", ""))
    if event in ("subscription_created", "subscription_updated", "subscription_resumed",
                 "subscription_payment_success", "subscription_unpaused"):
        status = attrs.get("status", "")
        until = ls_time(attrs.get("renews_at")) or ls_time(attrs.get("ends_at"))
        if status in ("active", "on_trial", "past_due", "cancelled") and until:
            q("UPDATE accounts SET paid_until=?, subscription=? WHERE id=?", until, sub, acct["id"])
            return "paid until %d" % until
        if status in ("expired", "unpaid", "paused"):
            q("UPDATE accounts SET paid_until=? WHERE id=?", now(), acct["id"])
            return "stopped (%s)" % status
        return "ignored status " + status
    if event == "subscription_cancelled":
        until = ls_time(attrs.get("ends_at"))
        if until:
            q("UPDATE accounts SET paid_until=? WHERE id=?", until, acct["id"])
        return "cancelled, paid until %d" % until
    if event == "subscription_expired":
        q("UPDATE accounts SET paid_until=? WHERE id=?", now(), acct["id"])
        return "expired"
    return "ignored " + event


def checkout_link(acct):
    if not CHECKOUT:
        return ""
    sep = "&" if "?" in CHECKOUT else "?"
    return CHECKOUT + sep + "checkout[email]=" + quote(acct["email"]) + "&checkout[custom][account_id]=" + str(acct["id"])


# ------------------------------------------------------------------------- pages

STYLE = """<meta name=viewport content='width=device-width,initial-scale=1'><style>
body{margin:0;background:#080D12;color:#E8EDF2;font:16px -apple-system,system-ui,Segoe UI,Roboto,sans-serif}
.w{max-width:480px;margin:0 auto;padding:28px 20px}.b{color:#3DC4E6;font-weight:600;letter-spacing:.08em;font-size:13px}
.c{background:linear-gradient(160deg,#1C2A37,#0F171F);border:1px solid #22303D;border-radius:18px;padding:20px;margin-top:16px}
.l{color:#A9B4C0;font-size:12px;letter-spacing:.08em;text-transform:uppercase}
.r{display:flex;justify-content:space-between;padding:9px 0;border-top:1px solid #1E2A36}.r:first-child{border:0}.r>span:first-child{color:#A9B4C0}.r>span+span{text-align:right}
input{width:100%;box-sizing:border-box;font-size:17px;background:#0A1016;color:#E8EDF2;border:1px solid #2A3A48;border-radius:12px;padding:12px;margin:6px 0}
button,.btn{display:block;text-align:center;text-decoration:none;margin-top:12px;width:100%;box-sizing:border-box;font-size:17px;padding:13px;border:0;border-radius:26px;background:#3DC4E6;color:#06161C;font-weight:600}
.sec{background:#2E3A47;color:#E8EDF2}.amb{background:#E8A33A}.m{color:#8D99A6;font-size:13px}a{color:#3DC4E6}
.d{padding:12px 0;border-top:1px solid #1E2A36}.t{display:flex;justify-content:space-between;gap:12px}.bar{display:flex;gap:2px;height:7px;margin:8px 0}.bar i{border-radius:3px;min-width:3px}
.k{display:inline-block;width:10px;height:10px;border-radius:3px;margin:0 5px 0 8px}.code{font-size:40px;letter-spacing:.2em;color:#3DC4E6;font-weight:300}</style>"""

STATE = {"ac": "Charging", "dc": "Fast charging", "waiting": "Plugged in, waiting", "done": "Charge complete",
         "stopped": "Charging stopped", "v2l": "V2L on", "idle": "Parked", "unplugged": "Not plugged in",
         "unknown": "Waiting for the car"}


# the page's only script: times as the phone shows them, a question before anything is deleted, and itself again every minute
SCRIPT = ("document.querySelectorAll('[data-t]').forEach(function(x){var t=+x.dataset.t;if(t)x.textContent=new Date(t).toLocaleString([],"
          "x.dataset.d?{month:'short',day:'numeric',hour:'numeric',minute:'2-digit'}:{hour:'numeric',minute:'2-digit'})});"
          "document.querySelectorAll('[data-ask]').forEach(function(x){x.addEventListener('submit',function(v){if(!confirm(x.dataset.ask))v.preventDefault()})});"
          "setTimeout(function(){if(!document.querySelector('details[open]'))location.replace('/')},60000)")
CSP = ("default-src 'none'; style-src 'unsafe-inline'; script-src 'sha256-%s'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'"
       % base64.b64encode(hashlib.sha256(SCRIPT.encode()).digest()).decode())


def page(title, body):
    return ("<!doctype html><html><head><meta charset=utf-8><title>%s</title>%s</head><body><div class=w>"
            "<div class=b>&#9889; KILOWATCH</div>%s</div></body></html>") % (html.escape(title), STYLE, body)


def e(s):
    return html.escape(str(s))


def ago(t):
    if not t:
        return "never"
    d = now() - int(t)
    if d < 90:
        return "just now"
    if d < 5400:
        return "%d min ago" % (d // 60)
    if d < 172800:
        return "%d h ago" % (d // 3600)
    return "%d days ago" % (d // 86400)


def fmt(v, d=0, unit=""):
    v = number(v)
    return "—" if v is None else ("%." + str(d) + "f%s") % (float(v), unit)


def duration(minutes):
    """as on the car's screen (Format.duration): 45 min, 9 hr 10 min"""
    m = int(minutes)
    return "%d min" % m if m < 60 else "%d hr %02d min" % (m // 60, m % 60)


def level(v):
    """a battery level as the car shows it: the half percent dropped, not rounded up"""
    return None if number(v) is None else int(v + 0.01)


def car_card(car, csrf):
    s = json.loads(car["status"] or "{}")
    rows = []
    if s.get("charging"):
        rows += [("Power", fmt(s.get("power_kw"), 1, " kW (estimated)" if s.get("power_estimated") else " kW")),
                 ("Time to limit", "—" if number(s.get("minutes_left")) is None else duration(s["minutes_left"]))]
    if s.get("session_kwh") is not None:
        rows.append(("Added this session", fmt(s["session_kwh"], 1, " kWh")))
    rows += [("Range", fmt(s.get("range"), 0, " km" if s.get("range_unit") == "km" else " mi")),
             ("AC limit", fmt(s.get("limit_ac"), 0, "%")), ("DC limit", fmt(s.get("limit_dc"), 0, "%"))]
    if isinstance(s.get("battery_temp_c"), (int, float)):
        t = s["battery_temp_c"]
        rows.append(("Battery temperature", "%d°F" % round(t * 1.8 + 32) if s.get("temp_unit", "F" if s.get("range_unit") == "mi" else "C") == "F" else "%d°C" % round(t)))
    if isinstance(s.get("conditioning"), bool):
        rows.append(("Battery conditioning", "Running" if s["conditioning"] else "Not running"))
    pc = {"starting": "Asked the car to warm the battery", "on": "Warming the battery", "stopping": "Cancelling"}
    if s.get("precondition") in pc:
        rows.append(("Preconditioning", pc[s["precondition"]]))
    if s.get("full_charge") in ("once", "monthly"):
        back = s.get("full_charge_back")
        rows.append(("100% once" if s["full_charge"] == "once" else "Monthly full charge",
                     "To 100%" + (", then back to " + e(back) if isinstance(back, str) and back else "")))
    if s.get("place"):
        rows.append(("Place", e(s["place"])))
    if isinstance(s.get("month_kwh"), (int, float)):
        free = s.get("month_free_kwh")
        rows.append(("This month", fmt(s["month_kwh"], 1, " kWh") + " · $" + fmt(s.get("month_cost"), 2, "")
                     + (" · " + fmt(free, 1, " kWh free") if isinstance(free, (int, float)) and free >= 0.05 else "")))
    if isinstance(s.get("battery_health"), (int, float)):
        rows.append(("Battery health", fmt(s["battery_health"], 0, "%")))
    if s.get("charge_port") == "open":
        rows.append(("Charge port", "Open"))
    if s.get("smart_charging") == "planned":
        plan = "<span data-t='%d'></span>" % s["smart_ready"] if isinstance(s.get("smart_ready"), int) else "planned"
        rows.append(("Smart charging", ("Ready by " + plan if "data-t" in plan else "Planned tonight")
                     + (" · to " + fmt(s["smart_limit"], 0, "%") if isinstance(s.get("smart_limit"), (int, float)) else "")))
    if isinstance(s.get("next_trip_battery"), (int, float)) and s.get("next_trip_to"):
        rows.append((e(s["next_trip_to"]) + " and back", "about " + fmt(s["next_trip_battery"], 0, "%")))
    pend = q("SELECT kind, state, result, created FROM commands WHERE car=? ORDER BY id DESC LIMIT 1", car["id"])
    out = ["<div class=c><div class=l>%s</div>" % e(car["name"]),
           "<div style='font-size:44px;font-weight:300'>%s</div>" % fmt(level(s.get("battery")), 0, "%"),
           "<div style='font-size:22px'>%s</div>" % e(STATE.get(s.get("state", "unknown"), s.get("state", ""))),
           "<p class=m>Last heard from %s%s</p>" % (ago(car["last_seen"]),
                                                   "" if now() - car["last_seen"] < 180 else ": the head unit is asleep, these are its last values"),
           "<div>" + "".join("<div class=r><span>%s</span><span>%s</span></div>" % (a, b) for a, b in rows) + "</div>"]
    if pend:
        p = pend[0]
        what = "Stop" if p["kind"] == "stop" else "Resume"
        if p["state"] == "pending" and now() - p["created"] < COMMAND_TTL:
            out.append("<p style='color:#E8A33A'>%s requested %s: waiting for the car to wake.</p>" % (what, ago(p["created"])))
        elif p["state"] in ("done", "failed") and now() - p["created"] < 86400:
            out.append("<p class=m>%s: %s</p>" % (what, e(p["result"])))
    if s.get("control"):
        kind = "resume" if s.get("stopped") else "stop"
        label = "Resume charging" if kind == "resume" else "Stop charging"
        out.append("<form method=post action='/car/%d/%s'><input type=hidden name=csrf value='%s'>"
                   "<button class='%s'>%s</button></form>" % (car["id"], kind, csrf, "" if kind == "resume" else "amb", label))
        out.append("<p class=m>Resume starts it again. "
                   "It's sent when the car next checks in.</p>")
    else:
        out.append("<p class=m>Stopping from here is switched off in the car (Kilowatch &rsaquo; Settings &rsaquo; Remote access &rsaquo; Page for your phone &rsaquo; Let the page stop a charge).</p>")
    sess = q("SELECT data FROM sessions WHERE car=? ORDER BY start DESC LIMIT 5", car["id"])
    if sess:
        out.append("<div class=l style='margin-top:16px'>Recent sessions</div>")
        for r in sess:
            d = json.loads(r["data"])
            out.append("<div class=r><span><span data-t='%d' data-d=1></span> %s</span><span>%s → %s%% · %s kWh</span></div>" % (
                number(d.get("start")) or 0, e(d.get("place", "")), fmt(level(d.get("soc0"))), fmt(level(d.get("soc1"))), fmt(d.get("kwh"), 1)))
    out.append("<details><summary class=m>Unlink this car</summary><p class=m>For a car you don't have any more, or don't know. "
               "It can't send or read anything here after this, and its sessions, drives and backups on this server are deleted.</p>"
               "<form method=post action='/car/%d/delete' data-ask='Unlink this car and delete what it sent?'>"
               "<input type=hidden name=csrf value='%s'><button class=sec>Unlink</button></form></details>" % (car["id"], csrf))
    out.append("</div>")
    out.append(drives_card(car, s))
    return "".join(out)


PARTS = (("drive_kwh", "#2AA3C7", "Drivetrain"), ("climate_kwh", "#C9851F", "Climate"),
         ("electronics_kwh", "#8B7BEA", "Electronics"), ("battery_kwh", "#D9597A", "Battery care"), ("losses_kwh", "#8FA3AE", "Losses"))


def number(v):
    return v if isinstance(v, (int, float)) and not isinstance(v, bool) else None


def is_valid_whole_number(s):
    """true for ASCII digits only, at most 15 of them, so the value fits a SQLite integer"""
    return s.isascii() and s.isdigit() and len(s) < 16


def account_car(account, car_id):
    """the account's car with this id, or None for a malformed id or another account's car"""
    if not is_valid_whole_number(car_id):
        return None
    return q1("SELECT * FROM cars WHERE id=? AND account=?", int(car_id), account["id"])


def drives_card(car, s):
    """the last drives, as History > Drives in the car: distance, energy, and green or amber against the usual"""
    rows = [json.loads(r["data"]) for r in q("SELECT data FROM drives WHERE car=? ORDER BY start DESC LIMIT 10", car["id"])]
    if not rows:
        return ""
    miles = s.get("range_unit", "mi") == "mi"
    out = ["<div class=c><div class=l>Drives</div>"]
    dist, used = number(s.get("month_drive_distance")), number(s.get("month_drive_kwh"))
    if dist:
        out.append("<p class=m>This month: %s %s, %s kWh</p>" % (fmt(dist), "mi" if miles else "km", fmt(used, 1)))
    for d in rows:
        km, kwh = number(d.get("km")) or 0, number(d.get("kwh")) or 0
        eff = "—" if km <= 0 or kwh <= 0 else ("%.1f mi/kWh" % (km / 1.609344 / kwh) if miles else "%.1f kWh/100 km" % (kwh / km * 100))
        vs, tone, say = number(d.get("vs_usual")), "", []
        if vs is not None and abs(vs) >= 8:
            tone = "color:%s" % ("#F5B550" if vs > 0 else "#5FD69C")
            say.append("%d%% %s than usual" % (abs(vs), "more" if vs > 0 else "less"))
        by = number(d.get("driving"))
        if by is not None and abs(by) >= 4:
            say.append("driving %s %d%%" % ("added" if by > 0 else "saved", abs(by)))
        if number(d.get("recovered_kwh")):
            say.append("%.1f kWh recovered" % d["recovered_kwh"])
        if number(d.get("cost")):
            say.append("$%.2f" % d["cost"])
        a, b = str(d.get("from") or ""), str(d.get("to") or "")
        way = "Round trip from " + a if a and a == b else a + " → " + b if a and b else "To " + b if b else "From " + a if a else "Drive"
        part = [(max(0, number(d.get(k)) or 0), c) for k, c, _ in PARTS]
        full = sum(p for p, _ in part)
        bar = "".join("<i style='width:%.1f%%;background:%s'></i>" % (p / full * 100, c) for p, c in part if p > 0) if full > 0 else ""
        out.append("<div class=d><div class=t><span>%s</span><span style='%s'>%s</span></div><div class=bar>%s</div>"
                   "<div class=m><span data-t='%d' data-d=1></span> · %s %s · %.1f kWh%s</div></div>" % (
                       e(way), tone, eff, bar, number(d.get("end")) or 0, fmt(km / 1.609344 if miles else km, 1),
                       "mi" if miles else "km", kwh, " · " + e(" · ".join(say)) if say else ""))
    out.append("<p class=m>" + " ".join("<i class=k style='background:%s'></i>%s" % (c, n) for _, c, n in PARTS) + "</p></div>")
    return "".join(out)


def backups_card(acct, csrf):
    rows = q("SELECT id, name, created, length(data) n FROM backups WHERE account=? ORDER BY created DESC, id DESC", acct["id"])
    if not rows:
        return ""
    out = ["<div class=c><div class=l>Backups</div><p class=m>The car sends one about once a day when something changed. To put one back: "
           "Kilowatch &rsaquo; Settings &rsaquo; Backup, on the car.</p>"]
    for r in rows[:5]:
        out.append("<div class=r><span data-t='%d' data-d=1></span><span><a href='/backup/%d'>Download</a> · %d KB</span></div>" % (
            r["created"] * 1000, r["id"], max(1, r["n"] // 1024)))
    if len(rows) > 5:
        out.append("<p class=m>And %d older.</p>" % (len(rows) - 5))
    out.append("<form method=post action=/backups/delete data-ask='Delete every backup on this server?'>"
               "<input type=hidden name=csrf value='%s'><button class=sec>Delete all backups</button></form></div>" % csrf)
    return "".join(out)


# ------------------------------------------------------------------------- HTTP

def bad_name(s):
    return not s or len(s) > 200 or not s.isprintable() or HOSTED and "@" not in s


class Handler(BaseHTTPRequestHandler):
    server_version = "Kilowatch"
    sys_version = ""
    timeout = 30                 # seconds without a byte
    tries = {}
    _tries = threading.Lock()

    def log_message(self, fmt_, *args):
        line = "".join(c if c.isprintable() else "\\x%02x" % ord(c) for c in fmt_ % args)   # no made-up log lines
        sys.stderr.write("%s %s\n" % (self.ip(), line))

    # --- plumbing
    def send(self, code, body, ctype="text/html; charset=utf-8", headers=()):
        b = body.encode() if isinstance(body, str) else body
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(b)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy", CSP)
        for k, v in headers:
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(b)

    def file(self, data, name):
        self.send(200, data, "application/zip", [("Content-Disposition", 'attachment; filename="%s"' % name)])

    def json(self, code, obj):
        self.send(code, json.dumps(obj), "application/json")

    def redirect(self, to, cookie=None):
        h = [("Location", to)]
        if cookie is not None:
            h.append(("Set-Cookie", cookie))
        self.send(303, "", headers=h)

    def body(self, most=MAX_BODY):
        n = int(self.headers.get("Content-Length") or 0)
        if n < 0 or n > most:
            raise ValueError("too large")
        return self.rfile.read(n) if n else b""

    def form(self):
        return {k: v[0] for k, v in parse_qs(self.body().decode("utf-8", "replace")).items()}

    def ip(self):
        """who is asking. Behind a proxy at home (it comes from a home address), the last address the proxy wrote down;
        never a header from someone who reached the server directly from the internet"""
        peer = self.client_address[0]
        headers = getattr(self, "headers", None)       # none yet when the first line made no sense
        if headers is None:
            return peer
        if HOSTED:
            said = headers.get("Fly-Client-IP", "")
        else:
            said = ",".join(headers.get_all("X-Forwarded-For") or []).split(",")[-1] if at_home(address(peer)) else ""
        a = address(said)
        return str(a) if a else peer

    def https(self):
        """a proxy in front says the browser used HTTPS (a made-up header only changes the sender's own cookie)"""
        return SECURE or self.headers.get("X-Forwarded-Proto", "").split(",")[0].strip().lower() == "https"

    def cookie_token(self):
        for part in (self.headers.get("Cookie") or "").split(";"):
            k, _, v = part.strip().partition("=")
            if k == "kwc":
                return v
        return None

    def account(self):
        t = self.cookie_token()
        if not t:
            return None
        row = q1("SELECT a.* FROM logins l JOIN accounts a ON a.id=l.account WHERE l.token=? AND l.created>?",
                 sha(t), now() - SESSION_TTL)
        return row

    def csrf(self):
        t = self.cookie_token() or ""
        return hmac.new(t.encode(), b"csrf", hashlib.sha256).hexdigest()[:32]

    def same_origin(self):
        o = self.headers.get("Origin")
        if not o or o == "null":
            return True
        return urlparse(o).netloc == self.headers.get("Host", "")

    def login_cookie(self, acct):
        t = secrets.token_urlsafe(32)
        q("DELETE FROM logins WHERE created<?", now() - SESSION_TTL)
        q("INSERT INTO logins (token, account, created) VALUES (?,?,?)", sha(t), acct, now())
        return "kwc=%s; Path=/; HttpOnly; SameSite=Lax; Max-Age=%d%s" % (t, SESSION_TTL, "; Secure" if self.https() else "")

    def limited(self, what, window=600):
        """too many tries from this address, or through this proxy? Counts this one; went_well takes it back"""
        t, who = now(), address(self.ip())
        if who is not None and who.version == 6:       # one home has a whole /64
            who = ipaddress.ip_network((int(who) >> 64 << 64, 64))
        self.key = (what, str(who))
        with self._tries:
            if len(self.tries) > 5000:
                for k in [k for k, v in self.tries.items() if not v or t - v[-1] >= window]:
                    del self.tries[k]
            both = ((self.key, TRIES), ((what, "peer", self.client_address[0]), TRIES_PEER))
            for key, _ in both:
                self.tries[key] = [x for x in self.tries.get(key, []) if t - x < window]
            if any(len(self.tries[key]) >= n for key, n in both):
                return True
            for key, _ in both:
                self.tries[key].append(t)
            return False

    def went_well(self):
        with self._tries:
            self.tries.pop(self.key, None)

    def car(self):
        auth = self.headers.get("Authorization", "")
        if not auth.startswith("Bearer "):
            return None
        return q1("SELECT c.*, a.paid_until FROM cars c JOIN accounts a ON a.id=c.account WHERE c.token=?",
                  sha(auth[7:].strip()))

    # --- routes
    def do_GET(self):
        path = urlparse(self.path).path
        if path == "/healthz":
            return self.send(200, "ok", "text/plain")
        if path == "/":
            return self.home()
        if path in ("/login", "/signup"):
            return self.auth_page(path[1:])
        if path == "/api/cars":
            a = self.account()
            if not a:
                return self.json(401, {"error": "login"})
            cars = q("SELECT id, name, last_seen, status FROM cars WHERE account=?", a["id"])
            return self.json(200, [{"id": c["id"], "name": c["name"], "last_seen": c["last_seen"],
                                    "status": json.loads(c["status"])} for c in cars])
        parts = path.strip("/").split("/")
        if len(parts) == 4 and parts[:2] == ["api", "cars"] and parts[3] in ("sessions", "drives"):
            return self.car_history_json(parts[2], parts[3])
        if path == "/api/car/backups" or (len(parts) == 4 and path.startswith("/api/car/backup/") and parts[3].isdigit()):
            car = self.car()   # any car of the account: the one that made it may have been unlinked, or be new
            if not car:
                return self.json(401, {"error": "car not linked"})
            if path == "/api/car/backups":
                return self.json(200, {"backups": [{"id": b["id"], "created": b["created"], "name": b["name"]} for b in q(
                    "SELECT id, created, name FROM backups WHERE account=? ORDER BY created DESC, id DESC LIMIT 20", car["account"])]})
            b = q1("SELECT * FROM backups WHERE id=? AND account=?", int(parts[3]), car["account"])
            return self.file(bytes(b["data"]), "kilowatch-backup.zip") if b else self.json(404, {"error": "no such backup"})
        if len(parts) == 2 and parts[0] == "backup" and parts[1].isdigit():
            a = self.account()
            b = q1("SELECT * FROM backups WHERE id=? AND account=?", int(parts[1]), a["id"]) if a else None
            if b:
                return self.file(bytes(b["data"]), "kilowatch-backup-%s.zip" % datetime.fromtimestamp(b["created"], timezone.utc).strftime("%Y%m%d"))
        self.send(404, page("Not found", "<div class=c>Not found.</div>"))

    def car_history_json(self, car_id, table):
        """sends a car's sessions or drives as stored, newest first, one page per ?before=<start>&limit=<n>"""
        a = self.account()
        if not a:
            return self.json(401, {"error": "login"})
        car = account_car(a, car_id)
        if not car:
            return self.json(404, {"error": "no such car"})
        args = parse_qs(urlparse(self.path).query, keep_blank_values=True)
        limit, before = args.get("limit", ["50"])[0], args.get("before", [None])[0]
        if not is_valid_whole_number(limit) or not 1 <= int(limit) <= 200:
            return self.json(400, {"error": "limit"})
        if before is not None and not (is_valid_whole_number(before) and int(before) > 0):
            return self.json(400, {"error": "before"})
        n = int(limit)
        rows = q("SELECT data FROM %s WHERE car=? AND start<? ORDER BY start DESC LIMIT ?" % table,
                 car["id"], int(before) if before else 10 ** 15, n + 1)
        return self.json(200, {table: [json.loads(r["data"]) for r in rows[:n]], "more": len(rows) > n})

    def do_POST(self):
        path = urlparse(self.path).path
        try:
            if path == "/api/car/backup":
                return self.take_backup()
            if path.startswith("/api/"):
                return self.api(path)
            if HOSTED and path == "/webhooks/lemonsqueezy":
                return self.webhook()
            if not self.same_origin():
                return self.send(403, "refused", "text/plain")
            if path in ("/login", "/signup"):
                return self.auth(path[1:])
            a = self.account()
            f = self.form()
            if not a or not hmac.compare_digest(f.get("csrf", ""), self.csrf()):
                return self.redirect("/login")
            if path == "/logout":
                q("DELETE FROM logins WHERE token=?", sha(self.cookie_token()))
                return self.redirect("/login", "kwc=; Path=/; Max-Age=0")
            if path == "/link":
                code = "%06d" % secrets.randbelow(1000000)
                q("DELETE FROM links WHERE account=? OR expires<?", a["id"], now())
                q("INSERT INTO links (code, account, expires) VALUES (?,?,?)", code, a["id"], now() + LINK_TTL)
                return self.redirect("/")
            if path == "/account":
                return self.change_account(a, f)
            if path == "/backups/delete":
                q("DELETE FROM backups WHERE account=?", a["id"])
                return self.redirect("/")
            parts = path.strip("/").split("/")
            if len(parts) == 3 and parts[0] == "car" and parts[1].isdigit():
                car = account_car(a, parts[1])
                if not car:
                    return self.redirect("/")
                if parts[2] in ("stop", "resume"):
                    q("UPDATE commands SET state='replaced', done=? WHERE car=? AND state IN ('pending','sent')", now(), car["id"])
                    q("INSERT INTO commands (car, kind, created) VALUES (?,?,?)", car["id"], parts[2], now())
                elif parts[2] == "delete":
                    forget_car(car["id"], True)
                return self.redirect("/")
            self.send(404, "not found", "text/plain")
        except ValueError:
            self.send(413, "too large", "text/plain")

    # --- web
    def home(self):
        a = self.account()
        if not a:
            return self.redirect("/signup" if not HOSTED and not q1("SELECT id FROM accounts") else "/login")
        csrf = self.csrf()
        out = []
        if HOSTED and not active(a):
            link = checkout_link(a)
            out.append("<div class=c><div class=l>Kilowatch Cloud</div><p>Keeps your car's charging status "
                       "and lets you stop a charge when the car next checks in. %s.</p>%s</div>" % (
                           e(PRICE), "<a class=btn href='%s'>Subscribe</a>" % e(link) if link else
                           "<p class=m>Sign-up isn't open yet.</p>"))
        for car in q("SELECT * FROM cars WHERE account=? ORDER BY id", a["id"]):
            out.append(car_card(car, csrf))
        out.append(backups_card(a, csrf))
        link = q1("SELECT code, expires FROM links WHERE account=? AND expires>?", a["id"], now())   # never in the address: that ends up in logs
        if link:
            out.append("<div class=c><div class=l>Link a car</div><p>On the car: Kilowatch &rsaquo; Settings &rsaquo; "
                       "Remote access &rsaquo; Your server &rsaquo; Link. Type this server's address, then:</p><div class=code>%s</div>"
                       "<p class=m>Works once, for %d more minutes.</p></div>" % (e(link["code"]), max(1, (link["expires"] - now()) // 60)))
        elif active(a):
            out.append("<form method=post action=/link><input type=hidden name=csrf value='%s'>"
                       "<button class=sec>Link a car</button></form>" % csrf)
        if HOSTED and active(a):
            out.append("<p class=m>Paid until %s.</p>" % datetime.fromtimestamp(a["paid_until"], timezone.utc).strftime("%b %d, %Y"))
        out.append("<div class=c><details><summary class=l>Account</summary><form method=post action=/account><input type=hidden name=csrf value='%s'>"
                   "<input name=username value='%s' placeholder='%s' maxlength=200 required autocomplete=username autocapitalize=none spellcheck=false>"
                   "<input name=password type=password placeholder='Password now' required autocomplete=current-password>"
                   "<input name=new type=password placeholder='New password (empty: keep it)' autocomplete=new-password>"
                   "<button class=sec>Save</button></form><p class=m>A new password signs out every other phone and computer. The car stays linked.</p></details></div>"
                   % (csrf, e(a["email"]), "Email" if HOSTED else "User name"))
        out.append("<form method=post action=/logout><input type=hidden name=csrf value='%s'>"
                   "<button class=sec>Sign out (%s)</button></form>" % (csrf, e(a["email"])))
        out.append("<script>" + SCRIPT + "</script>")
        self.send(200, page("Kilowatch", "".join(out)))

    def change_account(self, a, f):
        """another user name or password: with the password now, and a try counted as when signing in"""
        def no(why):
            self.send(200, page("Not changed", "<div class=c><p style='color:#E8A33A'>%s</p><a class='btn sec' href=/>Back</a></div>" % e(why)))
        name, new = f.get("username", "").strip().lower(), f.get("new", "")
        if self.limited("auth"):
            return no("Too many tries. Wait a few minutes.")
        if not check_pw(f.get("password", ""), a["pw"]):
            return no("That isn't the password now.")
        self.went_well()
        if bad_name(name) or new and len(new) < 10:
            return no("Use %s and a password of 10 characters or more." % ("an email address" if HOSTED else "a user name"))
        if q1("SELECT id FROM accounts WHERE email=? AND id<>?", name, a["id"]):
            return no("That name is taken.")
        q("UPDATE accounts SET email=? WHERE id=?", name, a["id"])
        if new:
            q("UPDATE accounts SET pw=? WHERE id=?", hash_pw(new), a["id"])
            q("DELETE FROM logins WHERE account=? AND token<>?", a["id"], sha(self.cookie_token()))
        self.redirect("/")

    def setup_refused(self):
        """the owner account is made from home, so that nobody on the internet gets there first"""
        return not HOSTED and not SETUP_ANYWHERE and not at_home(address(self.ip()))

    def auth_page(self, kind, msg=""):
        if kind == "signup" and not HOSTED and q1("SELECT id FROM accounts"):
            return self.redirect("/login")
        first = kind == "signup" and not HOSTED
        if first and self.setup_refused():
            return self.send(403, page("Not set up yet", "<div class=c>This server has no account yet. Create it from your home network, "
                                       "at the server's own address.</div>"))
        title = "Create the owner account" if first else ("Create an account" if kind == "signup" else "Sign in")
        other = ("<p class=m>New here? <a href=/signup>Create an account</a></p>" if kind == "login" and HOSTED else
                 "<p class=m>Have an account? <a href=/login>Sign in</a></p>" if kind == "signup" and HOSTED else "")
        self.send(200, page(title, "<div class=c><div class=l>%s</div>%s<form method=post action=/%s>"
                            "%s"
                            "<input name=password type=password placeholder='Password (10+ characters)' required "
                            "autocomplete=%s><button>%s</button></form></div>%s" % (
                                e(title), "<p style='color:#E8A33A'>%s</p>" % e(msg) if msg else "", kind,
                                # self-hosted, it's any name the owner likes; it's kept in the "email" column
                                "<input name=email type=email placeholder=Email required autocomplete=username>"
                                if HOSTED else
                                "<input name=username placeholder='User name' required maxlength=200 "
                                "autocomplete=username autocapitalize=none autocorrect=off spellcheck=false>",
                                "new-password" if kind == "signup" else "current-password",
                                "Create" if kind == "signup" else "Sign in", other)))

    def auth(self, kind):
        f = self.form()
        email = (f.get("email" if HOSTED else "username") or f.get("email", "")).strip().lower()
        pw = f.get("password", "")
        if self.limited("auth"):
            return self.auth_page(kind, "Too many tries. Wait a few minutes.")
        if kind == "signup":
            if not HOSTED and q1("SELECT id FROM accounts"):
                return self.redirect("/login")
            if self.setup_refused():
                return self.auth_page(kind)
            if bad_name(email) or len(pw) < 10:
                return self.auth_page(kind, "Use %s and a password of 10 characters or more."
                                      % ("an email address" if HOSTED else "a user name"))
            if q1("SELECT id FROM accounts WHERE email=?", email):
                return self.auth_page(kind, "That email already has an account.")
            # one owner, also when two ask at the same moment
            q("INSERT INTO accounts (email, pw, created) SELECT ?,?,? WHERE ? OR NOT EXISTS (SELECT 1 FROM accounts)", email, hash_pw(pw), now(), HOSTED)
            acct = q1("SELECT * FROM accounts WHERE email=?", email)
            if not acct or not check_pw(pw, acct["pw"]):
                return self.redirect("/login")
            self.went_well()
            return self.redirect("/", self.login_cookie(acct["id"]))
        acct = q1("SELECT * FROM accounts WHERE email=?", email)
        if not check_pw(pw, acct["pw"] if acct else NOBODY) or not acct:
            return self.auth_page(kind, "Wrong %s or password." % ("email" if HOSTED else "user name"))
        self.went_well()
        if len(acct["pw"].split("$")) == 3:            # from before 0.2.3: stored the stronger way from now on
            q("UPDATE accounts SET pw=? WHERE id=?", hash_pw(pw), acct["id"])
        self.redirect("/", self.login_cookie(acct["id"]))

    # --- car API
    def api(self, path):
        try:
            body = json.loads(self.body() or b"{}")
        except (ValueError, UnicodeDecodeError):
            return self.json(400, {"error": "json"})
        if not isinstance(body, dict):
            return self.json(400, {"error": "json"})
        if path == "/api/link":
            if self.limited("link"):
                return self.json(429, {"error": "too many tries"})
            code = str(body.get("code", "")).strip()
            row = q1("SELECT * FROM links WHERE code=? AND expires>?", code, now())
            if not row:
                return self.json(403, {"error": "That code is wrong or has expired."})
            self.went_well()
            q("DELETE FROM links WHERE code=?", code)
            token = secrets.token_urlsafe(32)
            name = str(body.get("name") or "My car")[:40]
            q("INSERT INTO cars (account, name, token, created) VALUES (?,?,?,?)", row["account"], name, sha(token), now())
            return self.json(200, {"token": token, "name": name})
        car = self.car()
        if not car:
            return self.json(401, {"error": "car not linked"})
        if HOSTED and car["paid_until"] <= now():
            return self.json(402, {"error": "Kilowatch Cloud isn't paid for this account."})
        if path == "/api/car/status":
            q("UPDATE cars SET status=?, last_seen=? WHERE id=?", json.dumps(plain(body, STATUS_KEYS)), now(), car["id"])
            q("UPDATE commands SET state='expired', done=? WHERE car=? AND state='pending' AND created<?",
              now(), car["id"], now() - COMMAND_TTL)
            cmds = q("SELECT id, kind FROM commands WHERE car=? AND state='pending' ORDER BY id", car["id"])
            for c in cmds:
                q("UPDATE commands SET state='sent' WHERE id=?", c["id"])
            return self.json(200, {"commands": [{"id": c["id"], "kind": c["kind"]} for c in cmds]})
        if path == "/api/car/ack":
            q("UPDATE commands SET state=?, result=?, done=? WHERE id=? AND car=?",
              "done" if body.get("ok") else "failed", str(body.get("message", ""))[:300], now(), number(body.get("id")) or 0, car["id"])
            return self.json(200, {})
        if path == "/api/car/session":
            s = plain(body, SESSION_KEYS)
            if type(s.get("start")) is not int:
                return self.json(400, {"error": "start"})
            q("INSERT OR REPLACE INTO sessions (car, start, data) VALUES (?,?,?)", car["id"], s["start"], json.dumps(s))
            q("DELETE FROM sessions WHERE car=? AND id NOT IN (SELECT id FROM sessions WHERE car=? ORDER BY start DESC LIMIT 500)",
              car["id"], car["id"])
            return self.json(200, {})
        if path == "/api/car/unlink":
            forget_car(car["id"])
            return self.json(200, {})
        if path == "/api/car/drives":
            drives = body.get("drives")
            if not isinstance(drives, list) or len(drives) > 200:
                return self.json(400, {"error": "drives"})
            for d in drives:
                d = plain(d, DRIVE_KEYS, 60) if isinstance(d, dict) else {}
                if type(d.get("start")) is int:
                    q("INSERT OR REPLACE INTO drives (car, start, data) VALUES (?,?,?)", car["id"], d["start"], json.dumps(d))
            q("DELETE FROM drives WHERE car=? AND id NOT IN (SELECT id FROM drives WHERE car=? ORDER BY start DESC LIMIT 3000)",
              car["id"], car["id"])
            return self.json(200, {})
        if path == "/api/car/forget-drives":   # deleted on the car: gone here too, and from every backup it sent
            q("DELETE FROM drives WHERE car=?", car["id"])
            q("DELETE FROM backups WHERE car=?", car["id"])
            forget_in_old_backups(car["account"])
            return self.json(200, {})
        self.json(404, {"error": "unknown"})

    def take_backup(self):
        car = self.car()   # before reading anything that large
        if not car:
            return self.json(401, {"error": "car not linked"})
        if HOSTED and car["paid_until"] <= now():
            return self.json(402, {"error": "Kilowatch Cloud isn't paid for this account."})
        data = self.body(MAX_BACKUP)
        if len(data) != int(self.headers.get("Content-Length") or 0) or not whole_backup(data):
            return self.json(400, {"error": "not a whole backup"})
        q("INSERT INTO backups (account, car, name, created, data) VALUES (?,?,?,?,?)", car["account"], car["id"], car["name"], now(), data)
        trim_backups(car["id"])
        return self.json(200, {"size": len(data)})

    def webhook(self):
        raw = self.body()
        if not ls_verify(raw, self.headers.get("X-Signature", "")):
            return self.send(401, "bad signature", "text/plain")
        try:
            did = ls_event(json.loads(raw))
        except ValueError:
            return self.send(400, "json", "text/plain")
        sys.stderr.write("lemonsqueezy: %s\n" % did)
        self.send(200, "ok", "text/plain")


class Server(ThreadingHTTPServer):
    """no more than MAX_CONNECTIONS at once: the rest are closed straight away"""
    daemon_threads = True
    request_queue_size = 64
    room = threading.BoundedSemaphore(MAX_CONNECTIONS)

    def process_request(self, request, client_address):
        if not self.room.acquire(blocking=False):
            return self.shutdown_request(request)
        try:
            super().process_request(request, client_address)
        except Exception:                              # no thread was started
            self.room.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.room.release()


def main():
    os.umask(0o077)                                    # the data is for this user alone, also when it's from before 0.2.3
    for f in (DB, DB + "-wal", DB + "-shm"):
        try:
            os.chmod(f, 0o600)
        except OSError:
            pass
    db()
    port = int(os.environ.get("KW_PORT", "8080"))
    srv = Server(("0.0.0.0", port), Handler)
    sys.stderr.write("Kilowatch Cloud %s (%s) on port %d, data in %s\n" % (VERSION, MODE, port, DB))
    srv.serve_forever()


if __name__ == "__main__":
    main()
