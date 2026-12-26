package com.nemesis.kilowatch.core;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The drive log (drives.csv): each drive's time, distance, places, battery level and where the energy went,
 * from the car's own totals (Snapshot.driveWh), which start again each time the car is switched on.
 *
 * The drive under way is kept in drive.csv every 20 s: the head unit can go off, or restart, without warning.
 * Afterwards the same drive goes on when the car's totals and the odometer have only gone up, else it's logged
 * as it was. Only place names are kept, never a position.
 */
public final class Drives {
    public static final String LOG = "drives.csv", OPEN = "drive.csv";
    public static final int KEEP = 3000;
    static final float MIN_KM = 0.5f;
    static final long SAVE_MS = 20000, OFF_MS = 60000;

    public static final class Drive {
        public long start, end;
        public float odo0, odo1, soc0 = Float.NaN, soc1 = Float.NaN, outC = Float.NaN;
        public float rate = Float.NaN;   // what the energy in the battery cost, per kWh, when it was logged
        public String from = "", to = "";
        public float[] wh = new float[4];   // Power's order; the motors' is what is left after braking gave some back
        public float regen = Float.NaN;     // Wh braking gave back; NaN: the car didn't say
        private float regen0;               // the car's own count when the drive began, if it didn't start again
        public Style style = new Style();

        public float km() { return odo1 - odo0; }
        public float kwh() { return Power.total(wh) / 1000f; }
        public float cost() { return Math.max(0, kwh()) * rate; }

        public String csv() {
            return start + "," + end + "," + f(odo0) + "," + f(odo1) + "," + f(soc0) + "," + f(soc1) + "," + Math.round(wh[0]) + "," + Math.round(wh[1]) + ","
                + Math.round(wh[2]) + "," + Math.round(wh[3]) + "," + f(outC) + "," + (Float.isNaN(rate) ? "" : String.format(Locale.US, "%.4f", rate)) + ","
                + from.replace(',', ' ').replace('\n', ' ') + "," + to.replace(',', ' ').replace('\n', ' ')
                + "," + f(regen) + "," + f(regen0) + "," + style.csv();
        }

        private static String f(float v) { return Float.isNaN(v) ? "" : String.format(Locale.US, "%.1f", v); }
        private static float n(String s) { return s.isEmpty() ? Float.NaN : Float.parseFloat(s); }

        static Drive parse(String line) {
            String[] p = line.trim().split(",", -1);
            if (p.length < 14) return null;
            try {
                Drive d = new Drive();
                d.start = Long.parseLong(p[0]); d.end = Long.parseLong(p[1]);
                d.odo0 = n(p[2]); d.odo1 = n(p[3]); d.soc0 = n(p[4]); d.soc1 = n(p[5]);
                for (int i = 0; i < 4; i++) d.wh[i] = n(p[6 + i]);
                d.outC = n(p[10]); d.rate = n(p[11]); d.from = p[12]; d.to = p[13];
                if (p.length >= 17) {   // from 0.1.4 on
                    d.regen = n(p[14]); d.regen0 = p[15].isEmpty() ? 0 : n(p[15]); d.style = Style.parse(p[16]);
                }
                return d.km() >= 0 && !Float.isNaN(Power.total(d.wh)) ? d : null;
            } catch (RuntimeException e) { return null; }
        }
    }

    private final Sessions.Store store;
    private final List<Drive> log = new CopyOnWriteArrayList<Drive>();   // read from other threads too (the server, Home Assistant)
    private Drive open;
    /** the owner's switch: off, a drive is only followed in memory, for the Energy page */
    public boolean keep = true;
    private boolean drop;     // the drive under way isn't to be logged: begun, or its log deleted, while off
    private float lastOdo = Float.NaN, closedT = -1, km = Float.NaN, regen = Float.NaN;
    private volatile Style live;   // of the drive under way
    private float[] closedWh;
    private long saved;

    public Drives(Sessions.Store store) {
        this.store = store;
        reload();
        if (log.size() > KEEP) {
            log.subList(0, log.size() - KEEP).clear();
            StringBuilder b = new StringBuilder();
            for (Drive d : log) b.append(d.csv()).append('\n');
            store.write(LOG, b.toString());
        }
        if (!log.isEmpty()) lastOdo = log.get(log.size() - 1).odo1;
        String t = store.read(OPEN);
        if (t != null) open = Drive.parse(t);
        if (open != null) live = open.style;   // the first reading decides: goes on, or is logged as it was
    }

    public List<Drive> history() { return log; }

