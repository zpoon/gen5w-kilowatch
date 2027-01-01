package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.Backup;
import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Drives;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Snapshot;

import java.io.File;
import java.util.ArrayList;

/** the app's own backup and server code against a real server (kilowatch_cloud.py) and a folder as the USB drive */
public class BackupSim {
    static int bad;
    static Context c = new Context();

    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) bad++; }

    static SharedPreferences set() { return c.getSharedPreferences("settings", 0); }

    /** a car that never had Kilowatch */
    static void fresh() {
        Cloud.prefs(c).edit().putString("cloudToken", "").apply(); Cloud.apply(c);
        for (String p : new String[] { "settings", "plans" }) for (String k : new ArrayList<String>(c.getSharedPreferences(p, 0).getAll().keySet())) c.getSharedPreferences(p, 0).edit().remove(k).apply();
        File[] l = c.getFilesDir().listFiles(); if (l != null) for (File f : l) f.delete();
        Monitor.sessions = null; Monitor.drives = null; Monitor.place = ""; Backups.found = null; Backups.said = null;
        Monitor.sessions(c); Monitor.drives = new Drives(new Monitor.FileStore(c.getFilesDir()));
    }

    static void until(String what, java.util.concurrent.Callable<Boolean> f) throws Exception {
        for (int i = 0; i < 200 && !f.call(); i++) Thread.sleep(50);
        check(f.call(), what);
    }

    static final java.util.concurrent.Callable<Boolean> IDLE = new java.util.concurrent.Callable<Boolean>() { public Boolean call() { return !Backups.busy; } };

    static void drive(int n) {
        long t0 = 1790000000000L;
        StringBuilder a = new StringBuilder(), b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            Drives.Drive d = new Drives.Drive(); d.start = t0 + i * 86400000L; d.end = d.start + 1800000; d.odo0 = i * 50; d.odo1 = d.odo0 + 21.5f; d.from = "Home"; d.to = "Work"; d.wh = new float[] { 3000 + i, 400, 200, 0 }; d.regen = 600; d.rate = 0.14f;
            a.append(d.csv()).append('\n');
            Sessions.Session s = new Sessions.Session(); s.start = d.end + 3600000; s.end = s.start + 7200000; s.kind = "ac"; s.soc0 = 60; s.soc1 = 80; s.kwh = 15; s.cost = 2.1f; s.where = "Home";
            b.append(s.csv()).append('\n');
        }
        Monitor.FileStore f = new Monitor.FileStore(c.getFilesDir());
        f.write(Drives.LOG, a.toString()); f.write(Sessions.LOG, b.toString());
        Monitor.drives = new Drives(f);
    }

    static String sql(String db, String q) throws Exception {
        Process p = new ProcessBuilder("python3", "-I", "-c", "import sqlite3,sys;r=sqlite3.connect(sys.argv[1]).execute(sys.argv[2]).fetchall();print(r[0][0] if r else '')", db, q).start();
        java.util.Scanner s = new java.util.Scanner(p.getInputStream()).useDelimiter("\\A");
        return s.hasNext() ? s.next().trim() : "";
    }

    static void link(String base, final String db) throws Exception {
        sql2(db, "INSERT OR REPLACE INTO links (code, account, expires) VALUES ('123456', 1, 4000000000)");
        check(Cloud.link(c, base, "123456").startsWith("Linked"), "the car links");
    }

    static void sql2(String db, String q) throws Exception {
        new ProcessBuilder("python3", "-I", "-c", "import sqlite3,sys;d=sqlite3.connect(sys.argv[1]);d.execute(sys.argv[2]);d.commit()", db, q).inheritIO().start().waitFor();
    }

    public static void main(String[] x) throws Exception {
        final String base = x[0], db = x[1];
        File usb = new File(x[2]);
        for (int i = 0; i < Export.ROOTS.length; i++) Export.ROOTS[i] = usb.getPath() + (i == 0 ? "" : "-none" + i);
        Context.files = new File(x[2] + "-app");
        Monitor.app = c;
        Snapshot s = new Snapshot(); s.time = System.currentTimeMillis(); s.soc = 70; s.miles = true; s.park = true; Monitor.latest = s;

        // ---- USB
        fresh();
        Backups.toUsb(c); until("done", IDLE); check(Backups.said.contains("Nothing to back up"), "before the car is read: " + Backups.said);
        drive(95);
        set().edit().putBoolean("odoKm", true).putFloat("homeRate", 0.13f).putString("pin", "424242").putString("mqttPass", "hunter2").putString("mqttHost", "10.0.0.5").putInt("smartFloor", 40).apply();
        ChargePlan home = Plans.place(c, 0); home.lat = 41.25; home.lon = -72.5; home.radius = 150; home.acLimit = 70; Plans.savePlace(c, 0, home);
        int k = Plans.add(c); ChargePlan mom = Plans.place(c, k); mom.name = "Mom's"; Plans.savePlace(c, k, mom);
        Backups.toUsb(c); until("done", IDLE); check(Backups.said.contains("Saved to USB: 95 charges, 95 drives, 3 places"), Backups.said);
        File[] l = new File(usb, Backups.FOLDER).listFiles();
        String z = l == null || l.length != 1 ? "" : l[0].getName(); check(z.matches("kilowatch-\\d{8}-\\d{6}\\.zip"), "in its own folder: " + z);
        check(!new File(usb, "Kilowatch").exists(), "not among the logs people post");
        String mine = new Monitor.FileStore(c.getFilesDir()).read(Drives.LOG);

        fresh();
        Backups.fromUsb(c); until("found it", IDLE);
        check(Backups.found != null && Backups.found.count(Drives.LOG) == 95 && Backups.foundOn.equals("USB drive"), "the backup is offered first: " + Backups.said);
        Backup f = Backups.found;
        String did = Backups.put(c, f, false);
        check(did.equals("Added 95 charges and 95 drives.") && Monitor.drives.history().size() == 95 && mine.equals(new Monitor.FileStore(c.getFilesDir()).read(Drives.LOG)), "history only: " + did);
        check(!set().contains("homeRate") && Plans.own(c) == 2 && set().getBoolean("odoKm", false), "settings left alone, the odometer not corrected twice");
        Monitor.place = "Home";
        did = Backups.put(c, f, true);
        check(did.equals("Nothing was missing from your history. Places and settings are back."), did);
        check(set().getFloat("homeRate", 0) == 0.13f && set().getInt("smartFloor", 0) == 40 && Plans.own(c) == 3 && Plans.place(c, 2).name.equals("Mom's") && Plans.place(c, 0).lat == 41.25 && Monitor.sessions.homeRate == 0.13f, "places, spots and prices");
        check(!set().contains("pin") && !set().contains("mqttPass") && set().getString("mqttHost", "").equals("10.0.0.5"), "no PIN, no password");
        check(set().getInt("fenceAt", -1) == 0, "standing at home isn't an arrival");
        java.nio.file.Files.write(new File(usb, Backups.FOLDER + "/kilowatch-20990101-000000.zip").toPath(), "PK nothing".getBytes());
        Backups.found = null;
        Backups.fromUsb(c); until("done", IDLE); check(Backups.found != null && Backups.found.count(Drives.LOG) == 95, "the newest is damaged: the one before it");
        f = Backups.found; Backups.step(-1); until("done", IDLE); check(Backups.found == f && Backups.stuck != null && Backups.stuck.startsWith("Couldn't open a newer one: not a Kilowatch backup"), "newer, but damaged: " + Backups.stuck);
        check(!Backups.more(1) && Backups.several(), "none older");
        l[0].delete(); Backups.found = null;
        Backups.fromUsb(c); until("done", IDLE); check(Backups.found == null && Backups.said.startsWith("That didn't work: not a Kilowatch backup"), "only a damaged one: " + Backups.said);

        // ---- the server
        final SharedPreferences p = set();
        check(Cloud.link(c, "localhost:8080", "123456").startsWith("That's the car itself"), "localhost, typed in the car, is explained");
        link(base, db);
        until("a backup went by itself", new java.util.concurrent.Callable<Boolean>() { public Boolean call() { return p.getLong("cloudBackupAt", 0) > 0; } });
        check(sql(db, "SELECT count(*) FROM drives").equals("95") && sql(db, "SELECT count(*) FROM sessions").equals("95"), "95 drives and sessions there");
        check(sql(db, "SELECT data FROM drives ORDER BY start DESC LIMIT 1").contains("vs_usual"), "compared with the usual");
        String page = sql(db, "SELECT status FROM cars");
        check(page.contains("\"month_cost\"") && !page.contains("41.25"), "the status, with no position");
        byte[] got = Cloud.backup(c, Cloud.backups(c).get(0));
        Backup sv = Backup.read(got);
        check(sv.count(Drives.LOG) == 95 && sv.places() == 3 && !sv.settings.toString().contains("41.25"), "the server's backup has no position");
        // an old car's, on a new one
        Cloud.unlink(c); Thread.sleep(500); fresh();
        set().edit().putBoolean("odoKm", true).putInt("smartFloor", 30).apply();
        String kept = sql(db, "SELECT count(*) FROM backups");
        link(base, db);
        new Cloud(c).extras(base, set().getString("cloudToken", "")); Thread.sleep(500);
        check(Backups.make(c) != null && sql(db, "SELECT count(*) FROM backups").equals(kept), "nothing logged yet: its empty backup doesn't get in front of the old one");
        Backups.fromServer(c); until("done", IDLE); check(Backups.found != null && Backups.foundOn.equals("your server"), "a newly linked car finds it: " + Backups.said);
        did = Backups.put(c, Backups.found, true); check(did.startsWith("Added 95 charges and 95 drives"), did);
        new Cloud(c).extras(base, set().getString("cloudToken", ""));
        check(Integer.parseInt(sql(db, "SELECT count(*) FROM backups")) > Integer.parseInt(kept), "and its own go from then on");
        // reset, and a drive logged before restoring: its own backup is the newest, the old one is still there to choose
        Cloud.unlink(c); Thread.sleep(500); fresh(); drive(1);
        set().edit().putBoolean("odoKm", true).apply();
        link(base, db);
        until("its own backup went", new java.util.concurrent.Callable<Boolean>() { public Boolean call() { return p.getLong("cloudBackupAt", 0) > 0; } });
        Backups.fromServer(c); until("done", IDLE);
        check(Backups.found != null && Backups.found.count(Drives.LOG) == 1 && !Backups.more(-1) && Backups.more(1), "the newest is offered first");
        Backups.step(1); until("done", IDLE); check(Backups.found.count(Drives.LOG) == 95 && Backups.more(-1), "Older: the one from before the reset");
        Backups.step(-1); until("done", IDLE); check(Backups.found.count(Drives.LOG) == 1, "and Newer, back again");
        Backups.step(1); Backups.found = null; until("done", IDLE); check(Backups.found == null, "cancelled while one is opening: it stays away");
        Backups.fromServer(c); until("done", IDLE); Backups.step(1); until("done", IDLE);
        did = Backups.put(c, Backups.found, true); check(did.startsWith("Added 94 charges and 94 drives"), did);
        // deleting drives reaches the server
        Monitor.drives.forget();
        set().edit().putBoolean("cloudForget", true).putLong("cloudBackupAt", 0).apply();
        Cloud.unlink(c);

        // a server that refuses backups isn't sent the whole file again with every check-in
        Thread.sleep(500); fresh(); drive(5);
        set().edit().putBoolean("odoKm", true).apply();
        final int[] n = new int[1];
        com.sun.net.httpserver.HttpServer no = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        no.createContext("/", new com.sun.net.httpserver.HttpHandler() { public void handle(com.sun.net.httpserver.HttpExchange e) throws java.io.IOException {
            byte[] b = new byte[4096]; while (e.getRequestBody().read(b) > 0) { }
            boolean z = e.getRequestURI().getPath().endsWith("/backup");
            if (z) n[0]++;
            e.sendResponseHeaders(z ? 500 : 200, -1); e.close();
        } });
        no.start();
        String to = "http://127.0.0.1:" + no.getAddress().getPort();
        Cloud cl = new Cloud(c);
        for (int i = 0; i < 5; i++) { cl.extras(to, "t"); android.os.SystemClock.now += 60000; }
        check(n[0] == 1 && Cloud.backupState.contains("500"), "refused: tried once in five check-ins, not " + n[0]);
        Cloud.backupNow = true; cl.extras(to, "t"); check(n[0] == 2, "asked for: at once");
        android.os.SystemClock.now += 3600000; cl.extras(to, "t"); check(n[0] == 3, "again an hour later");
        set().edit().putBoolean("cloudForget", true).apply(); cl.extras(to, "t"); check(n[0] == 4, "drives deleted: a new backup at once");
        no.stop(0);
        System.out.println(bad == 0 ? "all passed" : bad + " failed");
        System.exit(bad == 0 ? 0 : 1);
    }
}
