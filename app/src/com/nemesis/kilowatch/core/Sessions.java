package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Charging sessions, from the snapshots the app sees while the head unit is on, plus a
 * "while the car was off" summary worked out from the battery level before and after.
 *
 * The head unit is suspended once the ignition is off, so a session that runs with the
 * car off is never seen live. Whenever the readings come back after a gap, whether the head
 * unit started again or only slept with the app still in memory, a battery rise of at least
 * 1 % since the last snapshot becomes an "away" session, its energy estimated from the change.
 */
public final class Sessions {

    public static final class Session {
        public long start, end;
        public String kind;            // ac, dc, away
        public float soc0, soc1, kwh, cost, peakKw = Float.NaN;
        public float range0 = Float.NaN, range1 = Float.NaN;   // km, start and latest (while open; not logged)
        public boolean estimated;      // from the battery level change, not watched live
        public String place = "";      // the preset or place last sent to the car, if any
        public String where = "";      // the saved place the car was at (Geofence), if any
        public float rate = Float.NaN; // that place's cost, $/kWh; NaN: the AC/DC rate by kind
        public float touKwh;           // energy that went in during the place's time-of-use hours
        public float touRate = Float.NaN;   // their rate; NaN: the place has none
        public float odoKm = Float.NaN;  // the odometer while it charged (the car doesn't move)
        public float outC = Float.NaN;   // outside temperature at plug-in, °C
        TimeOfUse tou;                 // while open: the place's hours, for pricing as it charges
        float lastSoc = Float.NaN;     // while open: the level last priced

        public String csv() {
            return String.format(Locale.US, "%d,%d,%s,%.1f,%.1f,%.2f,%.2f,%s,%d,%s,%s,%s,%s,%s,%s,%s",
                start, end, kind, soc0, soc1, kwh, cost, Float.isNaN(peakKw) ? "" : String.format(Locale.US, "%.1f", peakKw),
                estimated ? 1 : 0, place.replace(',', ' '), where.replace(',', ' '),
                Float.isNaN(rate) ? "" : String.format(Locale.US, "%.3f", rate),
                Float.isNaN(touRate) ? "" : String.format(Locale.US, "%.2f", touKwh),
                Float.isNaN(touRate) ? "" : String.format(Locale.US, "%.3f", touRate),
                Float.isNaN(odoKm) ? "" : String.format(Locale.US, "%.1f", odoKm),
                Float.isNaN(outC) ? "" : String.format(Locale.US, "%.1f", outC));
        }

        /** the file with this session's samples (time, battery %, kW), one every 30 s */
        public String samplesFile() {
            return "samples-" + start + ".csv";
        }

