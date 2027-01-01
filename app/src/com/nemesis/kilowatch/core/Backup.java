package com.nemesis.kilowatch.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * A backup: one zip with the charging history, the plug-in log, the drive log, the graphs of the last charges,
 * and the owner's places and settings. For a USB drive or the owner's own server; restoring only adds what's missing.
 *
 * Settings are picked by name (KEEP): a password, PIN, link or anything the app is in the middle of never gets in
 * because someone forgot to leave it out. Not in it either: raw signals, the command log, VIN (never read).
 * A backup for a server has no spots: the position of a place stays on the car.
 */
public final class Backup {
    /** the logs, by their file names */
    public static final String[] LOGS = { Sessions.LOG, Habits.LOG, Drives.LOG };
    static final String SETTINGS = "settings.txt", INFO = "info.txt";
    private static final String FORMAT = "kilowatch-backup 1";
    private static final int MOST = 40 << 20, FILES = 200;   // unpacked; a real one is a few MB

    private static final Set<String> KEEP = new HashSet<String>(java.util.Arrays.asList(
        "homeRate", "publicRate", "packOwn", "careHigh", "driveLog", "chargeEndPopup", "keepConditioning", "wakeWarn", "plugReminder", "plugBelow", "openOnPlug", "openAtHome", "costAsk", "headHold", "wheelHold", "hwDraw", "ccncLook", "carColor", "energyView",
        "smartOn", "smartEnough", "smartWarm", "smartFloor", "smartExtra", "smartWarmBelow", "smartWarmTemp", "smartKw", "smartBuffer",
        "mqttHost", "mqttPort", "mqttUser", "mqttTopic", "mqttEvery", "racerBest"));

    /** may a setting go into a backup, and out of one */
    public static boolean keeps(String prefs, String key) {
        if (prefs.equals("plans")) return key.equals("placeCount") || key.equals("placeElse") || key.matches("(place|preset)\\d{1,2}");
        return prefs.equals("settings") && KEEP.contains(key);
    }

    private static final Set<String> WHOLE = new HashSet<String>(java.util.Arrays.asList("careHigh", "plugBelow", "headHold", "wheelHold", "energyView", "smartFloor", "smartExtra",
        "smartWarmBelow", "smartWarmTemp", "smartBuffer", "mqttPort", "mqttEvery")), PARTS = new HashSet<String>(java.util.Arrays.asList("homeRate", "publicRate", "packOwn", "smartKw", "racerBest")),
        WORDS = new HashSet<String>(java.util.Arrays.asList("carColor", "mqttHost", "mqttUser", "mqttTopic"));

    /** what kind of value a setting has: Android throws when one is read as another, at every start (HMG-API's review of 0.2.3) */
    static boolean fits(String prefs, String key, Object v) {
        if (prefs.equals("plans")) return key.equals("placeCount") ? v instanceof Integer : v instanceof String;
        return WHOLE.contains(key) ? v instanceof Integer : PARTS.contains(key) ? v instanceof Float : WORDS.contains(key) ? v instanceof String : v instanceof Boolean;
    }

    private static boolean samples(String name) { return name.matches("samples-\\d{1,15}\\.csv"); }

    public long made;                     // when
    public String version = "";           // of the app that made it
    public String needs = "";             // the oldest version that knows everything in it, if it says
    public final Map<String, String> files = new TreeMap<String, String>();
    /** prefs file, then key: Boolean, Integer, Long, Float or String */
    public final Map<String, Map<String, Object>> settings = new TreeMap<String, Map<String, Object>>();

    public void set(String prefs, String key, Object v) {
        if (v == null || !keeps(prefs, key) || !fits(prefs, key, v)) return;
        Map<String, Object> m = settings.get(prefs);
        if (m == null) settings.put(prefs, m = new TreeMap<String, Object>());
        m.put(key, v);
    }

    /** takes the positions out of the places */
    public Backup withoutSpots() {
        Map<String, Object> m = settings.get("plans");
        if (m != null) for (Map.Entry<String, Object> e : m.entrySet()) {
            ChargePlan p = plan(e);
            if (p == null) continue;
            p.lat = p.lon = Double.NaN;
            e.setValue(p.encode());
        }
        return this;
    }

    private static ChargePlan plan(Map.Entry<String, Object> e) {
        return e.getKey().equals("placeCount") || !(e.getValue() instanceof String) ? null : ChargePlan.decode((String) e.getValue());
    }

