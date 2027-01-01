package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.Drives;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.StatusJson;
import com.nemesis.kilowatch.core.Style;
import com.nemesis.kilowatch.core.Trips;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * The owner's own Kilowatch server (server/, self-hosted; the paid hosted service is shelved). Off until a car
 * is linked. While the head unit is awake and online it sends the status every minute (every
 * 20 s while charging) and each finished session, and runs the stop/resume requests the
 * server hands back, only if the owner allowed that on the car (CarWriter.remoteStopAllowed).
 * It also sends each drive and, about once a day when something changed, a backup (core/Backup, no spots),
 * unless the owner switched that off (Settings > Backup).
 * Sends no position (only the name of the place the car is at), no VIN, no raw signals.
 *
 * Android 4.4 needs two things for today's HTTPS: TLS 1.2 switched on by hand (supported,
 * but off for apps), and Let's Encrypt's roots (ISRG Root X1/X2, newer than the head unit's
 * certificate store), added here next to the system's own.
 */
final class Cloud implements Runnable {
    private static Cloud running;
    private final Context app;
    private volatile boolean stop;
    static volatile String state = "off";
    static volatile long lastSent;

    Cloud(Context c) { app = c.getApplicationContext(); }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean linked(Context c) {
        return !prefs(c).getString("cloudToken", "").isEmpty();
    }

    static String server(Context c) {
        return prefs(c).getString("cloudUrl", "");
    }

    static synchronized void apply(Context c) {
        if (linked(c) && running == null) {
            running = new Cloud(c);
            new Thread(running, "kilowatch-cloud").start();
        } else if (!linked(c) && running != null) {
            running.stop = true;
            running = null;
            state = "off";
        }
    }

    static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** links this car with a code from the web page; runs on a worker thread; one line back */
    static String link(Context c, String url, String code) {
        url = url.trim();
        if (url.isEmpty()) return "Not linked: type your server's address";
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "http://" + url;
        if (url.matches("(?i)https?://localhost([:/].*)?")) return "That's the car itself. Use the server's address.";
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        try {
            String r = post(url + "/api/link", "{\"code\":\"" + code.replaceAll("[^0-9]", "") + "\",\"name\":\"Kilowatch car\"}", null);
            String token = field(r, "token");
            if (token == null) return "Not linked: " + (field(r, "error") == null ? "no answer" : field(r, "error"));
            prefs(c).edit().putString("cloudUrl", url).putString("cloudToken", token).putLong("cloudSessionsUpTo", 0).putLong("cloudDrivesUpTo", 0)
                .remove("cloudBackupAt").remove("cloudBackupSum").remove("cloudForget").apply();
            CarWriter.log(c, "cloud: linked to " + url);
            apply(c);
            return "Linked to " + url;
        } catch (IOException e) {
            return "Couldn't reach " + url + ": " + HevSource.root(e);
        }
    }

    static void unlink(Context c) {
        final String url = server(c), token = prefs(c).getString("cloudToken", "");
        prefs(c).edit().putString("cloudToken", "").apply();
        apply(c);
        CarWriter.log(c, "cloud: unlinked");
        new Thread(new Runnable() { public void run() {
            try { post(url + "/api/car/unlink", "{}", token); } catch (IOException ignored) { }
        } }).start();
    }

    @Override
    public void run() {
        while (!stop) {
            long wait = 60000;
            try {
                String url = server(app), token = prefs(app).getString("cloudToken", "");
                if (Monitor.latest != null && !token.isEmpty()) {
                    String status = Remote.pageStatus(app);
                    status = status.substring(0, status.length() - 1) + ",\"app_version\":\"" + esc(version(app)) + "\"}";
                    String r = post(url + "/api/car/status", status, token);
                    lastSent = System.currentTimeMillis();
                    state = "connected";
                    for (String[] cmd : commands(r)) run(url, token, cmd[0], cmd[1]);
                    sessions(url, token);
                    extras(url, token);
                    if (Monitor.latest.charging) wait = 20000;
                }
            } catch (HttpError e) {
                state = e.code == 402 ? "not paid: subscribe on the web page" : e.code == 401 ? "this car isn't linked any more" : "error " + e.code;
                if (e.code == 401) { prefs(app).edit().putString("cloudToken", "").apply(); stop = true; synchronized (Cloud.class) { running = null; } }
                wait = 300000;
            } catch (Exception e) {
                state = "offline: " + HevSource.root(e);
            }
            try { Thread.sleep(wait); } catch (InterruptedException ignored) { }
        }
    }

