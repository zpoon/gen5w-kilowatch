package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * What Kilowatch learns from how the car is used (Smart charging):
 *
 * - When the owner usually leaves each place: unplug times at the place, after the car was
 *   plugged in there for at least MIN_STAY (an overnight charge, not a top-up), per weekday.
 * - How fast a place charges: AC sessions logged there.
 * - How much an outing usually uses: the level at unplugging, then at the next plug-in.
 *
 * The events come from trips.csv (Monitor/SmartCharge): "time,plug|unplug,place,level". Only
 * the place's name is kept, never the position (as for sessions). Times of day are local.
 */
public final class Habits {
    private Habits() { }

    public static final String LOG = "trips.csv";
    /** history used: the last 8 weeks */
    public static final long WINDOW_MS = 56L * 24 * 3600000;
    /** a stay shorter than this isn't an overnight charge: its unplug isn't a departure */
    public static final long MIN_STAY_MS = 3 * 3600000L;
    /** departures further than this from the usual time are left out as one-offs */
    static final int SPREAD_MIN = 120;

    public static final class Event {
        public long t;
        public boolean plug;
        public String where = "";
        public float soc = Float.NaN;

        public Event() { }

        public Event(long t, boolean plug, String where, float soc) {
            this.t = t; this.plug = plug; this.where = where == null ? "" : where; this.soc = soc;
        }

        public String line() {
            return t + "," + (plug ? "plug" : "unplug") + "," + where.replace(',', ' ') + ","
                + (Float.isNaN(soc) ? "" : String.format(Locale.US, "%.1f", soc));
        }

        public static Event parse(String line) {
            String[] p = line.split(",", -1);
            if (p.length < 4) return null;
            try {
                Event e = new Event();
                e.t = Long.parseLong(p[0].trim());
                if (!p[1].equals("plug") && !p[1].equals("unplug")) return null;
                e.plug = p[1].equals("plug");
                e.where = p[2];
                e.soc = p[3].isEmpty() ? Float.NaN : Float.parseFloat(p[3]);
                return e;
            } catch (RuntimeException x) {
                return null;
            }
        }
    }

    public static List<Event> parse(String text) {
        List<Event> out = new ArrayList<Event>();
        if (text == null) return out;
        for (String l : text.split("\n")) {
            Event e = Event.parse(l.trim());
            if (e != null) out.add(e);
        }
        return out;
    }

    /** Monday 0 .. Sunday 6 */
    public static int day(Calendar c) {
        return (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;
    }

    /** the usual departure from a place: minute of the day per weekday (Mon 0 .. Sun 6), -1 where not known */
    public static final class Departures {
        public final int[] minute = new int[7];
        public final int[] seen = new int[7];   // departures used for that day (its own, or its group's)
        public int total;                       // departures from the place in the history

        Departures() { Arrays.fill(minute, -1); }

        public boolean any() {
            for (int m : minute) if (m >= 0) return true;
            return false;
        }
    }

    /** departures (unplugging after an overnight charge) from a place over the last 8 weeks */
    public static Departures departures(List<Event> events, String where, long now, TimeZone tz) {
        Departures d = new Departures();
        List<List<Integer>> byDay = new ArrayList<List<Integer>>();
        for (int i = 0; i < 7; i++) byDay.add(new ArrayList<Integer>());
        Event prev = null;
        Calendar c = Calendar.getInstance(tz);
        for (Event e : events) {
            if (!e.plug && prev != null && prev.plug && where.equals(e.where) && where.equals(prev.where)
                    && e.t - prev.t >= MIN_STAY_MS && now - e.t <= WINDOW_MS && e.t <= now) {
                c.setTimeInMillis(e.t);
                byDay.get(day(c)).add(c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE));
                d.total++;
            }
            prev = e;
        }
        List<Integer> weekdays = new ArrayList<Integer>(), weekend = new ArrayList<Integer>();
        for (int i = 0; i < 5; i++) weekdays.addAll(byDay.get(i));
        weekend.addAll(byDay.get(5)); weekend.addAll(byDay.get(6));
        for (int i = 0; i < 7; i++) {
            List<Integer> own = byDay.get(i), group = i < 5 ? weekdays : weekend;
            int m = usual(own, 3);
            int n = own.size();
            if (m < 0) { m = usual(group, 4); n = group.size(); }
            d.minute[i] = m;
            d.seen[i] = m < 0 ? own.size() : n;
        }
        return d;
    }