    /** a place without a spot takes the one of the place of the same name that's on the car now */
    public void spotsFrom(ChargePlan[] now) {
        Map<String, Object> m = settings.get("plans");
        if (m != null) for (Map.Entry<String, Object> e : m.entrySet()) {
            ChargePlan p = plan(e);
            if (p == null || !Double.isNaN(p.lat) || !e.getKey().matches("place\\d+")) continue;
            for (ChargePlan x : now) if (x.name.equals(p.name) && !Double.isNaN(x.lat)) { p.lat = x.lat; p.lon = x.lon; p.radius = x.radius; }
            e.setValue(p.encode());
        }
    }

    public int count(String log) {
        String t = files.get(log);
        int n = 0;
        if (t != null) for (String l : t.split("\n")) if (stamp(l) > 0) n++;
        return n;
    }

    public int places() {
        Map<String, Object> m = settings.get("plans");
        Object n = m == null ? null : m.get("placeCount");
        return n instanceof Integer ? (Integer) n : 0;
    }

    /** the same whatever the time it was made: to see whether there's anything new to back up */
    public long sum() {
        java.util.zip.CRC32 c = new java.util.zip.CRC32();
        c.update(utf(files + settingsText()));
        return c.getValue();
    }

    // ---------------------------------------------------------------- the file

