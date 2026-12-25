package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/**
 * Regular trips, out of the drive log: drives between the same two of the owner's places, about as long
 * each time (Route), and whole outings from a place until the car is back there (next). Only place names.
 */
public final class Trips {
    /** drives that make a trip a regular one; and how many of the last ones are "usual" */
    public static final int MIN = 3, LAST = 10;
    static final long DAY = 86400000L;

    public static final class Route {
        public String from, to;
        /** oldest first, without the detours */
        public final List<Drives.Drive> runs = new ArrayList<Drives.Drive>();
        public int detours;
        public float km;          // the middle distance
        public float[] usual;     // of the last ones, as Drives.usual: {km, the four in Wh}
        public long ms;           // the middle time
        public float outC, rate;  // averages of the last ones; NaN when not known

        public Drives.Drive last() { return runs.get(runs.size() - 1); }
        /** a usual one's energy, over the middle distance */
        public float kwh() { return per(usual) * km / 1000; }
    }

    private Trips() {}

    /** a place of the owner's: "Anywhere else" and nowhere aren't */
    private static boolean named(String p) { return !p.isEmpty() && !p.equals("Anywhere else"); }

    private static boolean between(Drives.Drive d) { return named(d.from) && named(d.to) && !d.from.equals(d.to) && d.km() > 0; }

    /** about the same way: within a fifth, or 1.5 km on a short one */
    private static boolean near(float km, float middle) { return Math.abs(km - middle) <= Math.max(1.5f, middle * 0.2f); }

    /** every regular trip, the most driven of the last 90 days first */
    public static List<Route> routes(List<Drives.Drive> log, final long now) {
        Map<String, List<Drives.Drive>> by = new LinkedHashMap<String, List<Drives.Drive>>();
        for (Drives.Drive d : log) {
            if (!between(d)) continue;
            String k = d.from + "\n" + d.to;
            List<Drives.Drive> l = by.get(k);
            if (l == null) by.put(k, l = new ArrayList<Drives.Drive>());
            l.add(d);
        }
        List<Route> out = new ArrayList<Route>();
        for (List<Drives.Drive> l : by.values()) {
            Route r = route(l);
            if (r != null) out.add(r);
        }
        Collections.sort(out, new Comparator<Route>() {
            public int compare(Route a, Route b) {
                int x = lately(a, now), y = lately(b, now);
                return x != y ? y - x : a.last().start < b.last().start ? 1 : a.last().start > b.last().start ? -1 : 0;
            }
        });
        return out;
    }

    private static int lately(Route r, long now) {
        int n = 0;
        for (Drives.Drive d : r.runs) if (now - d.start < 90 * DAY) n++;
        return n;
    }

    private static Route route(List<Drives.Drive> l) {
        if (l.size() < MIN) return null;
        Route r = new Route();
        // the middle of the last ones, so a new address or road takes over after a while
        List<Float> km = new ArrayList<Float>();
        for (int i = Math.max(0, l.size() - 2 * LAST); i < l.size(); i++) km.add(l.get(i).km());
        r.km = middle(km);
        for (Drives.Drive d : l) if (near(d.km(), r.km)) r.runs.add(d); else r.detours++;
        if (r.runs.size() < MIN) return null;
        r.from = l.get(0).from; r.to = l.get(0).to;
        r.usual = sum(r.runs, null);
        if (!(per(r.usual) > 0)) return null;
        List<Float> ms = new ArrayList<Float>();
        float t = 0, c = 0; int tn = 0, cn = 0;
        for (int i = Math.max(0, r.runs.size() - LAST); i < r.runs.size(); i++) {
            Drives.Drive d = r.runs.get(i);
            ms.add((float) (d.end - d.start));
            if (!Float.isNaN(d.outC)) { t += d.outC; tn++; }
            if (!Float.isNaN(d.rate)) { c += d.rate; cn++; }
        }
        r.ms = (long) middle(ms);
        r.outC = tn == 0 ? Float.NaN : t / tn;
        r.rate = cn == 0 ? Float.NaN : c / cn;
        return r;
    }