    private void run(String url, String token, String id, String kind) throws IOException {
        String msg = "stop".equals(kind) ? CarWriter.stop(app, "the cloud page")
            : "resume".equals(kind) ? CarWriter.resume(app, "the cloud page") : "Unknown request.";
        boolean ok = msg.startsWith("Limit lowered") || msg.startsWith("Limits back")
            || msg.startsWith("Charging stopped") || msg.startsWith("Charging again") || msg.startsWith("The charge has ended");
        post(url + "/api/car/ack", "{\"id\":" + id + ",\"ok\":" + ok + ",\"message\":\"" + esc(msg) + "\"}", token);
    }

    private void sessions(String url, String token) throws IOException {
        if (Monitor.sessions == null) return;
        long upTo = prefs(app).getLong("cloudSessionsUpTo", 0);
        for (Sessions.Session s : Monitor.sessions.history()) {
            if (s.end <= upTo) continue;
            String peak = Float.isNaN(s.peakKw) ? "" : String.format(Locale.US, "\"peak_kw\":%.1f,", s.peakKw);
            String j = String.format(Locale.US, "{\"start\":%d,\"end\":%d,\"kind\":\"%s\",\"soc0\":%.1f,\"soc1\":%.1f,\"kwh\":%.2f,"
                + "\"cost\":%.2f,%s\"estimated\":%s,\"place\":\"%s\"}",
                s.start, s.end, esc(s.kind), s.soc0, s.soc1, s.kwh, s.cost, peak, s.estimated, esc(s.where.isEmpty() ? s.place : s.where));
            post(url + "/api/car/session", j, token);
            prefs(app).edit().putLong("cloudSessionsUpTo", s.end).apply();
        }
    }

    // ------------------------------------------------------------ drives and backups

    static boolean backsUp(Context c) { return prefs(c).getBoolean("cloudBackup", true); }

    static volatile boolean backupNow;           // asked for on the Backup page
    static volatile String backupState = "";     // how the last one went, for that page
    private boolean old;                         // the server doesn't know drives and backups yet
    private long backupNext;                     // ms since the head unit started: no try before (0: any time)

    /** a trouble here is said on the Backup page, and never stops the status or a charge's stop */
    void extras(String url, String token) {
        SharedPreferences p = prefs(app);
        if (backupNow) old = false;
        if (old) return;
        try {
            if (p.getBoolean("cloudForget", false)) {
                post(url + "/api/car/forget-drives", "{}", token);
                p.edit().remove("cloudForget").remove("cloudBackupSum").apply();
                backupNext = 0;
            }
            if (!backsUp(app) && !backupNow) return;
            if (backsUp(app)) drives(url, token);
            long now = System.currentTimeMillis(), at = p.getLong("cloudBackupAt", 0);
            if (!backupNow && now - at < 20 * 3600000L && now >= at) return;
            // newly linked with nothing logged yet (a new or reset car): its empty backup would be the newest, the one Restore takes
            if (!backupNow && at == 0 && !logged()) return;
            // once an hour until one went: not everything read again, or megabytes sent again, with every check-in
            long up = android.os.SystemClock.elapsedRealtime();
            if (!backupNow && backupNext > 0 && up < backupNext) return;
            backupNext = up + 3600000;
            boolean asked = backupNow;
            backupNow = false;
            com.nemesis.kilowatch.core.Backup b = Backups.make(app);
            if (b == null) { if (asked) backupState = "Nothing to back up yet."; return; }
            b.withoutSpots();
            long sum = b.sum();
            if (!asked && sum == p.getLong("cloudBackupSum", -1)) return;
            request("POST", url + "/api/car/backup", b.zip(), "application/zip", token);
            p.edit().putLong("cloudBackupAt", now).putLong("cloudBackupSum", sum).apply();
            backupState = "";
        } catch (HttpError e) {
            backupNow = false;
            if (e.code == 404) { old = true; backupState = "Your server is an older version: update it for drives and backups."; }
            else backupState = "The server answered with error " + e.code + ".";
        } catch (Exception e) {
            backupNow = false;
            backupState = "Couldn't send it: " + HevSource.root(e);
        }
    }

    private static boolean logged() {
        return Monitor.sessions != null && !Monitor.sessions.history().isEmpty() || Monitor.drives != null && !Monitor.drives.history().isEmpty();
    }

