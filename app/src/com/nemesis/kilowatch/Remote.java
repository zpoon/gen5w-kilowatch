package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.FullCharge;
import com.nemesis.kilowatch.core.Precondition;
import com.nemesis.kilowatch.core.Drives;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Style;
import com.nemesis.kilowatch.core.Trips;
import com.nemesis.kilowatch.core.Snapshot;
import com.nemesis.kilowatch.core.StatusJson;
import com.nemesis.kilowatch.core.Stop;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Remote viewing: a small web page on the home network. Off by default.
 *
 * Listens on port 8080 while the head unit is on and its Wi-Fi client is connected.
 * Refuses anything that comes in on the CarPlay hotspot (192.168.0.1) and asks for a
 * 6-digit PIN (5 wrong tries lock it for a minute). It shows the status; the one thing it
 * can do is stop and resume a charge (POST /api/stop, /api/resume), and only when the owner
 * switched that on in the car (CarWriter.remoteStopAllowed, off by default).
 */
final class Remote implements Runnable {
    static final int PORT = 8080;
    static final String HOTSPOT = "192.168.0.1";

    private static Remote running;
    private final Context app;
    private ServerSocket server;
    private volatile boolean stop;
    private final Set<String> tokens = Collections.synchronizedSet(new HashSet<String>());
    private int wrong;
    private long lockedUntil;
    static volatile long lastViewed;
    static volatile String lastError;

    private Remote(Context c) { app = c.getApplicationContext(); }

    static synchronized void apply(Context c) {
        boolean on = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("remote", false);
        if (on && running == null) {
            running = new Remote(c);
            new Thread(running, "kilowatch-remote").start();
        } else if (!on && running != null) {
            running.close();
            running = null;
        }
    }

    static boolean on() { return running != null; }

    static String pin(Context c) {
        SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        String pin = p.getString("pin", null);
        if (pin == null) { pin = newPin(); p.edit().putString("pin", pin).apply(); }
        return pin;
    }

    static String newPin() {
        return String.format("%06d", new SecureRandom().nextInt(1000000));
    }

    /** the head unit's address on the home network, or null (Wi-Fi client off) */
    static String address() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    String ip = a.getHostAddress();
                    String name = n.getName();
                    // not the CarPlay hotspot, adb over network (eth0), the modem or USB
                    if (ip.equals(HOTSPOT) || ip.equals("192.168.0.123") || name.startsWith("rmnet") || name.startsWith("ncm")
                        || name.startsWith("usb") || name.startsWith("ppp")) continue;
                    return ip;
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    void close() {
        stop = true;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
    }

    @Override
    public void run() {
        try {
            server = new ServerSocket(PORT);
            lastError = null;
            while (!stop) {
                final Socket s = server.accept();
                new Thread(new Runnable() { public void run() { serve(s); } }, "kilowatch-remote-client").start();
            }
        } catch (IOException e) {
            if (!stop) lastError = e.getMessage();
        }
    }

