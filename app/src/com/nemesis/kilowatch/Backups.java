package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.nemesis.kilowatch.core.Backup;
import com.nemesis.kilowatch.core.Sessions;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/**
 * Backups (core/Backup) to a USB drive and the owner's server, and back. On USB they go in a folder of their own, not
 * the one for logs: those get posted, and a backup has the owner's places, with their positions.
 */
final class Backups {
    private Backups() { }

    static final String FOLDER = "Kilowatch backup - private";
    static volatile String said;            // the last thing it did, for the Backup page
    static volatile boolean busy;
    static volatile Backup found;           // waiting for the owner to say what to restore
    static volatile String foundOn = "";

    /** everything as it is now; null while there's nothing to keep, or the logged odometer isn't right yet (Monitor.fixOdometer) */
    static Backup make(Context c) {
        SharedPreferences set = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        if (!set.getBoolean("odoKm", false)) return null;
        Plans.count(c);   // the list as it's kept since 0.1.0
        Sessions.Store store = new Monitor.FileStore(c.getFilesDir());
        Backup b = new Backup();
        b.made = System.currentTimeMillis();
        b.version = Cloud.version(c);
        for (String f : Backup.LOGS) { String t = store.read(f); if (t != null && !t.isEmpty()) b.files.put(f, t); }
        String[] all = c.getFilesDir().list();
        if (all != null) for (String f : all) if (f.startsWith("samples-") && f.endsWith(".csv")) { String t = store.read(f); if (t != null) b.files.put(f, t); }
        for (String p : new String[] { "settings", "plans" })
            for (Map.Entry<String, ?> e : c.getSharedPreferences(p, Context.MODE_PRIVATE).getAll().entrySet()) b.set(p, e.getKey(), e.getValue());
        return b.files.isEmpty() && b.settings.isEmpty() ? null : b;
    }

    // ---------------------------------------------------------------- USB

    static void toUsb(final Context c) {
        work("Saving\u2026 leave the drive in.", new Job() { public String run() throws Exception {
            Backup b = make(c);
            if (b == null) return "Nothing to back up yet.";
            byte[] z = b.zip();
            File root = root();
            if (root == null) return "No USB drive found (FAT32 or exFAT).";
            File dir = new File(root, FOLDER);
            if (!dir.mkdirs() && !dir.isDirectory()) return "Couldn't write to the USB drive.";
            File f = new File(dir, "kilowatch-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(b.made)) + ".zip");
            FileOutputStream o = new FileOutputStream(f);
            try { o.write(z); o.getFD().sync(); } finally { o.close(); }
            Export.flush();
            Backup back = Backup.read(bytes(f));   // "Saved" only for one that can be read back
            if (back.sum() != b.sum()) { f.delete(); return "The copy on the USB drive wasn't right. Try another drive."; }
            return "Saved to USB: " + what(b) + ". You can take it out.";
        } });
    }

    static void fromUsb(final Context c) {
        work("Looking on the USB drive\u2026", new Job() { public String run() throws Exception {
            java.util.TreeMap<String, File> all = new java.util.TreeMap<String, File>();   // by date
            boolean drive = false;
            for (String r : Export.ROOTS) {
                File root = new File(r);
                drive |= root.isDirectory();
                for (File dir : new File[] { new File(root, FOLDER), root }) {
                    File[] l = dir.listFiles();
                    // by name: they're dated, and a drive's own times can be off
                    if (l != null) for (File f : l) if (f.getName().matches("kilowatch-(backup-)?\\d{8}(-\\d{6})?\\.zip") || f.getName().equals("kilowatch-backup.zip"))
                        all.put(day(f), f);
                }
            }
            if (all.isEmpty()) return drive ? "No backup on the USB drive." : "No USB drive found (FAT32 or exFAT).";
            final java.util.List<File> files = new java.util.ArrayList<File>(all.descendingMap().values());
            offer(new Shelf() {
                public int size() { return files.size(); }
                public byte[] get(int i) throws IOException { return bytes(files.get(i)); }
            }, "USB drive");
            return "";
        } });
    }

    private static String day(File f) { return f.getName().replaceAll("\\D", ""); }

    private static File root() {
        for (String r : Export.ROOTS) { File f = new File(r); if (f.isDirectory() && f.canWrite()) return f; }
        return null;
    }

    private static byte[] bytes(File f) throws IOException {
        if (f.length() > 16 << 20) throw new IOException("too large");
        byte[] b = new byte[(int) f.length()];
        FileInputStream in = new FileInputStream(f);
        try { for (int n = 0, r; n < b.length; n += r) if ((r = in.read(b, n, b.length - n)) < 0) throw new IOException("cut short"); } finally { in.close(); }
        return b;
    }

    // ---------------------------------------------------------------- the server

    static void fromServer(final Context c) {
        work("Asking your server\u2026", new Job() { public String run() throws Exception {
            final java.util.List<String> ids = Cloud.backups(c);
            if (ids.isEmpty()) return "No backup on your server yet.";
            offer(new Shelf() {
                public int size() { return ids.size(); }
                public byte[] get(int i) throws IOException {
                    try { return Cloud.backup(c, ids.get(i)); }
                    catch (Cloud.HttpError e) { throw e; }   // not that one: another may do
                    catch (IOException e) { throw new Away(e); }
                }
            }, "your server");
            return "";
        } });
    }

    // ---------------------------------------------------------------- restoring

    /** the backups there are, newest first; each is only fetched when it's looked at */
    interface Shelf { int size(); byte[] get(int i) throws IOException; }

    /** the server can't be reached: no use trying the next one */
    private static final class Away extends IOException { Away(IOException e) { super(HevSource.root(e)); } }

    static volatile Shelf shelf;
    private static volatile int at;         // the one in found
    static volatile String stuck;           // why Older or Newer brought nothing

    private static void offer(Shelf s, String on) throws IOException {
        Backup b = open(s, 0, 1);
        shelf = s; foundOn = on; stuck = null; found = b;
    }

    /** the one at i, or if it's damaged the next that way */
    private static Backup open(Shelf s, int i, int by) throws IOException {
        IOException why = null;
        for (; i >= 0 && i < s.size(); i += by) {
            try { Backup b = Backup.read(s.get(i)); at = i; return b; }
            catch (Away e) { throw e; }
            catch (IOException e) { if (why == null) why = e; }
        }
        throw why;
    }

    /** more than one to choose from */
    static boolean several() { return shelf != null && shelf.size() > 1; }

    /** by: 1 an older one, -1 a newer */
    static boolean more(int by) { Shelf s = shelf; return !busy && s != null && at + by >= 0 && at + by < s.size(); }

    static void step(final int by) {
        final Backup was = found;
        final Shelf s = shelf;
        if (was == null || !more(by)) return;
        stuck = null;
        work("", new Job() { public String run() {
            try { Backup b = open(s, at + by, by); if (found == was) found = b; }   // unless cancelled meanwhile
            catch (IOException e) { stuck = "Couldn't open " + (by > 0 ? "an older" : "a newer") + " one: " + (e instanceof Cloud.HttpError ? "your server answered with error " + ((Cloud.HttpError) e).code : e.getMessage()) + "."; }
            return "";
        } });
    }

    /** on the main thread, where the logs are written: nothing else is writing them then */
    static void restore(final Context c, final boolean settings) {
        final Backup b = found;
        found = null;
        if (b == null) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() { public void run() {
            try { said = put(c, b, settings); } catch (Throwable t) { said = "Couldn't restore it: " + HevSource.root(t); }
            CarWriter.log(c, "backup: " + said);
        } });
    }

