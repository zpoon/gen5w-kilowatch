package com.nemesis.kilowatch.core;

import java.util.Calendar;
import java.util.Locale;

/**
 * A place's time-of-use cost: one window of hours on chosen days with its own rate (e.g. free
 * 9 AM to 5 PM from solar), the place's rate the rest of the time. The window may cross
 * midnight (11 PM to 7 AM). Days are Monday..Sunday, the day the window starts on.
 *
 * Sessions price every bit of energy by the time it went in (Sessions), so a charge from the
 * afternoon into the evening is split between the two rates. Plain Java; local time.
 */
public final class TimeOfUse {
    public boolean on;
    public int start = 9 * 60, end = 17 * 60;          // minutes of the day, 30-minute steps
    public boolean[] days = { true, true, true, true, true, true, true };   // Mon..Sun
    public float rate = 0f;                             // $/kWh inside the window (0: free)

    public TimeOfUse copy() {
        TimeOfUse t = new TimeOfUse();
        t.on = on; t.start = start; t.end = end; t.days = days.clone(); t.rate = rate;
        return t;
    }

    /** whether the time (ms) falls inside the window */
    public boolean inside(long time) {
        if (!on) return false;
        if (start == end) return day(time, 0);   // same start and end: the whole day
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(time);
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        if (start < end) return m >= start && m < end && day(time, 0);
        // crosses midnight: before midnight it's the window of that day, after it the window of the day before
        if (m >= start) return day(time, 0);
        if (m < end) return day(time, -1);
        return false;
    }

    private boolean day(long time, int shift) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(time);
        if (shift != 0) c.add(Calendar.DAY_OF_MONTH, shift);
        int d = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;   // Monday 0 .. Sunday 6
        return days[d];
    }

    /** the rate at a time: the window's inside it, else the base rate */
    public float rateAt(long time, float base) {
        return inside(time) ? rate : base;
    }

    /** the share (0..1) of [t0, t1] inside the window, minute by minute (capped at 31 days) */
    public float share(long t0, long t1) {
        if (!on || t1 <= t0) return 0;
        long step = 60000, n = 0, in = 0;
        long stop = Math.min(t1, t0 + 31L * 24 * 3600 * 1000);
        for (long t = t0; t < stop; t += step, n++) if (inside(t)) in++;
        return n == 0 ? 0 : in / (float) n;
    }

    /** "free 9 AM–5 PM", "$0.08/kWh 11 PM–7 AM weekends" */
    public String text() {
        String r = rate <= 0 ? "free" : String.format(Locale.US, "$%.2f/kWh", rate);
        return r + " " + clock(start) + "–" + clock(end) + days();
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

    /** one field of a saved place: on,start,end,days bits,rate */
    public String encode() {
        int b = 0;
        for (int i = 0; i < 7; i++) if (days[i]) b |= 1 << i;
        return (on ? 1 : 0) + "," + start + "," + end + "," + b + "," + rate;
    }

    public static TimeOfUse decode(String s) {
        TimeOfUse t = new TimeOfUse();
        if (s == null || s.isEmpty()) return t;
        String[] p = s.split(",");
        if (p.length < 5) return t;
        try {
            t.on = "1".equals(p[0]);
            t.start = clampMin(Integer.parseInt(p[1]));
            t.end = clampMin(Integer.parseInt(p[2]));
            int b = Integer.parseInt(p[3]);
            for (int i = 0; i < 7; i++) t.days[i] = (b >> i & 1) == 1;
            float r = Float.parseFloat(p[4]);
            t.rate = r >= 0 && r < 100 ? r : 0;
        } catch (NumberFormatException e) {
            return new TimeOfUse();
        }
        return t;
    }

    private static int clampMin(int m) { return ((m % 1440) + 1440) % 1440; }
}
