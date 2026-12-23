package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/**
 * Timed climate: when the cabin climate starts by itself, plugged in or not, and when the head
 * unit has to be awake for it. Plain Java; ClimateTimer does the car side.
 *
 * Up to MAX times of day, each on its own days, or once when it has none (it then switches itself
 * off); climate itself is the same for all. The head unit is woken LEAD
 * minutes before by the power controller's own timer (hours and minutes from now, at most
 * WAKE_MAX: the car's update app caps it at 15 hours). A start further off than that takes more
 * than one wake: each one sets the next.
 */
public final class ClimatePlan {
    public static final int WAKE_MAX = 15 * 60;       // minutes
    public static final int LEAD = 3;                 // minutes awake before the start
    public static final long LATE = 20 * 60000L;      // a start missed by more than this is skipped
    public static final int PAUSE_DEFAULT = 3, PAUSE_MAX = 14;   // starts without the car used in between, then it pauses
    public static final int MIN_SOC = 20;             // % needed to start, and to go on
    public static final int[] RUNS = { 10, 20, 30 };  // minutes
    /** 62-82 °F, 17-27 °C: what both of the car's temperature tables take (and the phone app offers) */
    public static final int TEMP_MIN = 6, TEMP_MAX = 26, TEMP_DEFAULT = 16;

    public static final int MAX = 6;                  // times

    /** one time of day and its days */
    public static final class Start {
        public boolean on = true;
        public int minutes = 7 * 60 + 30;             // minute of the day
        public boolean[] days = new boolean[7];       // Mon..Sun; none: once

        public boolean once() {
            for (boolean d : days) if (d) return false;
            return true;
        }

        public Start copy() {
            Start s = new Start();
            s.on = on; s.minutes = minutes; s.days = days.clone();
            return s;
        }

        public String daysText() {
            if (once()) return "Once";
            ChargePlan.Departure d = new ChargePlan.Departure();
            d.days = days;
            String t = d.days();
            return t.indexOf(' ') < 0 || t.equals("Every day") ? t : t.replaceAll("([A-Z][a-z])[a-z]", "$1");
        }

        /** this time on the day d days from the day of t0 */
        long at(long t0, int d, TimeZone tz) {
            Calendar c = Calendar.getInstance(tz);
            c.setTimeInMillis(t0);
            c.add(Calendar.DAY_OF_MONTH, d);
            c.set(Calendar.HOUR_OF_DAY, minutes / 60);
            c.set(Calendar.MINUTE, minutes % 60);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            return c.getTimeInMillis();
        }

        boolean day(long t, TimeZone tz) {
            Calendar c = Calendar.getInstance(tz);
            c.setTimeInMillis(t);
            return days[(c.get(Calendar.DAY_OF_WEEK) + 5) % 7];
        }

        /** when it has no days: the first one after it was set, and only that one */
        long only(long from, TimeZone tz) {
            long t = at(from, 0, tz);
            return t > from ? t : at(from, 1, tz);
        }
    }

    public boolean on;
    /** at least one, in the order of the day */
    public final List<Start> starts = new ArrayList<Start>();
    public int temp = TEMP_DEFAULT;                   // as ChargePlan.temp codes it
    public boolean defrost;
    public int run = 10;                              // minutes

    /** pause after this many starts without the car used in between; pause off: never (the owner's choice) */
    public boolean pause = true;
    public int pauseAfter = PAUSE_DEFAULT;

    /** set by the timer: the start last dealt with (tried or skipped), and starts tried since the car was last on */
    public long done;
    public int idleRuns;

    public ClimatePlan() { starts.add(new Start()); }

    /** the switch: with every time off (a "once" that's over), they come back on with it */
    public void turn(boolean v) {
        on = v;
        if (v && !anyOn()) for (Start s : starts) s.on = true;
    }

    public boolean anyOn() {
        for (Start s : starts) if (s.on) return true;
        return false;
    }

    /** in the order of the day */
    public void sort() {
        java.util.Collections.sort(starts, new java.util.Comparator<Start>() {
            public int compare(Start a, Start b) { return a.minutes - b.minutes; }
        });
    }

    public boolean paused() { return pause && idleRuns >= pauseAfter; }

    public static int clampPause(int n) { return n < 1 ? 1 : n > PAUSE_MAX ? PAUSE_MAX : n; }

    public static int clampTemp(int t) { return t < TEMP_MIN ? TEMP_MIN : t > TEMP_MAX ? TEMP_MAX : t; }