    static String put(Context c, Backup b, boolean settings) {
        Sessions.Store store = new Monitor.FileStore(c.getFilesDir());
        SharedPreferences set = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        // its odometer readings are right already (make): don't let the first reading of a new install correct them again
        if (!set.getBoolean("odoKm", false) && store.read(Sessions.LOG) == null) set.edit().putBoolean("odoKm", true).commit();
        int[] n = b.restore(store, Monitor.drives);
        if (Monitor.sessions != null) Monitor.sessions.reload();
        if (settings) {
            b.spotsFrom(Plans.all(c));
            for (Map.Entry<String, Map<String, Object>> m : b.settings.entrySet()) {
                SharedPreferences.Editor e = c.getSharedPreferences(m.getKey(), Context.MODE_PRIVATE).edit();
                for (Map.Entry<String, Object> x : m.getValue().entrySet()) {
                    Object v = x.getValue();
                    if (v instanceof Boolean) e.putBoolean(x.getKey(), (Boolean) v);
                    else if (v instanceof Integer) e.putInt(x.getKey(), (Integer) v);
                    else if (v instanceof Long) e.putLong(x.getKey(), (Long) v);
                    else if (v instanceof Float) e.putFloat(x.getKey(), (Float) v);
                    else e.putString(x.getKey(), (String) v);
                }
                e.commit();
            }
            // the car is still where it was, by name or position: standing there isn't an arrival, which would send
            // that place's settings to the car
            set.edit().putInt("fenceAt", here(Plans.all(c))).commit();
            Plans.listVersion++;
            Monitor.sessions(c);   // the rates
        }
        // both newer and older ones may have been added: the server gets the lot again (it keeps each once)
        if (n[0] + n[1] > 0) set.edit().putLong("cloudSessionsUpTo", 0).putLong("cloudDrivesUpTo", 0).commit();
        return (n[0] + n[1] == 0 ? "Nothing was missing from your history" : "Added " + count(n[0], "charge") + " and " + count(n[1], "drive"))
            + (settings ? ". Places and settings are back." : ".");
    }

    private static int here(com.nemesis.kilowatch.core.ChargePlan[] places) {
        for (int i = 0; i < places.length - 1; i++) {
            com.nemesis.kilowatch.core.ChargePlan p = places[i];
            if (!Monitor.place.isEmpty() && p.name.equals(Monitor.place)) return i;
            if (com.nemesis.kilowatch.core.Geofence.hasSpot(p) && Monitor.fixAge() < 120000
                && com.nemesis.kilowatch.core.Geofence.meters(Monitor.lat, Monitor.lon, p.lat, p.lon) <= p.radius) return i;
        }
        return -1;
    }

    // ---------------------------------------------------------------- words

    static String count(int n, String what) { return n + " " + what + (n == 1 ? "" : "s"); }

    static String what(Backup b) {
        return count(b.count(Sessions.LOG), "charge") + ", " + count(b.count(com.nemesis.kilowatch.core.Drives.LOG), "drive") + ", " + count(b.places(), "place");
    }

    private interface Job { String run() throws Exception; }

    private static void work(String now, final Job j) {
        if (busy) return;
        busy = true;
        said = now;
        new Thread(new Runnable() { public void run() {
            try { said = j.run(); } catch (Cloud.HttpError e) { said = "Your server answered with error " + e.code + "."; }
            catch (IOException e) { said = "That didn't work: " + (e.getClass() == IOException.class ? e.getMessage() : HevSource.root(e)); }
            catch (Throwable t) { said = "That didn't work: " + HevSource.root(t); } finally { busy = false; }
        } }, "kilowatch-backup").start();
    }
}