    /** the log as it is in the store: at the start, and after a backup added to it */
    void reload() {
        List<Drive> l = new java.util.ArrayList<Drive>();
        String t = store.read(LOG);
        if (t != null) for (String x : t.split("\n")) { Drive d = Drive.parse(x); if (d != null) l.add(d); }
        log.clear();
        log.addAll(l);
    }

    /** deletes every logged drive, and the one under way isn't logged either */
    public void forget() {
        log.clear();
        drop = open != null;
        store.delete(LOG); store.delete(OPEN);
    }

    /** km of this drive, or of the one just ended; NaN when its start wasn't seen */
    public float km() { return open != null ? open.km() : km; }

    /** Wh braking gave back on this drive, or the one just ended; NaN when not known */
    public float regen() { return open != null ? open.regen : regen; }

    /** a speed, about once a second, from its own thread; ms from a clock that doesn't jump */
    public void speed(long ms, int kmh) {
        Style s = live;
        if (s != null && keep) s.add(ms, kmh);
    }

    /** climate and electronics: these only go up during a drive, so less means the car was switched on again */
    private static float mark(float[] wh) { return wh[1] + wh[2]; }

    /**
     * The car keeps each motor's energy in sixteen bits with a sign: past 32.8 kWh in one go it comes round as
     * minus. A jump that big since the last reading (or the saved one, after a restart) is that; it's put right
     * in the snapshot, so the Energy page has it too.
     */
    private static void whole(float[] wh, float[] was) {
        if (was == null) return;
        while (wh[0] - was[0] < -32768) wh[0] += 65536;
        while (wh[0] - was[0] > 32768) wh[0] -= 65536;
    }

    private float over;         // Wh used since a motor's total stopped at its top
    private int[] lastMotor;
    private float lastMark;
    private long lastAt;

    /**
     * On some cars that total doesn't come round but stays at its top, 32,767 Wh: an Ioniq 6 stood at 34.5 kWh with
     * climate and electronics from 140 km on (#71). From there its power now is added up instead. was: the same drive's
     * last figures, which had it in before a restart. Returns what whole() is to compare with.
     */
    private float[] topped(Snapshot s, float t, float[] was) {
        if (s.motorWh == null) return was;
        if (lastMotor != null && t < lastMark - 1) { over = 0; lastMotor = null; }   // the totals started again
        else if (lastMotor == null) over = was != null && (atTop(s.motorWh[0]) || atTop(s.motorWh[1])) ? Math.max(0, was[0] - s.driveWh[0]) : 0;
        else {
            float h = Math.max(0, Math.min(30000, s.time - lastAt)) / 3600000f;
            for (int i = 0; i < 2; i++) if (atTop(s.motorWh[i]) && s.motorWh[i] == lastMotor[i]) over += s.motorW[i] * h;
            over = Math.max(0, over);
        }
        lastMotor = s.motorWh; lastMark = t; lastAt = s.time;
        if (was == null || over == 0) return was;
        was = was.clone(); was[0] -= over;
        return was;
    }

    private static boolean atTop(int wh) { return wh >= 32700 && wh <= 32767; }

    /** a reading; the clock must be set. rate: what the energy in the battery cost per kWh */
    public void update(Snapshot s, String place, float rate) {
        if (!keep && open != null && !drop) { drop = true; store.delete(OPEN); }
        if (s.asleep || s.driveWh == null || Float.isNaN(s.odoKm)) {
            if (open != null && s.time - open.end > OFF_MS) close(rate);
            return;
        }
        float t = mark(s.driveWh);
        whole(s.driveWh, topped(s, t, open != null && t >= mark(open.wh) - 1 ? open.wh : open == null && closedT >= 0 && t >= closedT ? closedWh : null));
        s.driveWh[0] += over;
        if (open != null && (t < mark(open.wh) - 1 || s.odoKm < open.odo1 - 0.2f || s.time < open.start)) close(rate);
        if (t < closedT) { closedT = -1; km = regen = Float.NaN; }   // the car started its totals again
        if (!s.carOn) {
            if (open == null) return;
            if (!place.isEmpty()) open.to = place;   // the position can come in after parking
            if (s.time - open.end > OFF_MS) close(rate);
            return;
        }
        if (open == null) {
            if (closedT >= 0) return;   // still the drive already logged
            float all = 0;
            for (float x : s.driveWh) all += Math.abs(x);
            // set off before the head unit was up: from where the last drive ended, if that fits
            float since = s.odoKm - lastOdo;
            boolean fits = since >= 0 && since <= 3 && all <= 1500 && since <= 0.013f * all + 0.2f;
            km = Float.NaN;
            if (!fits && all > 150) return;   // joined in the middle: not known, not logged
            open = new Drive();
            drop = !keep;
            open.start = s.time; open.odo0 = fits ? lastOdo : s.odoKm; open.soc0 = s.soc; open.from = place;
            // it starts again with each drive like the others; should it not on some car, it's counted from here
            open.regen0 = s.regenWh > Math.max(200, all) ? s.regenWh : 0;
            live = open.style;
            saved = 0;
        }
        open.end = s.time; open.odo1 = s.odoKm; open.wh = s.driveWh.clone(); open.to = place;
        // none at all over a kilometre or more: the car doesn't fill it
        if (!Float.isNaN(s.regenWh)) open.regen = s.regenWh <= open.regen0 && !(open.regen > 0) ? Float.NaN : Math.max(0, s.regenWh - open.regen0);
        if (Float.isNaN(open.soc0)) open.soc0 = s.soc;
        if (!Float.isNaN(s.soc)) open.soc1 = s.soc;
        if (!Float.isNaN(s.outsideC)) open.outC = s.outsideC;
        if (!drop && (s.time - saved >= SAVE_MS || s.time < saved)) { store.write(OPEN, open.csv()); saved = s.time; }
    }

