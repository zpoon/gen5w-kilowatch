package com.nemesis.kilowatch.core;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Smart charging's plan for one night: when the car should start so the charge ends a little
 * before the usual departure, instead of sitting full for hours (Habits learns the departure
 * and the place's charging speed).
 *
 * It's carried out by the car's own off-peak schedule (setEconomicChargeTime, mode "charge only
 * during off-peak"): the window starts at the computed time and ends 2 h after the departure, on
 * weekdays and weekends alike, so the car waits by itself while the head unit sleeps. SmartCharge
 * puts the car's own schedule back when the car is unplugged or leaves.
 *
 * With the owner's own off-peak schedule on, the plan only ever starts later inside it: it never
 * moves charging outside the owner's window (cheaper hours), and leaves the schedule alone when
 * even the window's own start is too late to finish.
 */
public final class JustInTime {
    private JustInTime() { }

    /** not worth holding the car back for less than this */
    static final long MIN_WAIT_MS = 30 * 60000L;
    /** the window ends this long after the departure, so a late departure still finds it full */
    static final long AFTER_MS = 2 * 3600000L;

    public static final class Plan {
        public long start, end, departure, ready;   // times; ready = when the charge should end
        public float kwh, hours;
        public int startMin, endMin;                // the window as the car takes it: minutes of the day, 10-minute steps
        public int mode = ChargePlan.MODE_ONLY;
    }

    /** why there's no plan, for the Smart charging section ("" when there is one) */
    public static String why = "";

    /**
     * @param ownerWindow the owner's off-peak window as minutes of the day { start, end } when the
     *                    owner's off-peak schedule is on (null when off): the plan stays inside it
     * @param ownerOnly   that schedule is "charge only during off-peak" (its end is kept)
     */
    public static Plan plan(long now, float soc, int limit, float capKwh, float rateKw, long departure, int bufferMin,
                            int[] ownerWindow, boolean ownerOnly, TimeZone tz) {
        why = "";
        if (departure <= now) { why = "no usual departure in the next day"; return null; }
        if (Float.isNaN(soc) || limit <= 0) { why = "the level or the limit isn't read yet"; return null; }
        if (Float.isNaN(rateKw) || rateKw <= 0) { why = "this place's charging speed isn't learned yet"; return null; }
        float kwh = Math.max(0, limit - soc) / 100f * capKwh;
        if (kwh < 1) { why = "already at the limit"; return null; }
        float hours = kwh / rateKw;
        long ready = departure - bufferMin * 60000L;
        long end = ceil10(departure + AFTER_MS, tz);
        long oStart = -1;
        if (ownerWindow != null && ownerWindow[0] >= 0 && ownerWindow[1] >= 0) {
            oStart = occurrence(ownerWindow[0], now, departure, tz);   // the window's start before this departure
            // The floor can be reached after the owner's overnight window opened.
            if (oStart < 0 && Tonight.inside(ownerWindow, minuteOfDay(now, tz))) oStart = now;
            if (oStart < 0) { why = "your off-peak hours don't start before you leave"; return null; }
            // done by the end of the owner's hours: with "only during off-peak" the car stops there, and with "prioritize"
            // it would go on at a dearer rate (until 0.2.3 it was planned that way)
            long oEnd = occurrence(ownerWindow[1], oStart, oStart + 24 * 3600000L, tz);
            if (oEnd > 0) {
                if (ownerOnly) end = oEnd;
                if (oEnd < ready) ready = oEnd;
            }
        }
        // Match Tonight's duration. Pick the closest slot, leaving at least five
        // minutes before departure and never crossing an owner's hard cutoff.
        long duration = (long) (hours * 3600000L);
        long ideal = ready - duration;
        long start = floor10(ideal, tz);
        long later = ceil10(ideal, tz);
        if (later - ideal < ideal - start && later + duration <= Math.min(end, departure - 5 * 60000L))
            start = later;
        if (oStart >= 0 && start < oStart) { why = "your off-peak hours already start as late as they can"; return null; }
        if (start - now < MIN_WAIT_MS) { why = "it needs to start charging now to be ready"; return null; }
        // Both windows repeat daily. A departure almost 24 hours out can
        // otherwise put "now" inside the tail of yesterday's copy, so the
        // car keeps charging even after accepting the delayed start.
        Calendar previous = Calendar.getInstance(tz);
        previous.setTimeInMillis(end);
        previous.add(Calendar.DATE, -1);
        if (previous.getTimeInMillis() > now) {
            previous.setTimeInMillis(floor10(now, tz));
            previous.add(Calendar.DATE, 1);
            end = previous.getTimeInMillis();
            if (end < start + duration) { why = "no separate charging window fits"; return null; }
        }
        Plan p = new Plan();
        p.start = start; p.end = end; p.departure = departure; p.ready = ready; p.kwh = kwh; p.hours = hours;
        p.startMin = minuteOfDay(start, tz);
        p.endMin = minuteOfDay(end, tz);
        return p;
    }

    /** the last time minute-of-day m occurs after from and no later than to; -1 if none */
    static long occurrence(int m, long from, long to, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        long best = -1;
        for (int k = -1; k <= 2; k++) {
            c.setTimeInMillis(from);
            c.add(Calendar.DAY_OF_MONTH, k);
            c.set(Calendar.HOUR_OF_DAY, m / 60); c.set(Calendar.MINUTE, m % 60);
            c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
            long t = c.getTimeInMillis();
            if (t > from && t <= to) best = t;
        }
        return best;
    }

    static int minuteOfDay(long t, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(t);
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    /** down to a 10-minute step (the car's schedule takes 10-minute steps) */
    static long floor10(long t, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(t);
        c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        c.set(Calendar.MINUTE, c.get(Calendar.MINUTE) / 10 * 10);
        return c.getTimeInMillis();
    }

    static long ceil10(long t, TimeZone tz) {
        long f = floor10(t, tz);
        return f == t ? t : f + 10 * 60000L;
    }

    /**
     * Just enough for tomorrow: the AC limit for a day out that usually takes need % plus extra %,
     * in 5 % steps, at least 50 % (the lowest the car takes); -1 when that isn't below the owner's
     * limit, or nothing is known yet (the limit stays).
     */
    public static int enough(float need, int extra, int limit) {
        if (Float.isNaN(need) || limit <= 0) return -1;
        int t = (int) Math.ceil((need + extra) / 5f) * 5;
        t = Math.max(50, t);
        return t < limit ? t : -1;
    }
}