    /** the drives it doesn't have, 40 at a time */
    private void drives(String url, String token) throws IOException {
        if (Monitor.drives == null) return;
        SharedPreferences p = prefs(app);
        if (!p.getBoolean("cloudLosses", false)) p.edit().putBoolean("cloudLosses", true).putLong("cloudDrivesUpTo", 0).apply();   // 0.2.1: every drive's energy corrected, there too
        long upTo = p.getLong("cloudDrivesUpTo", 0);
        List<Drives.Drive> all = new ArrayList<Drives.Drive>(Monitor.drives.history());
        if (all.isEmpty() || all.get(all.size() - 1).end <= upTo) return;
        List<Trips.Route> routes = Trips.routes(all, System.currentTimeMillis());
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (int i = 0; i < all.size(); i++) {
            Drives.Drive d = all.get(i);
            if (d.end > upTo) {
                Trips.Route r = Trips.of(routes, d);
                b.append(n++ > 0 ? "," : "").append(StatusJson.drive(d, Trips.against(r, all, d), Style.driving(r, all, d)));
            }
            if (n == 0 || n < 40 && i < all.size() - 1) continue;
            post(url + "/api/car/drives", "{\"drives\":[" + b + "]}", token);
            p.edit().putLong("cloudDrivesUpTo", d.end).apply();
            b.setLength(0); n = 0;
        }
    }

    /** the backups on the server, newest first, from any car of the account: their numbers there. On a worker thread */
    static List<String> backups(Context c) throws IOException {
        String url = server(c), token = prefs(c).getString("cloudToken", "");
        byte[] list;
        try { list = request("GET", url + "/api/car/backups", null, null, token); }
        catch (HttpError e) { if (e.code == 404) throw new IOException("your server is an older version: update it first"); throw e; }
        List<String> ids = new ArrayList<String>();
        Matcher m = Pattern.compile("\"id\"\\s*:\\s*(\\d+)").matcher(new String(list, "UTF-8"));
        while (m.find()) ids.add(m.group(1));
        return ids;
    }

    static byte[] backup(Context c, String id) throws IOException {
        return request("GET", server(c) + "/api/car/backup/" + id, null, null, prefs(c).getString("cloudToken", ""));
    }

    // ------------------------------------------------------------ JSON, just what's needed

    static List<String[]> commands(String json) {
        List<String[]> out = new ArrayList<String[]>();
        Matcher m = Pattern.compile("\\{[^{}]*\\}").matcher(json);
        while (m.find()) {
            String o = m.group(), id = num(o, "id"), kind = field(o, "kind");
            if (id != null && kind != null) out.add(new String[] { id, kind });
        }
        return out;
    }

