package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * A place's time-of-use cost: up to MAX windows of hours on chosen days, each with its own rate
 * (e.g. free 9 AM to 5 PM from solar), the place's rate the rest of the time. A window may cross
 * midnight (11 PM to 7 AM). Days are Monday..Sunday, the day the window starts on. This object is
 * the first window and holds the others (more); where two overlap, the first one counts.
 *
 * Sessions price every bit of energy by the time it went in (Sessions), so a charge from the
 * afternoon into the evening is split between the two rates. Plain Java; local time.
 */
public final class TimeOfUse {
    /** windows a place can have, this one included (#54: a plan with a usual rate and four others) */
    public static final int MAX = 6;

    public boolean on;                                  // the first window's: all of them on or off
    public final List<TimeOfUse> more = new ArrayList<TimeOfUse>();   // the other windows, empty in those
    public int start = 9 * 60, end = 17 * 60;          // minutes of the day, 30-minute steps
    public boolean[] days = { true, true, true, true, true, true, true };   // Mon..Sun
    public float rate = 0f;                             // $/kWh inside the window (0: free)

    public TimeOfUse copy() {
        TimeOfUse t = new TimeOfUse();
        t.on = on; t.start = start; t.end = end; t.days = days.clone(); t.rate = rate;
        for (TimeOfUse w : more) t.more.add(w.copy());
        return t;
    }

    /** all the windows, this one first */
    public List<TimeOfUse> windows() {
        List<TimeOfUse> l = new ArrayList<TimeOfUse>();
        l.add(this);
        l.addAll(more);
        return l;
    }

    /** another window: from where the last one ends, three hours, same days and rate; null when there are MAX */
    public TimeOfUse add() {
        if (more.size() >= MAX - 1) return null;
        TimeOfUse last = more.isEmpty() ? this : more.get(more.size() - 1);
        TimeOfUse w = new TimeOfUse();
        w.on = true; w.start = last.end; w.end = clampMin(last.end + 180); w.days = last.days.clone(); w.rate = last.rate;
        more.add(w);
        return w;
    }

    /** without window i (0: this one); the last one left stays */
    public void remove(int i) {
        if (more.isEmpty() || i < 0 || i > more.size()) return;
        if (i > 0) { more.remove(i - 1); return; }
        TimeOfUse w = more.remove(0);
        start = w.start; end = w.end; days = w.days; rate = w.rate;
    }

    /** the window a time (ms) falls in, null when none does (or it's off) */
    public TimeOfUse at(long time) {
        if (!on) return null;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(time);
        return at(c);
    }

