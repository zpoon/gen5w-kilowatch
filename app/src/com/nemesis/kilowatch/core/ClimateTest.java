package com.nemesis.kilowatch.core;

/**
 * The quick test of Timed climate: several tries in one short parking, by itself, so a test doesn't
 * take an hour (temporary, goes once climate works). Plain Java; ClimateTimer carries it out.
 *
 *  1. AFTER_OFF after switching off, while the car's bus should still be awake (it sleeps about 180 s
 *     after the car goes off): the first try of climate itself
 *  2. the head unit goes down, our timer starts it WAKE minutes later: one try right after the start
 *  3. the same again, with TRIES tries over about 2 min, in case the bus wakes slowly
 *
 * 3 is skipped when 2 worked. The car switched on, or the owner, ends it.
 */
public final class ClimateTest {
    public static final int OFF = 0, WAITING = 1, TIMER = 2, TIMER_LONG = 3;
    public static final int WAKE = 4, WAKE_DURING = 8;   // minutes; set again every minute while it's up
    public static final int RUN = 2;                     // minutes of climate in each try
    public static final int TRIES = 4;
    public static final long AFTER_OFF = 40000, GIVE_UP = 2 * 3600000L, BOOT = 180000;

    public enum Do { NOTHING, HOLD, RUN, ARM, END_DRIVEN, END_LATE }

    private ClimateTest() { }

    /**
     * What to do now. offFor: how long the car has been seen off, ms, -1 while it's on; sinceStart: since the test was
     * started, -1 when the clock can't say; freshBoot: the head unit was just started by the timer or by the car's own check
     */
    public static Do next(int step, long offFor, long sinceStart, boolean freshBoot) {
        if (step == OFF) return Do.NOTHING;
        if (sinceStart > GIVE_UP) return Do.END_LATE;
        if (step == WAITING) return offFor < 0 ? Do.NOTHING : offFor < AFTER_OFF ? Do.HOLD : Do.RUN;
        if (offFor < 0) return Do.END_DRIVEN;
        return freshBoot ? Do.RUN : Do.ARM;
    }

    /** the step after this one; saved before a try starts, so a head unit that goes down in it doesn't repeat it */
    public static int after(int step) { return step == WAITING ? TIMER : step == TIMER ? TIMER_LONG : OFF; }

    public static int tries(int step) { return step == TIMER_LONG ? TRIES : 1; }

    public static String name(int step) {
        return step == WAITING ? "1 of 3, just after switching off" : step == TIMER ? "2 of 3, right after the timer's start" : "3 of 3, after the timer's start, for longer";
    }
}
