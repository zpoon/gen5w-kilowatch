package com.nemesis.kilowatch.core;

/**
 * Notices a charge ending while the car is still plugged in, for the charge-ended pop-up:
 * either it reached its limit, or it stopped short (the charger, the car, an off-peak window
 * ending). Charging has to have been off for a minute, so a pause (a charger ramping, a
 * session restarting) doesn't count; unplugging first says nothing (the owner is there).
 * Only what this process saw: a charge that ended while the head unit slept isn't noticed.
 */
public final class ChargeEnd {
    public static final long SETTLE = 60000;

    /** the charge that just ended, once step() has said so: it reached its limit; the level; the limit (-1 not known) */
    public boolean complete, fast;
    public int soc, limit = -1;

    private boolean was;
    private long since;
    private int target = -1;

    /** with every reading; the pop-up's text once a charge has ended, else null */
    public String step(Snapshot s) {
        if (s.charging) {
            was = true; since = 0; fast = s.fast;
            int t = s.fast ? s.targetDc : s.targetAc;
            if (t > 0) target = t;
            return null;
        }
        if (!was) return null;
        if (!s.plugged) { was = false; return null; }
        if (Float.isNaN(s.soc)) return null;
        if (since == 0) { since = s.time; return null; }
        if (s.time - since < SETTLE) return null;
        was = false;
        soc = Math.round(s.soc);
        limit = target;
        complete = target > 0 && soc >= target - 1;
        if (complete) return (fast ? "Fast charge" : "Charge") + " complete: " + soc + "%.";
        return (fast ? "Fast charging" : "Charging") + " stopped at " + soc + "%" + (target > 0 ? " (limit " + target + "%)" : "")
            + ". Still plugged in.";
    }
}
