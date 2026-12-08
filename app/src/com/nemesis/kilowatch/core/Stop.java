package com.nemesis.kilowatch.core;

/**
 * Stopping a charge from the remote page, with a setter that's already reviewed: the
 * charge limit for the charger in use is lowered to the 10 % step at or below the battery
 * level, so the car ends the session itself, as it does at any limit. Resuming puts the
 * limits back as they were.
 *
 * Why not the car's own setChgStopSta(1) (its EV app's Stop button): the car offers it only
 * while VCMS_CHGSTOP_STA reads 1, which hasn't been seen on our car yet (notes/vehicle-commands.md).
 * The car's lowest limit is 50 %, so below that a charge can't be stopped this way.
 */
public final class Stop {
    private Stop() {}

    public static final int LOWEST = 50;

    /** the plan that stops the charge now, or null (then why() says why) */
    public static ChargePlan plan(Snapshot s) {
        if (why(s) != null) return null;
        int to = (int) Math.floor(s.soc / 10f) * 10;
        ChargePlan p = new ChargePlan();
        p.name = "Stop charging";
        if (s.fast) p.dcLimit = to; else p.acLimit = to;
        return p;
    }

    /** null if a stop can be sent, else the reason in words */
    public static String why(Snapshot s) {
        if (s == null) return "no reading from the car yet";
        if (!s.charging) return "the car isn't charging";
        if (Float.isNaN(s.soc)) return "the battery level isn't known";
        int to = (int) Math.floor(s.soc / 10f) * 10;
        if (to < LOWEST) return "the battery is below " + LOWEST + "%, the lowest limit the car takes";
        int cur = s.fast ? s.targetDc : s.targetAc;
        if (cur <= 0) return "the car hasn't reported its charge limit yet";
        return null;
    }

    /** the plan that puts the limits back (as saved when stopping) */
    public static ChargePlan resume(int ac, int dc) {
        ChargePlan p = new ChargePlan();
        p.name = "Resume charging";
        p.acLimit = ac;
        p.dcLimit = dc;
        return p;
    }
}