    static String field(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1).replace("\\\"", "\"").replace("\\\\", "\\") : null;
    }

    private static String num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(\\d+)").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (ch == '"' || ch == '\\') b.append('\\').append(ch);
            else if (ch < 0x20) b.append(' ');
            else b.append(ch);
        }
        return b.toString();
    }

    // ------------------------------------------------------------ HTTP(S)

    static final class HttpError extends IOException {
        final int code;
        HttpError(int code, String body) { super("HTTP " + code + " " + body); this.code = code; }
    }

    static String post(String url, String json, String token) throws IOException {
        return new String(request("POST", url, json.getBytes("UTF-8"), "application/json", token), "UTF-8");
    }

    private static byte[] request(String method, String url, byte[] b, String type, String token) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        if (h instanceof HttpsURLConnection) ((HttpsURLConnection) h).setSSLSocketFactory(tls());
        h.setConnectTimeout(10000);
        h.setReadTimeout(b != null && b.length > 65536 ? 60000 : 15000);
        h.setRequestMethod(method);
        h.setRequestProperty("User-Agent", "Kilowatch");
        if (token != null) h.setRequestProperty("Authorization", "Bearer " + token);
        if (b != null) {
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", type);
            h.setFixedLengthStreamingMode(b.length);
            OutputStream o = h.getOutputStream();
            try { o.write(b); } finally { o.close(); }
        }
        int code = h.getResponseCode();
        InputStream in = code >= 400 ? h.getErrorStream() : h.getInputStream();
        byte[] body = in == null ? new byte[0] : read(in);
        h.disconnect();
        if (code >= 400 && !(code == 403 && url.endsWith("/api/link"))) throw new HttpError(code, new String(body, "UTF-8"));
        return body;
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                o.write(buf, 0, n);
                if (o.size() > 16 << 20) throw new IOException("the answer is too large");
            }
        } finally { in.close(); }
        return o.toByteArray();
    }

    private static SSLSocketFactory tls;

    /** TLS 1.2 on, and the system's roots plus ISRG Root X1/X2 */
    static synchronized SSLSocketFactory tls() throws IOException {
        if (tls != null) return tls;
        try {
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            int n = 0;
            TrustManagerFactory def = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            def.init((KeyStore) null);
            for (TrustManager t : def.getTrustManagers()) {
                if (t instanceof X509TrustManager) {
                    for (X509Certificate x : ((X509TrustManager) t).getAcceptedIssuers()) ks.setCertificateEntry("sys" + n++, x);
                }
            }
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            ks.setCertificateEntry("isrg-x1", cf.generateCertificate(new ByteArrayInputStream(ISRG_X1.getBytes("US-ASCII"))));
            ks.setCertificateEntry("isrg-x2", cf.generateCertificate(new ByteArrayInputStream(ISRG_X2.getBytes("US-ASCII"))));
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, tmf.getTrustManagers(), null);
            tls = new Tls12(ctx.getSocketFactory());
            return tls;
        } catch (Exception e) {
            throw new IOException("TLS setup: " + e);
        }
    }

    /** turns TLS 1.2 (and 1.1) on for every socket: Android 4.4 supports them but leaves them off */
    static final class Tls12 extends SSLSocketFactory {
        private final SSLSocketFactory d;
        Tls12(SSLSocketFactory d) { this.d = d; }
        private Socket on(Socket s) {
            if (s instanceof SSLSocket) {
                SSLSocket ss = (SSLSocket) s;
                List<String> want = new ArrayList<String>();
                for (String p : ss.getSupportedProtocols()) if (p.equals("TLSv1.3") || p.equals("TLSv1.2") || p.equals("TLSv1.1")) want.add(p);
                if (!want.isEmpty()) ss.setEnabledProtocols(want.toArray(new String[0]));
            }
            return s;
        }
        public String[] getDefaultCipherSuites() { return d.getDefaultCipherSuites(); }
        public String[] getSupportedCipherSuites() { return d.getSupportedCipherSuites(); }
        public Socket createSocket(Socket s, String host, int port, boolean close) throws IOException { return on(d.createSocket(s, host, port, close)); }
        public Socket createSocket(String host, int port) throws IOException { return on(d.createSocket(host, port)); }
        public Socket createSocket(String host, int port, InetAddress la, int lp) throws IOException { return on(d.createSocket(host, port, la, lp)); }
        public Socket createSocket(InetAddress host, int port) throws IOException { return on(d.createSocket(host, port)); }
        public Socket createSocket(InetAddress a, int port, InetAddress la, int lp) throws IOException { return on(d.createSocket(a, port, la, lp)); }
    }

    // Let's Encrypt's roots (public certificates, from the system's ca-certificates)
    private static final String ISRG_X1 =
        "-----BEGIN CERTIFICATE-----\n" +
        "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\n" +
        "-----END CERTIFICATE-----\n";
    private static final String ISRG_X2 =
        "-----BEGIN CERTIFICATE-----\n" +
        "MIICGzCCAaGgAwIBAgIQQdKd0XLq7qeAwSxs6S+HUjAKBggqhkjOPQQDAzBPMQsw\n" +
        "CQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJuZXQgU2VjdXJpdHkgUmVzZWFyY2gg\n" +
        "R3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBYMjAeFw0yMDA5MDQwMDAwMDBaFw00\n" +
        "MDA5MTcxNjAwMDBaME8xCzAJBgNVBAYTAlVTMSkwJwYDVQQKEyBJbnRlcm5ldCBT\n" +
        "ZWN1cml0eSBSZXNlYXJjaCBHcm91cDEVMBMGA1UEAxMMSVNSRyBSb290IFgyMHYw\n" +
        "EAYHKoZIzj0CAQYFK4EEACIDYgAEzZvVn4CDCuwJSvMWSj5cz3es3mcFDR0HttwW\n" +
        "+1qLFNvicWDEukWVEYmO6gbf9yoWHKS5xcUy4APgHoIYOIvXRdgKam7mAHf7AlF9\n" +
        "ItgKbppbd9/w+kHsOdx1ymgHDB/qo0IwQDAOBgNVHQ8BAf8EBAMCAQYwDwYDVR0T\n" +
        "AQH/BAUwAwEB/zAdBgNVHQ4EFgQUfEKWrt5LSDv6kviejM9ti6lyN5UwCgYIKoZI\n" +
        "zj0EAwMDaAAwZQIwe3lORlCEwkSHRhtFcP9Ymd70/aTSVaYgLXTWNLxBo1BfASdW\n" +
        "tL4ndQavEi51mI38AjEAi/V3bNTIZargCyzuFJ0nN6T5U6VR5CmD1/iQMVtCnwr1\n" +
        "/q4AaOeMSQ+2b1tbFfLn\n" +
        "-----END CERTIFICATE-----\n";
}