    private void close(float rate) {
        Drive d = open;
        open = null; live = null;
        regen = d.regen;
        closedWh = d.wh; closedT = mark(d.wh); lastOdo = d.odo1; km = d.km();
        d.rate = rate;
        if (!drop && d.km() >= MIN_KM && d.end > d.start) { log.add(d); store.append(LOG, d.csv()); }
        store.delete(OPEN);   // after the log has it
        drop = false;
    }

    /** the last drives until minKm (leaving one out): {km, the four in Wh}; null under 30 km, too few to call usual */
    public static float[] usual(List<Drive> l, Drive not, float minKm) {
        float[] o = new float[5];
        for (int i = l.size() - 1; i >= 0 && o[0] < minKm; i--) {
            Drive d = l.get(i);
            if (d == not) continue;
            o[0] += d.km();
            for (int k = 0; k < 4; k++) o[k + 1] += d.wh[k];
        }
        return o[0] < 30 || o[1] + o[2] + o[3] + o[4] <= 0 ? null : o;
    }

    private static final String[] WHAT = { "driving itself", "climate", "electronics", "battery care" };

    /** one line on how a drive compares with the usual per distance, and what made the difference */
    public static String why(Drive d, float[] usual) {
        if (usual == null || d.km() < 1.6f) return "";
        float all = 0, was = 0;
        float[] more = new float[4];
        for (int i = 0; i < 4; i++) {
            float a = d.wh[i] / d.km(), b = usual[i + 1] / usual[0];
            all += a; was += b; more[i] = a - b;
        }
        float by = all - was;
        int pc = Math.round(Math.abs(by) / was * 100);
        if (pc < 8) return "About your usual.";
        int a = -1, b = -1;   // the one or two parts that explain it
        for (int i = 0; i < 4; i++) {
            float x = more[i] * Math.signum(by);
            if (x <= 0) continue;
            if (a < 0 || x > more[a] * Math.signum(by)) { b = a; a = i; } else if (b < 0 || x > more[b] * Math.signum(by)) b = i;
        }
        boolean two = b >= 0 && Math.abs(more[b]) >= 0.35f * Math.abs(by);
        return pc + "% " + (by > 0 ? "more" : "less") + " than usual, mostly " + WHAT[a] + (two ? " and " + WHAT[b] : "") + ".";
    }

    /** km of range that climate takes from the energy left, at this drive's rate; 0 while there's too little to tell */
    public static float climateKm(float[] wh, float km, float kwhLeft) {
        if (wh == null || !(km >= 5) || !(kwhLeft > 0)) return 0;
        float t = Power.total(wh);
        if (t < 500 || wh[1] <= 0 || t - wh[1] < 0.2f * t) return 0;
        return kwhLeft * 1000 * (km / (t - wh[1]) - km / t);
    }

    /** what the energy in the battery cost per kWh: the last charges up to a full battery; NaN with none */
    public static float rate(List<Sessions.Session> h, float capKwh) {
        float k = 0, c = 0;
        for (int i = h.size() - 1; i >= 0 && k < capKwh; i--) {
            Sessions.Session x = h.get(i);
            if (!(x.kwh > 0) || Float.isNaN(x.cost)) continue;
            k += x.kwh; c += x.cost;
        }
        return k > 0 ? c / k : Float.NaN;
    }
}