    /**
     * The usual time from a set of departures, on the early side (the first quarter) so the car
     * is ready on most days; -1 with fewer than min, or when they don't cluster: at least 60 %
     * (and min) of them within SPREAD_MIN of the median.
     */
    static int usual(List<Integer> times, int min) {
        if (times.size() < min) return -1;
        List<Integer> t = new ArrayList<Integer>(times);
        Collections.sort(t);
        int med = t.get(t.size() / 2);
        List<Integer> kept = new ArrayList<Integer>();
        for (int x : t) if (Math.abs(x - med) <= SPREAD_MIN) kept.add(x);
        if (kept.size() < min || kept.size() * 10 < t.size() * 6) return -1;
        return kept.get((kept.size() - 1) / 4);
    }

    /**
     * The next usual departure after now + 1 h and within the next 24 h (the car isn't held back
     * for a departure further off: a trip in between would find it short), or -1.
     */
    public static long next(Departures d, long now, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        for (int k = 0; k <= 1; k++) {
            c.setTimeInMillis(now);
            c.add(Calendar.DAY_OF_MONTH, k);
            int m = d.minute[day(c)];
            if (m < 0) continue;
            c.set(Calendar.HOUR_OF_DAY, m / 60);
            c.set(Calendar.MINUTE, m % 60);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            long t = c.getTimeInMillis();
            if (t > now + 3600000L && t <= now + 24 * 3600000L) return t;
        }
        return -1;
    }

    /**
     * a place's AC charging speed in kW from its sessions (median of the last 10 of an hour or more), NaN until 2.
     * From the level's rise and the pack size used now, not the kWh logged: those may be from another size,
     * and planning divides by this speed what it needs at the size now.
     */
    public static float rateKw(List<Sessions.Session> history, String where, float capKwh) {
        return rateKw(history, where, capKwh, false);
    }

    public static float rateKw(List<Sessions.Session> history, String where, float capKwh, boolean allowSingle) {
        List<Float> r = new ArrayList<Float>();
        for (int i = history.size() - 1; i >= 0 && r.size() < 10; i--) {
            Sessions.Session s = history.get(i);
            if (!"ac".equals(s.kind) || !where.equals(s.where) || s.estimated) continue;
            float h = (s.end - s.start) / 3600000f;
            if (h < 1 || s.kwh < 3) continue;
            float kw = (s.soc1 - s.soc0) / 100f * capKwh / h;
            if (kw > 0.5f && kw < 25) r.add(kw);
        }
        if (r.size() < (allowSingle ? 1 : 2)) return Float.NaN;
        Collections.sort(r);
        return r.get(r.size() / 2);
    }

    /** what a charger shows, times this, is about what reaches the battery (Wall: 84 and 87 % in owners' logs) */
    static final float INTO_BATTERY = 1 / Wall.USUAL;

    /**
     * The speed to plan with: the owner's own figure (what the charger or the car shows while charging, NaN: none), less the
     * losses. Never much faster than what was really seen there, so a number typed too high can't leave the car short; and
     * not slower than that either, unless the owner's figure itself is lower (a slower charger now).
     */
    public static float planKw(float own, float learned) {
        if (Float.isNaN(own)) return learned;
        float kw = own * INTO_BATTERY;
        if (Float.isNaN(learned)) return kw;
        return Math.min(learned <= own ? Math.max(kw, learned) : kw, learned * 1.15f);
    }

    /** a speed the owner typed, 1-22 kW; NaN (go by what's learned) for nothing or anything else */
    public static float typedKw(String t) {
        try {
            float v = Float.parseFloat(t.toLowerCase(Locale.US).replace("kw", "").replace(',', '.').trim());
            return v >= 1 && v <= 22 ? v : Float.NaN;
        } catch (RuntimeException e) {
            return Float.NaN;
        }
    }

    /**
     * How much an outing usually uses, in % of the battery: the level at unplugging minus the
     * level at the next plug-in, within a day (median of the last 30); NaN until 5.
     */
    public static float outingUse(List<Event> events, long now) {
        List<Float> u = new ArrayList<Float>();
        Event prev = null;
        for (Event e : events) {
            if (e.plug && prev != null && !prev.plug && e.t - prev.t <= 24 * 3600000L && now - e.t <= WINDOW_MS
                    && !Float.isNaN(e.soc) && !Float.isNaN(prev.soc) && prev.soc - e.soc >= 0) {
                u.add(prev.soc - e.soc);
            }
            prev = e;
        }
        if (u.size() < 5) return Float.NaN;
        List<Float> last = u.subList(Math.max(0, u.size() - 30), u.size());
        List<Float> t = new ArrayList<Float>(last);
        Collections.sort(t);
        return t.get(t.size() / 2);
    }