        public static Session parse(String line) {
            String[] p = line.split(",", -1);
            if (p.length < 9) return null;
            try {
                Session s = new Session();
                s.start = Long.parseLong(p[0]); s.end = Long.parseLong(p[1]); s.kind = p[2];
                s.soc0 = Float.parseFloat(p[3]); s.soc1 = Float.parseFloat(p[4]);
                s.kwh = Float.parseFloat(p[5]); s.cost = Float.parseFloat(p[6]);
                s.peakKw = p[7].isEmpty() ? Float.NaN : Float.parseFloat(p[7]);
                s.estimated = "1".equals(p[8]);
                if (p.length > 9) s.place = p[9];
                if (p.length > 10) s.where = p[10];
                if (p.length > 11 && !p[11].isEmpty()) s.rate = Float.parseFloat(p[11]);
                if (p.length > 13 && !p[13].isEmpty()) { s.touKwh = Float.parseFloat(p[12]); s.touRate = Float.parseFloat(p[13]); }
                if (p.length > 14 && !p[14].isEmpty()) s.odoKm = Float.parseFloat(p[14]);
                if (p.length > 15 && !p[15].isEmpty()) s.outC = Float.parseFloat(p[15]);
                return s;
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    /** where the tracker keeps its last snapshot and appends sessions (the app: files in its data folder) */
    public interface Store {
        String read(String name);
        void write(String name, String text);
        void append(String name, String line);
        void delete(String name);
    }

    /** sessions whose samples are kept (older sample files are deleted) */
    public static final int KEEP_SAMPLES = 60;
    static final long SAMPLE_EVERY = 30000;

    public static final String LAST = "last.txt", LOG = "sessions.csv";
    /** the open session as of its last sample: the head unit can go off without warning */
    public static final String OPEN = "open.csv";

    private final Store store;
    public float homeRate = 0.17f, publicRate = 0.48f;   // $/kWh, from the settings
    /**
     * A pause while still plugged in shorter than this stays in the same session: solar
     * charging that stops and starts with the clouds, a charger that pauses, a top-up after the
     * limit. Longer (or unplugging) ends it, at the last time it charged.
     */
    public static final long PAUSE_MS = 60 * 60000L;
    private Session open;
    private long lastSample;
    /** the preset or place the app last sent to the car (set by the app) */
    public String place = "";
    /** the saved place the car is at and its cost (set by the app; "" and NaN: none) */
    public String where = "";
    public float whereRate = Float.NaN;
    /** that place's time-of-use hours, or null */
    public TimeOfUse whereTou;

    private boolean save;

    /** readings further apart than this: the head unit was off or asleep in between */
    static final long GAP_MS = 10 * 60000L;
    /** after a gap, how long the level may still catch up (the first readings can be old ones) */
    static final long SETTLE_MS = 3 * 60000L;
    /** 2020-01-01: before it the head unit's clock isn't set yet (it starts in 2015) */
    static final long CLOCK_SET = 1577836800000L;
    private long lastTime = Long.MIN_VALUE;   // of the last snapshot with a level
    private String before;                    // the last snapshot before a gap, until settled
    private long backAt;                      // when the readings came back
    private float backOdo = Float.NaN;
    private Session missed;

    /** false while the head unit's clock isn't set: nothing can be logged with a right time yet */
    public static boolean clockSet(long now) {
        return now >= CLOCK_SET;
    }

    /** On start-up, after recover(): what charged since the last snapshot is looked for as after any gap. */
    public void started() {
        before = store.read(LAST);
        backAt = Long.MIN_VALUE;
    }

    /** a session that charged while nobody was looking, found by the last update(); once */
    public Session missed() {
        Session s = missed;
        missed = null;
        return s;
    }

    /**
     * After a gap: finds a rise in the level since before it. Charging now: the session being
     * watched goes back to before the gap. A session still open: takes the rise. Else an "away" one.
     */
    private void afterGap(Snapshot s, boolean live) {
        if (Float.isNaN(s.soc)) return;
        if (lastTime != Long.MIN_VALUE && s.time - lastTime >= GAP_MS) {
            before = store.read(LAST);
            backAt = Long.MIN_VALUE;
        }
        lastTime = s.time;
        if (before == null) return;
        if (backAt == Long.MIN_VALUE) { backAt = s.time; backOdo = s.odoKm; }
        if (s.time - backAt > SETTLE_MS || Math.abs(s.odoKm - backOdo) > 0.3f) { before = null; return; }   // or driving: could be regen
        Session a = since(before, s);
        if (a == null) return;
        before = null;
        if (open == null && live) {
            a.kind = s.state == Snapshot.State.DC ? "dc" : "ac";
            a.place = place;
            a.lastSoc = s.soc;
            open = a;
            lastSample = Long.MIN_VALUE / 2;
        } else if (open == null) {
            store.append(LOG, a.csv());
            missed = a;
        } else if (!live) {   // it went on charging while the head unit slept, and is over
            open.end = s.time;
            open.soc1 = s.soc;
            open.estimated = true;
            price(open, s.time, capacity(s));
        }   // still charging: update() carries on with it
    }

    /**
     * On start-up, before away(): a session that was still open when the app last stopped
     * (the head unit went off while charging, or within PAUSE_MS of charging stopping) is
     * logged as of its last saved sample, and returned. Whatever charged after that is
     * away()'s, from the last snapshot.
     */
    public Session recover() {
        String line = store.read(OPEN);
        store.delete(OPEN);
        if (line == null || line.trim().isEmpty()) return null;
        Session s;
        try { s = Session.parse(line.trim()); } catch (RuntimeException e) { return null; }
        if (s == null || s.soc1 - s.soc0 < 0.5f) { if (s != null) store.delete(s.samplesFile()); return null; }
        store.append(LOG, s.csv());
        trimSamples();
        return s;
    }

    public Sessions(Store store) {
        this.store = store;
    }

    public Session current() {
        return open;
    }

    /**
     * Called with every snapshot while the app runs. Returns a session that just ended
     * (to show or log), or null.
     */
    public Session update(Snapshot s) {
        Session ended = null;
        boolean live = s.state == Snapshot.State.AC || s.state == Snapshot.State.DC;
        afterGap(s, live);
        if (live && open != null && !open.kind.equals(s.state == Snapshot.State.DC ? "dc" : "ac")) ended = close();   // AC to DC: a new one
        if (live && !Float.isNaN(s.soc)) {
            if (open == null) {
                open = new Session();
                open.start = s.time;
                open.kind = s.state == Snapshot.State.DC ? "dc" : "ac";
                open.soc0 = s.soc;
                open.range0 = s.rangeKm;
                open.odoKm = s.odoKm;
                open.outC = s.outsideC;
                open.place = place;
                open.where = where;
                open.rate = whereRate;
                if (whereTou != null && whereTou.on) { open.tou = whereTou.copy(); open.touRate = whereTou.rate; }
                lastSample = Long.MIN_VALUE / 2;
            }
            if (s.time - lastSample >= SAMPLE_EVERY) {
                lastSample = s.time;
                store.append(open.samplesFile(), s.time + "," + s.soc + "," + (Float.isNaN(s.powerKw) ? "" : String.format(Locale.US, "%.1f", s.powerKw)));
                save = true;
            }
            open.end = s.time;
            open.soc1 = s.soc;
            if (!Float.isNaN(s.rangeKm)) { open.range1 = s.rangeKm; if (Float.isNaN(open.range0)) open.range0 = s.rangeKm; }
            if (!Float.isNaN(s.powerKw) && (Float.isNaN(open.peakKw) || s.powerKw > open.peakKw)) open.peakKw = s.powerKw;
            price(open, s.time, capacity(s));
            if (save) { store.write(OPEN, open.csv()); save = false; }
        } else if (open != null && !(s.plugged && s.time - open.end < PAUSE_MS)) {
            ended = close();   // unplugged, or paused longer than PAUSE_MS
        }
        if (!Float.isNaN(s.soc)) {
            store.write(LAST, s.time + "," + s.soc + "," + (s.plugged ? 1 : 0) + "," + capacity(s));
        }
        return ended;
    }

    /** ends an open session (the app is stopping, or charging stopped) and logs it */
    public Session close() {
        Session s = open;
        open = null;
        store.delete(OPEN);
        if (s != null && s.soc1 - s.soc0 >= 0.5f) {
            store.append(LOG, s.csv());
            trimSamples();
            return s;
        }
        if (s != null) store.delete(s.samplesFile());
        return null;
    }

    /**
     * On start-up, before the first update: if the battery rose by 1 % or more since the
     * last snapshot (the car charged while it was off), log and return that as an "away"
     * session. Otherwise null.
     */
    public Session away(Snapshot now) {
        Session s = since(store.read(LAST), now);
        if (s != null) store.append(LOG, s.csv());
        return s;
    }

    /** what charged between a stored snapshot and now, or null: not logged */
    private Session since(String last, Snapshot now) {
        if (last == null || Float.isNaN(now.soc)) return null;
        String[] p = last.trim().split(",");
        if (p.length < 4) return null;
        try {
            long t = Long.parseLong(p[0]);
            float soc = Float.parseFloat(p[1]);
            float cap = Float.parseFloat(p[3]);
            if (now.soc - soc < 1f || now.time - t < GAP_MS) return null;
            Session s = new Session();
            s.start = t; s.end = now.time; s.kind = "away"; s.estimated = true;
            s.soc0 = soc; s.soc1 = now.soc;
            s.odoKm = now.odoKm;   // the car hasn't moved since it charged: the head unit was off
            s.outC = now.outsideC;
            s.where = where; s.rate = whereRate;   // where the car is parked now: where it charged
            if (whereTou != null && whereTou.on) { s.tou = whereTou.copy(); s.touRate = whereTou.rate; }
            finish(s, Float.isNaN(cap) ? Decoder.DEFAULT_CAPACITY_KWH : cap);
            return s;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** samples of a session: { time, battery %, kW (NaN if unknown) } */
    public List<float[]> samples(Session s) {
        List<float[]> out = new ArrayList<float[]>();
        String all = store.read(s.samplesFile());
        if (all == null) return out;
        for (String l : all.split("\n")) {
            String[] p = l.trim().split(",", -1);
            if (p.length < 3) continue;
            try {
                out.add(new float[] { (Long.parseLong(p[0]) - s.start) / 60000f, Float.parseFloat(p[1]), p[2].isEmpty() ? Float.NaN : Float.parseFloat(p[2]) });
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    private void trimSamples() {
        List<Session> h = history();
        for (int i = 0; i < h.size() - KEEP_SAMPLES; i++) store.delete(h.get(i).samplesFile());
    }

    /**
     * Multiplies the odometer reading kept with each logged session (CSV column 15) and the
     * open one by f, leaving every other field as written. For the readings logged on a car
     * showing miles before the odometer was read as km (Decoder.odometer): f = 1 / 1.609344.
     * Returns how many were changed.
     */
    public int scaleOdometer(float f) {
        int n = 0;
        for (String file : new String[] { LOG, OPEN }) {
            String all = store.read(file);
            if (all == null || all.isEmpty()) continue;
            String[] lines = all.split("\n", -1);   // -1 keeps the trailing empty piece: same line endings back
            for (int k = 0; k < lines.length; k++) {
                String[] p = lines[k].split(",", -1);
                if (p.length <= 14 || p[14].trim().isEmpty()) continue;
                try {
                    p[14] = String.format(Locale.US, "%.1f", Float.parseFloat(p[14].trim()) * f);
                } catch (NumberFormatException e) {
                    continue;
                }
                StringBuilder l = new StringBuilder();
                for (int i = 0; i < p.length; i++) { if (i > 0) l.append(','); l.append(p[i]); }
                lines[k] = l.toString();
                n++;
            }
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < lines.length; k++) { if (k > 0) b.append('\n'); b.append(lines[k]); }
            String out = b.toString();
            store.write(file, out);
        }
        if (open != null && !Float.isNaN(open.odoKm)) open.odoKm *= f;
        return n;
    }

    public List<Session> history() {
        List<Session> out = new ArrayList<Session>();
        String all = store.read(LOG);
        if (all == null) return out;
        for (String l : all.split("\n")) {
            Session s = Session.parse(l.trim());
            if (s != null) out.add(s);
        }
        return out;
    }

    /**
     * A session the car charged while off (no samples): energy from the level change, and with
     * time-of-use hours, split by the share of the time between the two readings that was in
     * them (an estimate, like the session itself).
     */
    private void finish(Session s, float cap) {
        s.kwh = Math.max(0, (s.soc1 - s.soc0) / 100f * cap);
        if (s.tou != null) {
            s.touKwh = s.kwh * s.tou.share(s.start, s.end);
            s.cost = s.touKwh * s.tou.rate + (s.kwh - s.touKwh) * rateFor(s);
        } else {
            s.cost = s.kwh * rateFor(s);
        }
    }

    /**
     * A session watched live: each rise in the battery level is priced at the rate of the time
     * it went in (the time-of-use hours' rate inside them, the session's rate outside), so a
     * charge from the afternoon into the evening is split. Energy as before: level change x
     * pack size.
     */
    private void price(Session s, long now, float cap) {
        if (Float.isNaN(s.lastSoc)) { s.lastSoc = s.soc0; s.cost = 0; s.touKwh = 0; }
        float d = s.soc1 - s.lastSoc;
        if (d > 0) {
            float e = d / 100f * cap;
            boolean in = s.tou != null && s.tou.inside(now);
            if (in) s.touKwh += e;
            s.cost += e * (in ? s.tou.rate : rateFor(s));
            s.lastSoc = s.soc1;
        }
        s.kwh = Math.max(0, (s.soc1 - s.soc0) / 100f * cap);
    }

    /** this calendar month (local time) so far: { kWh, cost, kWh in free time-of-use hours } */
    public float[] month(long now) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(now);
        int m = c.get(java.util.Calendar.MONTH), y = c.get(java.util.Calendar.YEAR);
        float kwh = 0, cost = 0, free = 0;
        for (Session x : history()) {
            c.setTimeInMillis(x.end);
            if (c.get(java.util.Calendar.MONTH) != m || c.get(java.util.Calendar.YEAR) != y) continue;
            kwh += x.kwh; cost += x.cost;
            if (x.touRate == 0f) free += x.touKwh;
        }
        return new float[] { kwh, cost, free };
    }

    /** the session's own rate (its place's), else the DC rate for fast charging and the AC rate otherwise */
    public float rateFor(Session s) {
        if (!Float.isNaN(s.rate)) return s.rate;
        return "dc".equals(s.kind) ? publicRate : homeRate;
    }

    /**
     * Driving between two charges: {km, kWh} from session a (earlier) to b. Distance from the
     * odometer, energy from the battery level drop (a's end to b's start) × capacity, so it
     * includes everything the car spent meanwhile (climate, parked). null when it can't be told
     * or doesn't look right (no odometer, under 1 km or a 3-point drop, or outside 1–13 km/kWh,
     * e.g. when a charge in between wasn't logged).
     */
    public static float[] between(Session a, Session b, float capKwh) {
        if (a == null || b == null || Float.isNaN(a.odoKm) || Float.isNaN(b.odoKm)) return null;
        float km = b.odoKm - a.odoKm, drop = a.soc1 - b.soc0;
        if (km < 1 || drop < 3) return null;
        float kwh = drop / 100f * capKwh, per = km / kwh;
        if (per < 1 || per > 13) return null;
        return new float[] { km, kwh };
    }

    /**
     * Driving efficiency by month for the last n months (oldest first), by the month a stretch
     * ended: {km, kWh, outside °C weighted by distance (NaN if none)}. Months start at
     * firstMonth (Calendar YEAR*12+MONTH of the oldest one).
     */
    public static float[][] monthly(List<Session> h, float capKwh, int firstMonth, int n, java.util.TimeZone tz) {
        float[][] m = new float[n][3];
        float[] tKm = new float[n];
        java.util.Calendar k = java.util.Calendar.getInstance(tz);
        for (int i = 1; i < h.size(); i++) {
            Session a = h.get(i - 1), b = h.get(i);
            float[] d = between(a, b, capKwh);
            if (d == null) continue;
            k.setTimeInMillis(b.start);
            int idx = k.get(java.util.Calendar.YEAR) * 12 + k.get(java.util.Calendar.MONTH) - firstMonth;
            if (idx < 0 || idx >= n) continue;
            m[idx][0] += d[0]; m[idx][1] += d[1];
            float t = Float.isNaN(a.outC) ? b.outC : Float.isNaN(b.outC) ? a.outC : (a.outC + b.outC) / 2;
            if (!Float.isNaN(t)) { m[idx][2] += t * d[0]; tKm[idx] += d[0]; }
        }
        for (int i = 0; i < n; i++) m[i][2] = tKm[i] > 0 ? m[i][2] / tKm[i] : Float.NaN;
        return m;
    }

    /** the last stretches between charges, newest first, until at least minKm: {km, kWh, stretches} */
    public static float[] recent(List<Session> h, float capKwh, float minKm) {
        float km = 0, kwh = 0; int n = 0;
        for (int i = h.size() - 1; i > 0 && km < minKm; i--) {
            float[] d = between(h.get(i - 1), h.get(i), capKwh);
            if (d == null) continue;
            km += d[0]; kwh += d[1]; n++;
        }
        return n == 0 ? null : new float[] { km, kwh, n };
    }

    private static float capacity(Snapshot s) {
        return Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
    }
}