    /** the next start still to do, including one due now (up to LATE ago); 0 when there is none */
    public long next(long now, TimeZone tz) {
        if (!on || paused()) return 0;
        long best = 0;
        for (Start s : starts) {
            long t = s.on ? next(s, now, tz) : 0;
            if (t > 0 && (best == 0 || t < best)) best = t;
        }
        return best;
    }

    private long next(Start s, long now, TimeZone tz) {
        if (s.once()) {
            long t = s.only(done > 0 ? done : now, tz);
            return t + LATE > now ? t : 0;
        }
        for (int d = -1; d <= 8; d++) {   // from yesterday: an 11:55 PM start can still be due after midnight
            long t = s.at(now, d, tz);
            if (t + LATE > now && t > done && s.day(t, tz)) return t;
        }
        return 0;
    }

    /** the latest start that came and went (more than LATE ago) without being dealt with; 0: none */
    public long missed(long now, TimeZone tz) {
        if (!on || paused() || done <= 0) return 0;
        long last = 0;
        for (Start s : starts) if (s.on) last = Math.max(last, missed(s, now, tz));
        return last;
    }

    private long missed(Start s, long now, TimeZone tz) {
        if (s.once()) {
            long t = s.only(done, tz);
            return t + LATE <= now ? t : 0;
        }
        for (int d = 0; d >= -8; d--) {
            long t = s.at(now, d, tz);
            if (t <= done) return 0;
            if (t + LATE <= now && s.day(t, tz)) return t;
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

    /**
     * The start at t was run (or skipped for a reason). Another start within its run is covered by
     * it; one without days is over with it, and the plan when nothing is left on.
     */
    public void finished(long t, boolean ran, TimeZone tz) {
        long until = Math.max(done, ran ? t + run * 60000L - 1 : t);
        for (Start s : starts) if (s.on && s.once() && s.only(done > 0 ? done : t - 1, tz) <= until) s.on = false;
        done = until;
        if (ran) idleRuns++;
        if (!anyOn()) on = false;
    }

    // ---- kept as one line in the settings

    public String encode() {
        StringBuilder b = new StringBuilder();   // each time: minutes, days, on
        for (Start s : starts) {
            if (b.length() > 0) b.append(';');
            b.append(s.minutes).append(':');
            for (boolean d : s.days) b.append(d ? '1' : '0');
            b.append(':').append(s.on ? 1 : 0);
        }
        return "v2," + (on ? 1 : 0) + "," + b + "," + temp + "," + (defrost ? 1 : 0) + "," + run + "," + done + "," + idleRuns
            + "," + (pause ? 1 : 0) + "," + pauseAfter;
    }

    public static ClimatePlan decode(String line) {
        ClimatePlan p = new ClimatePlan();
        if (line == null) return p;
        String[] f = line.split(",");
        try {
            if (f.length == 8) {   // test builds before several times: on, minutes, days, ...
                f = ("v2," + f[0] + "," + f[1] + ":" + f[2] + ":1," + f[3] + "," + f[4] + "," + f[5] + "," + f[6] + "," + f[7]
                    + ",1," + PAUSE_DEFAULT).split(",");
            }
            if (f.length != 10 || !"v2".equals(f[0])) return p;
            p.starts.clear();
            for (String one : f[2].split(";")) {
                String[] x = one.split(":");
                if (x.length != 3 || x[1].length() != 7 || p.starts.size() == MAX) return new ClimatePlan();
                Start s = new Start();
                s.minutes = Integer.parseInt(x[0]);
                if (s.minutes < 0 || s.minutes > 1439) return new ClimatePlan();
                for (int i = 0; i < 7; i++) s.days[i] = x[1].charAt(i) == '1';
                s.on = "1".equals(x[2]);
                p.starts.add(s);
            }
            p.temp = clampTemp(Integer.parseInt(f[3]));
            p.defrost = "1".equals(f[4]);
            int run = Integer.parseInt(f[5]);
            for (int r : RUNS) if (r == run) p.run = run;
            p.done = Long.parseLong(f[6]);
            p.idleRuns = Integer.parseInt(f[7]);
            p.pause = !"0".equals(f[8]);
            p.pauseAfter = clampPause(Integer.parseInt(f[9]));
            p.on = "1".equals(f[1]);
        } catch (NumberFormatException e) {
            return new ClimatePlan();
        }
        return p;
    }
}