    private TimeOfUse at(Calendar c) {
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE), d = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;   // Monday 0 .. Sunday 6
        if (covers(d, m)) return this;
        for (int i = 0; i < more.size(); i++) if (more.get(i).covers(d, m)) return more.get(i);
        return null;
    }

    private boolean covers(int d, int m) {
        if (start == end) return days[d];   // same start and end: the whole day
        if (start < end) return m >= start && m < end && days[d];
        // crosses midnight: before midnight it's the window of that day, after it the window of the day before
        return m >= start ? days[d] : m < end && days[(d + 6) % 7];
    }

    /** whether the time (ms) falls inside a window */
    public boolean inside(long time) { return at(time) != null; }

    /** the rate at a time: the window's inside one, else the base rate */
    public float rateAt(long time, float base) {
        TimeOfUse w = at(time);
        return w == null ? base : w.rate;
    }

    /** the share (0..1) of [t0, t1] inside the windows, minute by minute (capped at 31 days) */
    public float share(long t0, long t1) { return shares(t0, t1)[0]; }

    /** of [t0, t1]: the share inside the windows, the mean rate there, the share in free ones, and 1 when they had different rates */
    public float[] shares(long t0, long t1) {
        if (!on || t1 <= t0) return new float[] { 0, rate, 0, 0 };
        long n = 0, in = 0, free = 0;
        double sum = 0;
        float first = Float.NaN;
        boolean mixed = false;
        long stop = Math.min(t1, t0 + 31L * 24 * 3600 * 1000);
        Calendar c = Calendar.getInstance();
        for (long t = t0; t < stop; t += 60000, n++) {
            c.setTimeInMillis(t);
            TimeOfUse w = at(c);
            if (w == null) continue;
            in++; sum += w.rate;
            if (w.rate <= 0) free++;
            if (Float.isNaN(first)) first = w.rate; else if (w.rate != first) mixed = true;
        }
        return new float[] { in / (float) n, in == 0 ? rate : mixed ? (float) (sum / in) : first, free / (float) n, mixed ? 1 : 0 };
    }

    /** only the windows cheaper than the usual rate (all when it isn't known), null when there are none */
    public TimeOfUse cheaper(float base) {
        if (!on) return null;
        TimeOfUse r = null;
        for (TimeOfUse w : windows()) {
            if (w.rate > 0 && !Float.isNaN(base) && w.rate >= base) continue;
            TimeOfUse k = w.one();
            if (r == null) r = k; else r.more.add(k);
        }
        return r;
    }

    /** this window alone, on */
    private TimeOfUse one() {
        TimeOfUse t = new TimeOfUse();
        t.on = true; t.start = start; t.end = end; t.days = days.clone(); t.rate = rate;
        return t;
    }

    /**
     * A price per kWh as typed, in dollars; NaN when it isn't one. The head unit's number keys can
     * lack a decimal point, so 2 and up is cents: "14" is $0.14 (nobody pays $2 a kWh).
     */
    public static float typedRate(String v) {
        try {
            float r = Float.parseFloat(v.trim().replace(',', '.'));
            if (r >= 2) r = Math.round(r * 1000) / 100000f;
            return r >= 0 && r < 2 ? r : Float.NaN;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    /** "$0.14/kWh"; a third decimal only when there is one */
    public static String rateText(float r) {
        return r <= 0 ? "free" : String.format(Locale.US, Math.round(r * 1000) % 10 == 0 ? "$%.2f/kWh" : "$%.3f/kWh", r);
    }

    /** "free 9 AM–5 PM", "$0.08/kWh 11 PM–7 AM weekends" */
    public String text() {
        return rateText(rate) + " " + clock(start) + "–" + clock(end) + days();
    }

    /** "9 AM–5 PM", "4:30–9 PM", "All day" */
    public String hours() {
        if (start == end) return "All day";
        String a = clock(start);
        return (start < end && start / 720 == end / 720 ? a.substring(0, a.length() - 3) : a) + "–" + clock(end);
    }

    /** "" every day, " weekdays", " weekends", " Mon Wed Fri" */
    public String days() {
        int n = 0;
        for (boolean d : days) if (d) n++;
        if (n == 7) return "";
        if (n == 5 && !days[5] && !days[6]) return " weekdays";
        if (n == 2 && days[5] && days[6]) return " weekends";
        StringBuilder b = new StringBuilder();
        String[] names = { "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun" };
        for (int i = 0; i < 7; i++) if (days[i]) b.append(' ').append(names[i]);
        return b.length() == 0 ? " no days" : b.toString();
    }

    static String clock(int m) {
        int h = m / 60 % 24, mm = m % 60;
        return (h % 12 == 0 ? 12 : h % 12) + (mm == 0 ? "" : ":" + (mm < 10 ? "0" : "") + mm) + (h < 12 ? " AM" : " PM");
    }

    /** one field of a saved place: on,start,end,days bits,rate; the other windows after it, each behind a ";" */
    public String encode() {
        StringBuilder b = new StringBuilder(line());
        for (TimeOfUse w : more) b.append(';').append(w.line());
        return b.toString();
    }

    private String line() {
        int b = 0;
        for (int i = 0; i < 7; i++) if (days[i]) b |= 1 << i;
        return (on ? 1 : 0) + "," + start + "," + end + "," + b + "," + rate;
    }

    public static TimeOfUse decode(String s) {
        if (s == null || s.isEmpty()) return new TimeOfUse();
        String[] w = s.split(";");
        TimeOfUse t = w.length == 0 ? null : window(w[0]);
        if (t == null) return new TimeOfUse();
        for (int i = 1; i < w.length && t.more.size() < MAX - 1; i++) {
            TimeOfUse x = window(w[i]);
            if (x != null) t.more.add(x);   // a damaged one is left out
        }
        return t;
    }

    private static TimeOfUse window(String s) {
        TimeOfUse t = new TimeOfUse();
        String[] p = s.split(",");
        if (p.length < 5) return null;
        try {
            t.on = "1".equals(p[0]);
            t.start = clampMin(Integer.parseInt(p[1]));
            t.end = clampMin(Integer.parseInt(p[2]));
            int b = Integer.parseInt(p[3]);
            for (int i = 0; i < 7; i++) t.days[i] = (b >> i & 1) == 1;
            float r = Float.parseFloat(p[4]);
            t.rate = r >= 0 && r < 100 ? r : 0;
        } catch (NumberFormatException e) {
            return null;
        }
        return t;
    }

    private static int clampMin(int m) { return ((m % 1440) + 1440) % 1440; }
}
