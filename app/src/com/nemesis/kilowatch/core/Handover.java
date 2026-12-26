package com.nemesis.kilowatch.core;

import java.util.Arrays;

/**
 * The car has one off-peak schedule, and several places to change it: Smart charging, the car's own
 * EV app, ccNC, Bluelink. While Smart charging's plan is in it, this tells whether someone changed it
 * since, and what may still be put back afterwards: a change made elsewhere is never undone.
 */
public final class Handover {
    private Handover() {}

    /**
     * the car's schedule is still the one Smart charging sent. The weekend window doesn't count: the
     * car's EV app and ccNC always send it as 0:00-0:00, and whether the car gives ours back isn't known
     */
    public static boolean ours(ChargePlan cur, ChargePlan sent) {
        return cur.offPeakMode == sent.offPeakMode && Arrays.equals(cur.weekday, sent.weekday);
    }

    /**
     * What to put back: all of it while the schedule is ours. Changed elsewhere: the option (off, prioritize,
     * only) stays as chosen there, and so does a window set there; a window that is still ours goes
     * back to the owner's, so switching the schedule off elsewhere doesn't leave our hours behind.
     */
    public static ChargePlan back(ChargePlan cur, ChargePlan sent, ChargePlan prev) {
        ChargePlan b = new ChargePlan();
        b.name = prev.name;
        b.exactMode = true;
        boolean ours = ours(cur, sent);
        if (ours) b.offPeakMode = prev.offPeakMode;
        if (Arrays.equals(cur.weekday, sent.weekday)) b.weekday = copy(prev.weekday);
        if (ours || Arrays.equals(cur.weekend, sent.weekend) || blank(cur.weekend)) b.weekend = copy(prev.weekend);
        return b;
    }

    private static boolean blank(int[] w) { return w != null && w[0] == 0 && w[1] == 0; }

    private static int[] copy(int[] w) { return w == null ? null : w.clone(); }

    /**
     * The car's EV service answers with nothing but zeros for both schedules until the car has sent
     * them (and while the car's computers sleep, seen on two cars): not a schedule, and sending it
     * back would wipe the owner's. A car that has really never had one set gives zeros too, but keeps
     * giving them while READY: taken after BLANK_MS of that.
     */
    public static boolean unread(int[] econ, int[] depart, boolean ready, long now) {
        if (!zero(econ) || !zero(depart)) { blankSince = 0; blankReal = false; return false; }
        if (blankReal) return false;
        if (!ready) { blankSince = 0; return true; }
        if (blankSince == 0 || now < blankSince) blankSince = now;
        blankReal = now - blankSince >= BLANK_MS;
        return !blankReal;
    }

    static final long BLANK_MS = 15000;
    private static volatile long blankSince;
    private static volatile boolean blankReal;

    private static boolean zero(int[] v) {
        if (v == null) return true;
        for (int x : v) if (x != 0) return false;
        return true;
    }
}
