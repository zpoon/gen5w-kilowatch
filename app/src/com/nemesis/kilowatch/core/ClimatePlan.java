package com.nemesis.kilowatch.core;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Timed climate: when the cabin climate starts by itself, plugged in or not, and when the head
 * unit has to be awake for it. Plain Java; ClimateTimer does the car side.
 *
 * One time of day, on chosen days, or once when no day is chosen. The head unit is woken LEAD
 * minutes before by the power controller's own timer (hours and minutes from now, at most
 * WAKE_MAX: the car's update app caps it at 15 hours). A start further off than that takes more
 * than one wake: each one sets the next.
 */
public final class ClimatePlan {
    public static final int WAKE_MAX = 15 * 60;       // minutes
    public static final int LEAD = 3;                 // minutes awake before the start
    public static final long LATE = 20 * 60000L;      // a start missed by more than this is skipped
    public static final int IDLE_RUNS = 3;            // runs without a drive in between, then it pauses
    public static final int MIN_SOC = 20;             // % needed to start, and to go on
    public static final int[] RUNS = { 10, 20, 30 };  // minutes
    /** 62-82 °F, 17-27 °C: what both of the car's temperature tables take (and the phone app offers) */
    public static final int TEMP_MIN = 6, TEMP_MAX = 26, TEMP_DEFAULT = 16;

    public boolean on;
    public int minutes = 7 * 60 + 30;                 // minute of the day
    public final boolean[] days = new boolean[7];     // Mon..Sun; none: once
    public int temp = TEMP_DEFAULT;                   // as ChargePlan.temp codes it
    public boolean defrost;
    public int run = 10;                              // minutes

    /** set by the timer: the start last dealt with (run or skipped), and runs since the last drive */
    public long done;
    public int idleRuns;

    public boolean once() {
        for (boolean d : days) if (d) return false;
        return true;
    }

    public boolean paused() { return idleRuns >= IDLE_RUNS; }

    public static int clampTemp(int t) { return t < TEMP_MIN ? TEMP_MIN : t > TEMP_MAX ? TEMP_MAX : t; }

    /** this plan's start on the day d days from the day of t0 */
    private long at(long t0, int d, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(t0);
        c.add(Calendar.DAY_OF_MONTH, d);
        c.set(Calendar.HOUR_OF_DAY, minutes / 60);
        c.set(Calendar.MINUTE, minutes % 60);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private boolean day(long t, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz);
        c.setTimeInMillis(t);
        return days[(c.get(Calendar.DAY_OF_WEEK) + 5) % 7];
    }

    /** the next start still to do, including one due now (up to LATE ago); 0 when there is none */
    public long next(long now, TimeZone tz) {
        if (!on || paused()) return 0;
        if (once()) {   // the first one after it was set, and only that one
            long from = done > 0 ? done : now, t = at(from, 0, tz);
            if (t <= from) t = at(from, 1, tz);
            return t + LATE > now ? t : 0;
        }
        for (int d = -1; d <= 8; d++) {   // from yesterday: an 11:55 PM start can still be due after midnight
            long t = at(now, d, tz);
            if (t + LATE > now && t > done && day(t, tz)) return t;
        }
        return 0;
    }

    /** the latest start that came and went (more than LATE ago) without being dealt with; 0: none */
    public long missed(long now, TimeZone tz) {
        if (!on || paused() || done <= 0) return 0;
        if (once()) {
            long t = at(done, 0, tz);
            if (t <= done) t = at(done, 1, tz);
            return t + LATE <= now ? t : 0;
        }
        for (int d = 0; d >= -8; d--) {
            long t = at(now, d, tz);
            if (t <= done) return 0;
            if (t + LATE <= now && day(t, tz)) return t;
        }
        return 0;
    }

    /** the start to run now, or 0 */
    public long due(long now, TimeZone tz) {
        long t = next(now, tz);
        return t > 0 && t <= now ? t : 0;
    }

    /** true just before a start: stay awake for it */
    public boolean soon(long now, TimeZone tz) {
        long t = next(now, tz);
        return t > now && t - now <= (LEAD + 2) * 60000L;
    }

    /** minutes from now to the wake for the next start (WAKE_MAX: an earlier wake that sets the next); 0: none needed */
    public int wakeIn(long now, TimeZone tz) {
        long t = next(now, tz);
        if (t <= now) return 0;
        long m = (t - now) / 60000L - LEAD;
        return m <= 0 ? 0 : (int) Math.min(m, WAKE_MAX);
    }

    /** the owner changed the plan: a start already past today isn't caught up, and a pause ends */
    public void changed(long now) {
        done = now;
        idleRuns = 0;
    }

    /** the start at t was run (or skipped for a reason); one without days is over with it */
    public void finished(long t, boolean ran) {
        done = Math.max(done, t);
        if (ran) idleRuns++;
        if (once()) on = false;
    }

    // ---- kept as one line in the settings

    public String encode() {
        StringBuilder b = new StringBuilder();
        for (boolean d : days) b.append(d ? '1' : '0');
        return (on ? 1 : 0) + "," + minutes + "," + b + "," + temp + "," + (defrost ? 1 : 0) + "," + run + "," + done + "," + idleRuns;
    }

    public static ClimatePlan decode(String s) {
        ClimatePlan p = new ClimatePlan();
        if (s == null) return p;
        String[] f = s.split(",");
        try {
            if (f.length < 8 || f[2].length() != 7) return p;
            int min = Integer.parseInt(f[1]), run = Integer.parseInt(f[5]);
            if (min < 0 || min > 1439) return p;
            long done = Long.parseLong(f[6]);
            int idle = Integer.parseInt(f[7]);
            p.temp = clampTemp(Integer.parseInt(f[3]));
            p.minutes = min;
            for (int i = 0; i < 7; i++) p.days[i] = f[2].charAt(i) == '1';
            p.defrost = "1".equals(f[4]);
            for (int r : RUNS) if (r == run) p.run = run;
            p.done = done;
            p.idleRuns = idle;
            p.on = "1".equals(f[0]);
        } catch (NumberFormatException e) {
            return new ClimatePlan();
        }
        return p;
    }
}
