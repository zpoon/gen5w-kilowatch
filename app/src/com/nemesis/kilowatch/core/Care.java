package com.nemesis.kilowatch.core;

import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/**
 * Battery care score (History): per month, how long the car sat plugged in above a level (90 % unless the
 * owner picks another; worked out again from the logs each time, so a change covers past months), and
 * its average level while plugged in. A high level kept for hours is what ages a battery most
 * while parked; Smart charging is meant to bring both down.
 *
 * From trips.csv (each plug-in and unplug with its level) and the sessions in between: a stay is
 * waiting at the plug-in level until its charging started, charging (taken as a steady rise from
 * the session's first level to its last), then resting at the unplug level. Counted from when
 * Kilowatch began noting plug-ins; time unplugged isn't seen, so it isn't counted.
 */
public final class Care {
    private Care() { }

    public static final int HIGH = 90;
    /** the levels to choose from */
    public static final int[] LEVELS = { 80, 85, 90 };
    public static int next(int level) { return level == 90 ? 80 : level == 80 ? 85 : 90; }
    /** a stay longer than this is left out (a log with a missing unplug) */
    static final long MAX_STAY_MS = 14L * 24 * 3600000;

    /** {hours above high, hours plugged in, level x hours} per month from firstMonth (year x 12 + month) */
    public static float[][] monthly(List<Habits.Event> ev, List<Sessions.Session> h, int firstMonth, int n, TimeZone tz, float high) {
        float[][] m = new float[n][3];
        Calendar k = Calendar.getInstance(tz);
        for (int i = 0; i + 1 < ev.size(); i++) {
            Habits.Event in = ev.get(i), out = ev.get(i + 1);
            if (!in.plug || out.plug || Float.isNaN(in.soc) || Float.isNaN(out.soc)) continue;
            long stay = out.t - in.t;
            if (stay <= 0 || stay > MAX_STAY_MS) continue;
            k.setTimeInMillis(out.t);
            int idx = k.get(Calendar.YEAR) * 12 + k.get(Calendar.MONTH) - firstMonth;
            if (idx < 0 || idx >= n) continue;
            // the charging in this stay: first start to last end, first level to last
            long cs = -1, ce = -1;
            float s0 = Float.NaN, s1 = Float.NaN;
            for (Sessions.Session s : h) {
                if (s.start < in.t - 600000 || s.start > out.t) continue;
                if (cs < 0 || s.start < cs) { cs = Math.max(s.start, in.t); s0 = s.soc0; }
                if (s.end > ce) { ce = Math.min(s.end, out.t); s1 = s.soc1; }
            }
            float[] a = m[idx];
            if (cs < 0 || ce <= cs || Float.isNaN(s0) || Float.isNaN(s1)) {
                add(a, stay, out.soc, high);   // no charge seen: it sat at about the level it left with
                continue;
            }
            add(a, cs - in.t, in.soc, high);
            long ch = ce - cs;
            a[1] += ch / 3600000f;
            a[2] += ch / 3600000f * (s0 + s1) / 2;
            if (s1 > high && s1 > s0) a[0] += ch / 3600000f * (s1 - Math.max(s0, high)) / (s1 - s0);
            add(a, out.t - ce, out.soc, high);
        }
        return m;
    }

    private static void add(float[] a, long ms, float level, float high) {
        if (ms <= 0) return;
        float hrs = ms / 3600000f;
        a[1] += hrs;
        a[2] += hrs * level;
        if (level > high) a[0] += hrs;
    }

    /** the average level while plugged in, NaN with no time */
    public static float average(float[] month) {
        return month[1] > 0 ? month[2] / month[1] : Float.NaN;
    }
}