    private void serve(Socket s) {
        try {
            s.setSoTimeout(5000);
            String local = s.getLocalAddress().getHostAddress();
            if (HOTSPOT.equals(local)) { s.close(); return; }   // never on the CarPlay hotspot
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
            String line = in.readLine();
            if (line == null) { s.close(); return; }
            String cookie = "", host = "", origin = null;
            boolean marked = false;
            String h;
            while ((h = in.readLine()) != null && !h.isEmpty()) {
                String low = h.toLowerCase();
                if (low.startsWith("cookie:")) cookie = h.substring(7).trim();
                else if (low.startsWith("host:")) host = h.substring(5).trim();
                else if (low.startsWith("origin:")) origin = h.substring(7).trim();
                else if (low.startsWith("x-kilowatch:")) marked = true;
            }
            String[] req = line.split(" ");
            String path = req.length > 1 ? req[1] : "/";
            OutputStream out = s.getOutputStream();
            String token = token(cookie);
            boolean ok = token != null && tokens.contains(token);
            if ("POST".equals(req[0]) && (path.equals("/api/stop") || path.equals("/api/resume"))) {
                // only from our own page: logged in, our own header (a page elsewhere can't add it
                // without a CORS check we never answer) and, when the browser sends one, our origin
                if (!ok || !marked || (origin != null && !origin.equals("http://" + host))) {
                    send(out, 403, "application/json", "{\"message\":\"Refused.\"}", null);
                } else {
                    String who = s.getInetAddress().getHostAddress();
                    String msg = path.equals("/api/stop") ? CarWriter.stop(app, who) : CarWriter.resume(app, who);
                    send(out, 200, "application/json", "{\"message\":\"" + msg.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}", "Cache-Control: no-store");
                }
                s.close();
                return;
            }
            if (!"GET".equals(req[0])) { send(out, 405, "text/plain", "GET only", null); s.close(); return; }
            if (path.startsWith("/login")) {
                String pin = query(path, "pin");
                long now = System.currentTimeMillis();
                if (now < lockedUntil) { send(out, 200, "text/html; charset=utf-8", Pages.pin("Too many tries. Wait a minute."), null); }
                else if (pin != null && pin.equals(pin(app))) {
                    wrong = 0;
                    String t = Long.toHexString(new SecureRandom().nextLong()) + Long.toHexString(new SecureRandom().nextLong());
                    tokens.add(t);
                    send(out, 302, "text/plain", "", "Set-Cookie: kw=" + t + "; Path=/; HttpOnly\r\nLocation: /");
                } else {
                    if (++wrong >= 5) { lockedUntil = now + 60000; wrong = 0; }
                    send(out, 200, "text/html; charset=utf-8", Pages.pin("Wrong PIN."), null);
                }
            } else if (!ok) {
                if (path.startsWith("/api")) send(out, 401, "application/json", "{\"error\":\"pin\"}", null);
                else send(out, 200, "text/html; charset=utf-8", Pages.pin(null), null);
            } else if (path.startsWith("/api/status")) {
                lastViewed = System.currentTimeMillis();
                send(out, 200, "application/json", pageStatus(app), "Cache-Control: no-store");
            } else {
                lastViewed = System.currentTimeMillis();
                send(out, 200, "text/html; charset=utf-8", Pages.status(), "Cache-Control: no-store");
            }
            s.close();
        } catch (IOException ignored) {
            try { s.close(); } catch (IOException e) { }
        }
    }

    static String status() {
        Sessions.Session last = null;
        if (Monitor.sessions != null) {
            List<Sessions.Session> h = Monitor.sessions.history();
            if (!h.isEmpty()) last = h.get(h.size() - 1);
        }
        return StatusJson.of(Monitor.latest, Monitor.sessions == null ? null : Monitor.sessions.current(), last, extra());
    }

    /** read-only app state for the page, Home Assistant and the server: place, preconditioning, full charge, month */
    static StatusJson.Extra extra() {
        StatusJson.Extra x = new StatusJson.Extra();
        x.place = Monitor.place;
        Precondition pc = PrecondControl.state;
        Snapshot s = Monitor.latest;
        if (pc.phase != Precondition.Phase.OFF || (s != null && pc.offered(s)))
            x.precondition = pc.phase.name().toLowerCase(java.util.Locale.US);
        Context app = Monitor.app;
        if (app != null) {
            FullCharge f = FullChargeControl.get(app);
            if (f.active()) {
                x.fullCharge = f.kind == FullCharge.ONCE ? "once" : "monthly";
                x.fullChargeBack = FullCharge.limits(f.back());
            } else if (f.once) x.fullCharge = "once";
        }
        if (Monitor.sessions != null) {
            float[] m = Monitor.sessions.month(System.currentTimeMillis());
            x.monthKwh = m[0]; x.monthCost = m[1]; x.monthFreeKwh = m[2];
            float cap = s == null || Float.isNaN(s.capacityKwh) ? com.nemesis.kilowatch.core.Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
            float[] d = com.nemesis.kilowatch.core.Sessions.recent(Monitor.sessions.history(), cap, 480);
            if (d != null) { x.driveKm = d[0]; x.driveKwh = d[1]; }
        }
        x.health = com.nemesis.kilowatch.core.PackSize.health;
        if (app != null) smart(app, x);
        try { drives(s, x); } catch (RuntimeException e) { drivesKey = null; }   // an extra: never at the status's cost
        return x;
    }