    public byte[] zip() throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ZipOutputStream z = new ZipOutputStream(o);
        put(z, INFO, FORMAT + "\nmade " + made + "\nversion " + version + "\n");
        put(z, SETTINGS, settingsText());
        for (Map.Entry<String, String> e : files.entrySet()) put(z, e.getKey(), e.getValue());
        z.close();
        return o.toByteArray();
    }

    private static void put(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(utf(text));
        z.closeEntry();
    }

    /** throws when it isn't one of ours, or is damaged (the zip checks each file) */
    public static Backup read(byte[] zip) throws IOException {
        Backup b = new Backup();
        boolean ours = false;
        ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip));
        try {
            int total = 0, n = 0;
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                if (++n > FILES) throw new IOException("not a Kilowatch backup");
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                for (int r; (r = z.read(buf)) > 0;) {
                    if ((total += r) > MOST) throw new IOException("too large");
                    o.write(buf, 0, r);
                }
                String name = e.getName(), text = new String(o.toByteArray(), "UTF-8");
                if (name.equals(INFO)) ours = b.info(text);
                else if (name.equals(SETTINGS)) b.settings(text);
                else if (samples(name) || java.util.Arrays.asList(LOGS).contains(name)) b.files.put(name, text);   // no other name gets anywhere
            }
        } catch (IllegalArgumentException e) { throw new IOException("damaged");
        } finally { z.close(); }
        if (!ours) throw new IOException("not a Kilowatch backup, or from a newer version");
        return b;
    }

    /** does it have settings this version of the app doesn't know: they'd be left out without a word */
    public boolean newerThan(String app) {
        int[] a = numbers(app), n = numbers(needs);
        if (a == null || n == null) return false;
        for (int i = 0; i < 3; i++) if (a[i] != n[i]) return a[i] < n[i];
        return false;   // a beta has what its release has
    }

    private static int[] numbers(String v) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6}).*").matcher(v == null ? "" : v);
        return !m.matches() ? null : new int[] { Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)) };
    }

    private boolean info(String t) {
        String[] l = t.split("\n");
        if (!l[0].equals(FORMAT)) return false;
        for (String x : l) {
            if (x.startsWith("made ")) made = Long.parseLong(x.substring(5).trim());
            if (x.startsWith("version ")) version = x.substring(8).trim();
            if (x.startsWith("needs ")) needs = x.substring(6).trim();
        }
        return true;
    }

    /** a line each: prefs|type|key|value */
    private String settingsText() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Map<String, Object>> m : settings.entrySet()) for (Map.Entry<String, Object> e : m.getValue().entrySet()) {
            Object v = e.getValue();
            char t = v instanceof Boolean ? 'B' : v instanceof Integer ? 'I' : v instanceof Long ? 'L' : v instanceof Float ? 'F' : 'S';
            b.append(m.getKey()).append('|').append(t).append('|').append(e.getKey()).append('|')
                .append(String.valueOf(v).replace("\\", "\\\\").replace("\n", "\\n")).append('\n');
        }
        return b.toString();
    }

    private void settings(String text) {
        for (String l : text.split("\n")) {
            String[] p = l.split("\\|", 4);
            if (p.length < 4 || p[1].length() != 1) continue;
            try {
                String v = p[3];
                switch (p[1].charAt(0)) {
                    case 'B': set(p[0], p[2], v.equals("true")); break;
                    case 'I': set(p[0], p[2], Integer.parseInt(v)); break;
                    case 'L': set(p[0], p[2], Long.parseLong(v)); break;
                    case 'F': set(p[0], p[2], Float.parseFloat(v)); break;
                    case 'S': set(p[0], p[2], plain(v)); break;
                    default: break;
                }
            } catch (NumberFormatException ignored) { }   // one bad line doesn't cost the rest
        }
    }

    private static String plain(String v) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\' && i + 1 < v.length()) { c = v.charAt(++i); b.append(c == 'n' ? '\n' : c); } else b.append(c);
        }
        return b.toString();
    }

    private static byte[] utf(String s) {
        try { return s.getBytes("UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    // ---------------------------------------------------------------- restoring

    /** a log line's time; 0 when it isn't one */
    private static long stamp(String l) {
        int i = l.indexOf(',');
        try { return i <= 0 ? 0 : Long.parseLong(l.substring(0, i).trim()); } catch (NumberFormatException e) { return 0; }
    }

    /**
     * What's in the log now and what only the backup has, in order of time. A line that starts at the same time is
     * the same one, and the car's own stays. Overlapping charges can't both be right either: the car's own again.
     */
    public static String merge(String log, String mine, String theirs) {
        if (mine == null) mine = "";
        if (theirs == null) return mine;
        boolean spans = !log.equals(Habits.LOG);
        List<String> out = new ArrayList<String>();
        Set<Long> have = new HashSet<Long>();
        List<long[]> held = new ArrayList<long[]>();
        for (String l : mine.split("\n")) {
            if (stamp(l) <= 0) continue;
            out.add(l); have.add(stamp(l));
            if (spans) held.add(span(l));
        }
        int own = out.size();
        for (String l : theirs.split("\n")) {
            long t = stamp(l);
            if (t <= 0 || !ok(log, l) || !have.add(t)) continue;
            if (spans) {
                long[] s = span(l);
                boolean over = false;
                for (long[] h : held) if (s[0] < h[1] && h[0] < s[1]) { over = true; break; }
                if (over) continue;
            }
            out.add(l);
        }
        if (out.size() == own) return mine;
        Collections.sort(out, new Comparator<String>() {
            public int compare(String a, String b) { long x = stamp(a), y = stamp(b); return x < y ? -1 : x > y ? 1 : 0; }
        });
        StringBuilder b = new StringBuilder();
        for (String l : out) b.append(l).append('\n');
        return b.toString();
    }

    private static boolean ok(String log, String l) {
        return log.equals(Sessions.LOG) ? Sessions.Session.parse(l) != null : log.equals(Drives.LOG) ? Drives.Drive.parse(l) != null : Habits.Event.parse(l) != null;
    }

    private static long[] span(String l) {
        String[] p = l.split(",", 3);
        try { return new long[] { stamp(l), Long.parseLong(p[1].trim()) }; } catch (RuntimeException e) { return new long[] { stamp(l), stamp(l) }; }
    }

    /** puts the logs into the store; {charges, drives} added. The plug-in log and graphs come along */
    public int[] restore(Sessions.Store store, Drives drives) {
        int[] added = new int[2];
        for (String log : LOGS) {
            String mine = store.read(log), all = merge(log, mine, files.get(log));
            int more = lines(all) - lines(mine);
            if (more <= 0) continue;
            store.write(log, all);
            if (log.equals(Sessions.LOG)) added[0] = more;
            if (log.equals(Drives.LOG)) added[1] = more;
        }
        for (Map.Entry<String, String> e : files.entrySet())
            if (samples(e.getKey()) && store.read(e.getKey()) == null) store.write(e.getKey(), e.getValue());
        if (added[1] > 0 && drives != null) drives.reload();
        return added;
    }

    private static int lines(String t) {
        int n = 0;
        if (t != null) for (String l : t.split("\n")) if (stamp(l) > 0) n++;
        return n;
    }
}
