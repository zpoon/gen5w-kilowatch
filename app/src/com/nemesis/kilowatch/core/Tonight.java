package com.nemesis.kilowatch.core;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Tonight's Smart charging plan as a picture (Settings > Smart charging and the Charging page's
 * "Tonight" sheet): what the car would have done on its own, next to what Smart charging set.
 *
 * Both are estimates from the place's learned charging speed (kw; a default when not learned,
 * marked as a guess): on its own the car charges from plug-in, or from the start of its own
 * off-peak hours when those are on, to the owner's limit, then sits there until the departure;
 * with Smart charging it charges to target (the limit "Just enough" set, else the owner's) from
 * the start "Ready just in time" set (else as on its own), and warms the car before leaving when
 * that part is on. Kept as one line in the settings for the sheet, until everything goes back.
 */
public final class Tonight {
    public String where = "";
    public long at, departure = -1;
    public float soc, kw;
    public boolean kwGuess;
    public int limit, target;              // the owner's AC limit; the one Smart charging charges to
    public long usualStart = -1, usualEnd = -1;
    public long start = -1, end = -1;      // -1: no charge needed tonight
    public boolean jit, warm, defrost;
    public int warmTemp = -1;              // ChargePlan coding; -1: the car's own

    /** a default AC speed for the picture when the place's isn't learned yet (a 32 A wall box) */
    public static final float DEFAULT_KW = 7.2f;

    public static Tonight build(String where, long at, float soc, int limit, int target, float capKwh, float kw,
                                long departure, int[] ownerWin, JustInTime.Plan plan, TimeZone tz) {
        Tonight t = new Tonight();
        t.where = where == null ? "" : where;
        t.at = at; t.soc = soc; t.limit = limit; t.target = target; t.departure = departure;
        t.kwGuess = Float.isNaN(kw) || kw <= 0;
        t.kw = t.kwGuess ? DEFAULT_KW : kw;
        // on its own: from plug-in, or from the start of the owner's off-peak hours
        t.usualStart = at;
        if (ownerWin != null && !inside(ownerWin, JustInTime.minuteOfDay(at, tz))) {
            long s = JustInTime.occurrence(ownerWin[0], at, at + 24 * 3600000L, tz);
            if (s > 0) t.usualStart = s;
        }
        t.usualEnd = t.usualStart + ms(soc, limit, capKwh, t.kw);
        // Smart charging
        if (target > soc + 0.5f) {
            t.jit = plan != null;
            t.start = plan != null ? plan.start : t.usualStart;
            t.end = t.start + ms(soc, target, capKwh, t.kw);
        }
        return t;
    }

    /** the owner's window [start, end) holds this minute of the day (a window can run past midnight) */
    static boolean inside(int[] w, int m) {
        return w[0] < w[1] ? m >= w[0] && m < w[1] : m >= w[0] || m < w[1];
    }

    private static long ms(float from, int to, float capKwh, float kw) {
        float pct = Math.max(0, to - from);
        return (long) (pct / 100f * capKwh / kw * 3600000L);
    }

    /** how long the battery sits at the end level before leaving: {on its own, with Smart charging} in ms */
    public long[] waitingFull() {
        long u = departure > 0 && usualEnd > 0 ? Math.max(0, departure - usualEnd) : 0;
        long s = departure > 0 && end > 0 ? Math.max(0, departure - end) : 0;
        return new long[] { u, s };
    }

    public String encode() {
        return String.format(Locale.US, "%d,%d,%.1f,%.2f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%s",
            at, departure, soc, kw, kwGuess ? 1 : 0, limit, target, usualStart, usualEnd, start, end,
            jit ? 1 : 0, warm ? 1 : 0, defrost ? 1 : 0, warmTemp, 0, where.replace(',', ' '));
    }

    public static Tonight decode(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            String[] p = s.split(",", 17);
            Tonight t = new Tonight();
            t.at = Long.parseLong(p[0]); t.departure = Long.parseLong(p[1]);
            t.soc = Float.parseFloat(p[2]); t.kw = Float.parseFloat(p[3]); t.kwGuess = p[4].equals("1");
            t.limit = Integer.parseInt(p[5]); t.target = Integer.parseInt(p[6]);
            t.usualStart = Long.parseLong(p[7]); t.usualEnd = Long.parseLong(p[8]);
            t.start = Long.parseLong(p[9]); t.end = Long.parseLong(p[10]);
            t.jit = p[11].equals("1"); t.warm = p[12].equals("1"); t.defrost = p[13].equals("1");
            t.warmTemp = Integer.parseInt(p[14]);
            t.where = p[16];
            return t;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** "8 h 10 min", "35 min" */
    public static String span(long ms) {
        long m = Math.round(ms / 60000.0);
        if (m < 60) return m + " min";
        return m / 60 + " h" + (m % 60 == 0 ? "" : " " + m % 60 + " min");
    }

    /** the hour marks between two times: each whole hour, every step hours */
    public static long firstHour(long t, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(t);
        c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() < t) c.add(Calendar.HOUR_OF_DAY, 1);
        return c.getTimeInMillis();
    }
}
