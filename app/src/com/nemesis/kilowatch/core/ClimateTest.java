package com.nemesis.kilowatch.core;

/**
 * The quick test of Timed climate: tries in one short parking, by itself, so a test doesn't take an
 * hour (temporary, goes once climate works). Plain Java; ClimateTimer carries it out.
 *
 *  1. the head unit goes down after switching off, our timer starts it again: one try right after
 *  2. the same again, with TRIES tries over a few minutes, in case the car wakes slowly
 *
 * 2 is skipped when 1 worked. The car switched on, or the owner, ends it. (Climate right after
 * switching off, once the first step here, worked on 2026-12-22.)
 */
public final class ClimateTest {
    public static final int OFF = 0, WAITING = 1, TIMER = 2, TIMER_LONG = 3;
    public static final int WAKE = 4, WAKE_DURING = 8;   // minutes; set again every minute while it's up
    public static final int RUN = 2;                     // minutes of climate in each try
    public static final int TRIES = 4;
    public static final long GIVE_UP = 2 * 3600000L, BOOT = 180000;

    public enum Do { NOTHING, NEXT, RUN, ARM, END_DRIVEN, END_LATE }

    private ClimateTest() { }

    /**
     * What to do now. offFor: how long the car has been seen off, ms, -1 while it's on; sinceStart: since the test was
     * started, -1 when the clock can't say; freshBoot: the head unit was just started by the timer or by the car's own check
     */
    public static Do next(int step, long offFor, long sinceStart, boolean freshBoot) {
        if (step == OFF) return Do.NOTHING;
        if (sinceStart > GIVE_UP) return Do.END_LATE;
        if (step == WAITING) return offFor < 0 ? Do.NOTHING : Do.NEXT;
        if (offFor < 0) return Do.END_DRIVEN;
        return freshBoot ? Do.RUN : Do.ARM;
    }

    /** the step after this one; saved before a try starts, so a head unit that goes down in it doesn't repeat it */
    public static int after(int step) { return step == WAITING ? TIMER : step == TIMER ? TIMER_LONG : OFF; }

    public static int tries(int step) { return step == TIMER_LONG ? TRIES : 1; }

    public static String name(int step) {
        return step == TIMER ? "1 of 2, right after the timer's start" : "2 of 2, after the timer's start, for longer";
    }
}
