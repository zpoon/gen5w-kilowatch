package com.nemesis.kilowatch.core;

/**
 * Stopping a charge by its limit: at a fast charger, and on AC when the car doesn't take the
 * stop its own telematics app sends (ChargeSwitch, tried first since 0.2.0). The
 * charge limit for the charger in use is lowered to the 10 % step at or below the battery
 * level, so the car ends the session itself, as it does at any limit. Resuming puts the
 * limits back as they were.
 *
 * Why not the car's own setChgStopSta(1) (its EV app's Stop button): the car offers it only
 * while VCMS_CHGSTOP_STA reads 1, which hasn't been seen on our car yet (notes/vehicle-commands.md).
 * 50 % is the lowest limit the car's screens offer, so below that a charge isn't stopped this way.
 */
public final class Stop {
    private Stop() {}

    public static final int LOWEST = 50;

    /** null if a stop can be sent, by either way, else the reason in words */
    public static String why(Snapshot s) { return ChargeSwitch.canStop(s) ? null : limitWhy(s); }

    /** the plan that stops the charge by its limit, or null (then limitWhy() says why) */
    public static ChargePlan plan(Snapshot s) {
        if (limitWhy(s) != null) return null;
        int to = (int) Math.floor(s.soc / 10f) * 10;
        ChargePlan p = new ChargePlan();
        p.name = "Stop charging";
        if (s.fast) p.dcLimit = to; else p.acLimit = to;
        return p;
    }

    /** null if the limit can stop it, else the reason in words */
    public static String limitWhy(Snapshot s) {
        if (s == null) return "no reading from the car yet";
        if (!s.charging) return "the car isn't charging";
        if (Float.isNaN(s.soc)) return "the battery level isn't known";
        int to = (int) Math.floor(s.soc / 10f) * 10;
        if (to < LOWEST) return "the battery is below " + LOWEST + "%, the lowest limit Kilowatch sets";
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