    private static void smart(Context app, StatusJson.Extra x) {
        if (!SmartCharge.any(app)) { x.smart = "off"; return; }
        com.nemesis.kilowatch.core.Tonight t = SmartCharge.tonight(app);
        x.smart = t == null ? "on" : "planned";
        if (t == null) return;
        x.smartStart = t.start; x.smartReady = t.departure; x.smartLimit = t.target;
    }

    private static String drivesKey;
    private static StatusJson.Extra drivesIs;

    /** the last drive, this month's, and the usual next outing: worked out again only when there's something new */
    private static synchronized void drives(Snapshot s, StatusJson.Extra x) {
        com.nemesis.kilowatch.core.Drives log = Monitor.drives;
        if (log == null) return;
        List<Drives.Drive> l = new java.util.ArrayList<Drives.Drive>(log.history());
        long now = System.currentTimeMillis();
        String place = Monitor.place, key = l.size() + "/" + (l.isEmpty() ? 0 : l.get(l.size() - 1).end) + "/" + place + "/" + now / 600000;
        if (!key.equals(drivesKey)) {
            StatusJson.Extra e = new StatusJson.Extra();
            List<Trips.Route> routes = Trips.routes(l, now);
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setTimeInMillis(now); c.set(java.util.Calendar.DAY_OF_MONTH, 1); c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0);
            float km = 0, kwh = 0;
            for (Drives.Drive d : l) if (d.end >= c.getTimeInMillis()) { km += d.km(); kwh += d.kwh(); }
            if (!l.isEmpty()) {
                e.drive = l.get(l.size() - 1);
                Trips.Route r = Trips.of(routes, e.drive);
                e.driveUsual = Trips.against(r, l, e.drive);
                e.driveStyle = Style.driving(r, l, e.drive);
                e.monthKm = km; e.monthDriveKwh = kwh;
            }
            Trips.Next n = place.isEmpty() ? null : Trips.next(l, place, now, java.util.TimeZone.getDefault());
            if (n != null) { e.nextTo = n.to; e.nextNeed = n.need; }
            drivesIs = e; drivesKey = key;
        }
        x.drive = drivesIs.drive; x.driveUsual = drivesIs.driveUsual; x.driveStyle = drivesIs.driveStyle;
        x.monthKm = drivesIs.monthKm; x.monthDriveKwh = drivesIs.monthDriveKwh;
        if (s != null && (s.park || !s.carOn)) { x.nextTo = drivesIs.nextTo; x.nextNeed = drivesIs.nextNeed; }
    }

    /** the status plus what a remote page may offer: stop or resume (only with its switch on) */
    static String pageStatus(Context app) {
        String j = status();
        boolean control = CarWriter.remoteStopAllowed(app);
        String why = Stop.why(Monitor.latest);
        String extra = ",\"control\":" + control + ",\"stopped\":" + CarWriter.stopped(app)
            + ",\"can_stop\":" + (control && why == null) + (control && why != null ? ",\"stop_note\":\"" + why + "\"" : "")
            ;
        return j.substring(0, j.length() - 1) + extra + "}";
    }

    private static String token(String cookie) {
        for (String c : cookie.split(";")) {
            c = c.trim();
            if (c.startsWith("kw=")) return c.substring(3);
        }
        return null;
    }

    private static String query(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return null;
        for (String kv : path.substring(q + 1).split("&")) {
            if (kv.startsWith(key + "=")) return kv.substring(key.length() + 1);
        }
        return null;
    }

    private static void send(OutputStream out, int code, String type, String body, String extra) throws IOException {
        byte[] b = body.getBytes("UTF-8");
        String reason = code == 200 ? "OK" : code == 302 ? "Found" : code == 401 ? "Unauthorized" : code == 403 ? "Forbidden" : "Method Not Allowed";
        String head = "HTTP/1.0 " + code + " " + reason + "\r\nContent-Type: " + type + "\r\nContent-Length: " + b.length
            + "\r\nX-Content-Type-Options: nosniff\r\n" + (extra == null ? "" : extra + "\r\n") + "Connection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(b);
        out.flush();
    }
}