    private static float middle(List<Float> v) {
        List<Float> s = new ArrayList<Float>(v);
        Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    /** the last ones added up, one left out */
    private static float[] sum(List<Drives.Drive> runs, Drives.Drive not) {
        float[] o = new float[5];
        for (int i = runs.size() - 1, n = 0; i >= 0 && n < LAST; i--) {
            Drives.Drive d = runs.get(i);
            if (d == not) continue;
            n++;
            o[0] += d.km();
            for (int k = 0; k < 4; k++) o[k + 1] += d.wh[k];
        }
        return o;
    }

    /** Wh per km of a sum */
    private static float per(float[] u) { return u == null || u[0] <= 0 ? Float.NaN : (u[1] + u[2] + u[3] + u[4]) / u[0]; }

    /** the regular trip a drive is one of, else null (a detour isn't) */
    public static Route of(List<Route> routes, Drives.Drive d) {
        for (Route r : routes) if (r.from.equals(d.from) && r.to.equals(d.to)) return r.runs.contains(d) ? r : null;
        return null;
    }

    /** what the trip's other drives say is usual for this one; null under two of them */
    public static float[] usual(Route r, Drives.Drive d) {
        if (r == null || r.runs.size() - (r.runs.contains(d) ? 1 : 0) < MIN - 1) return null;
        float[] u = sum(r.runs, d);
        return per(u) > 0 ? u : null;
    }

    /** kWh that is usual for this drive's distance */
    public static float usualKwh(float[] usual, Drives.Drive d) { return per(usual) * d.km() / 1000; }

    /** this drive over (+) or under (-) the usual, in % */
    public static int more(float[] usual, Drives.Drive d) { return Math.round((d.kwh() / usualKwh(usual, d) - 1) * 100); }

    /** this drive against its regular trip's others, else all driving, in %; Integer.MIN_VALUE: too short, or too few */
    public static int against(Route r, List<Drives.Drive> all, Drives.Drive d) {
        float[] u = usual(r, d);
        if (u == null) u = Drives.usual(all, d, 480);
        return u == null || d.km() < 1.6f ? Integer.MIN_VALUE : more(u, d);
    }

    // ---------------------------------------------------------------- before leaving

    /** an outing: from leaving a place until back there */
    static final class Outing {
        String to;       // the first of the owner's places on the way
        long start;
        float drop;      // % of the battery it took, parked time included
    }

    /** what the usual outing from here takes */
    public static final class Next {
        public String to;
        public int need;     // %, what the busier ones took, rounded up
        public int seen;
        public int back(float soc) { return Math.round(soc - need); }
    }

    static List<Outing> outings(List<Drives.Drive> log, String here) {
        List<Outing> out = new ArrayList<Outing>();
        Outing o = null;
        Drives.Drive first = null, was = null;
        for (Drives.Drive d : log) {
            // a drive missed in between, a charge on the way, or days away: not one to go by
            if (o != null && (Math.abs(d.odo0 - was.odo1) > 1 || !(d.soc0 <= was.soc1 + 1) || d.end - o.start > 36 * 3600000L)) o = null;
            if (o == null && d.from.equals(here) && !Float.isNaN(d.soc0)) { o = new Outing(); o.start = d.start; first = d; }
            was = d;
            if (o == null) continue;
            if (d.to.equals(here)) {
                o.drop = first.soc0 - d.soc1;
                if (o.to != null && o.drop > 0) out.add(o);
                o = null;
            } else if (o.to == null && named(d.to)) o.to = d.to;
        }
        return out;
    }

    /**
     * The outing that usually comes next from here: today's if its usual time to leave isn't well past, else
     * tomorrow's; weekdays and weekends apart, at least three like it in the last 60 days. Null: none to go by.
     */
    public static Next next(List<Drives.Drive> log, String here, long now, TimeZone tz) {
        if (!named(here)) return null;
        List<Outing> all = outings(log, here);
        Calendar c = Calendar.getInstance(tz);
        for (int day = 0; day < 2; day++) {
            c.setTimeInMillis(now);
            int minute = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
            c.add(Calendar.DAY_OF_MONTH, day);
            boolean weekend = weekend(c);
            Map<String, List<Outing>> by = new LinkedHashMap<String, List<Outing>>();
            for (Outing o : all) {
                c.setTimeInMillis(o.start);
                if (now - o.start > 60 * DAY || o.start > now || weekend(c) != weekend) continue;
                List<Outing> l = by.get(o.to);
                if (l == null) by.put(o.to, l = new ArrayList<Outing>());
                l.add(o);
            }
            List<Outing> best = null;
            for (List<Outing> l : by.values()) {
                if (l.size() < MIN || best != null && l.size() <= best.size()) continue;
                if (day == 0) {
                    List<Float> m = new ArrayList<Float>();
                    for (Outing o : l) { c.setTimeInMillis(o.start); m.add((float) (c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE))); }
                    if (minute > middle(m) + 90) continue;   // gone by for today
                }
                best = l;
            }
            if (best == null) continue;
            List<Float> d = new ArrayList<Float>();
            for (int i = Math.max(0, best.size() - LAST); i < best.size(); i++) d.add(best.get(i).drop);
            Collections.sort(d);
            Next n = new Next();
            n.to = best.get(0).to;
            n.seen = best.size();
            n.need = (int) Math.ceil(d.get((int) Math.ceil(d.size() * 0.8) - 1));   // four of five took no more
            return n;
        }
        return null;
    }

    private static boolean weekend(Calendar c) {
        int d = c.get(Calendar.DAY_OF_WEEK);
        return d == Calendar.SATURDAY || d == Calendar.SUNDAY;
    }
}