    /** a day out is followed until the car is back at the place, at most this long */
    static final long DAY_OUT_MS = 36 * 3600000L;

    /**
     * How much a day out from a place usually takes, in % of the battery, per weekday of leaving
     * (Mon 0 .. Sun 6), from its departures (as departures() counts them): the level at unplugging minus the lowest level the car was plugged
     * in at before it was back (charging elsewhere on the way counts only as far as it got low).
     * The busier side is taken (the upper quarter), so most days fit. A day uses its own days out
     * from 3, else its group's (weekdays or weekend) from 4, else all of them from 5; NaN before.
     */
    public static float[] dayNeed(List<Event> events, String where, long now, TimeZone tz) {
        List<List<Float>> by = new ArrayList<List<Float>>();
        for (int i = 0; i < 7; i++) by.add(new ArrayList<Float>());
        Calendar c = Calendar.getInstance(tz);
        for (int i = 0; i < events.size(); i++) {
            Event e = events.get(i);
            if (e.plug || !where.equals(e.where) || Float.isNaN(e.soc) || e.t > now || now - e.t > WINDOW_MS) continue;
            // only departures: unplugging after an overnight stay there (not a top-up or a re-plug)
            Event before = i > 0 ? events.get(i - 1) : null;
            if (before == null || !before.plug || !where.equals(before.where) || e.t - before.t < MIN_STAY_MS) continue;
            float low = Float.NaN;
            boolean back = false;
            for (int j = i + 1; j < events.size(); j++) {
                Event f = events.get(j);
                if (f.t - e.t > DAY_OUT_MS) break;
                if (!f.plug || Float.isNaN(f.soc)) continue;
                low = Float.isNaN(low) ? f.soc : Math.min(low, f.soc);
                if (where.equals(f.where)) { back = true; break; }
            }
            if (!back) continue;
            c.setTimeInMillis(e.t);
            by.get(day(c)).add(Math.max(0, e.soc - low));
        }
        List<Float> weekdays = new ArrayList<Float>(), weekend = new ArrayList<Float>(), all = new ArrayList<Float>();
        for (int i = 0; i < 5; i++) weekdays.addAll(by.get(i));
        weekend.addAll(by.get(5)); weekend.addAll(by.get(6));
        all.addAll(weekdays); all.addAll(weekend);
        float[] out = new float[7];
        for (int i = 0; i < 7; i++) {
            float v = busy(by.get(i), 3);
            if (Float.isNaN(v)) v = busy(i < 5 ? weekdays : weekend, 4);
            if (Float.isNaN(v)) v = busy(all, 5);
            out[i] = v;
        }
        return out;
    }

    /** the upper quarter of a set (NaN with fewer than min) */
    static float busy(List<Float> v, int min) {
        if (v.size() < min) return Float.NaN;
        List<Float> t = new ArrayList<Float>(v);
        Collections.sort(t);
        return t.get((int) Math.ceil(t.size() * 0.75) - 1);
    }

    /** "7:40 AM", "7:05 PM", as the app shows times (Format.clock) */
    public static String clock(int minute) {
        int h = minute / 60 % 24, m = minute % 60;
        return (h % 12 == 0 ? 12 : h % 12) + ":" + (m < 10 ? "0" : "") + m + (h < 12 ? " AM" : " PM");
    }

    /** the usual departures in words: "weekdays 7:40, Sat 9:30" ("" when none) */
    public static String describe(Departures d) {
        StringBuilder b = new StringBuilder();
        boolean every = d.minute[0] >= 0;
        for (int i = 1; i < 7; i++) every &= d.minute[i] == d.minute[0];
        if (every) return "every day " + clock(d.minute[0]);
        boolean weekdays = d.minute[0] >= 0;
        for (int i = 1; i < 5; i++) weekdays &= d.minute[i] == d.minute[0];
        int from = 0;
        if (weekdays) { b.append("weekdays ").append(clock(d.minute[0])); from = 5; }
        if (d.minute[5] >= 0 && d.minute[5] == d.minute[6]) {
            if (!weekdays) for (int i = 0; i < 5; i++) if (d.minute[i] >= 0) b.append(b.length() > 0 ? ", " : "").append(ChargePlan.DAYS[i]).append(' ').append(clock(d.minute[i]));
            b.append(b.length() > 0 ? ", " : "").append("weekends ").append(clock(d.minute[5]));
            return b.toString();
        }
        for (int i = from; i < 7; i++) {
            if (d.minute[i] < 0) continue;
            b.append(b.length() > 0 ? ", " : "").append(ChargePlan.DAYS[i]).append(' ').append(clock(d.minute[i]));
        }
        return b.toString();
    }
}
