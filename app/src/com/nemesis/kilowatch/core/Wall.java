package com.nemesis.kilowatch.core;

import java.util.Arrays;
import java.util.List;

/**
 * AC charging losses: what comes from the wall for what the battery gains. The car's charger
 * loses some as heat, and pumps, computers and the 12 V system run on it too. In two charges
 * from owners' logs (December 2026) the battery gained 84 and 87 % of the car's own AC power
 * reading (OBC_ACPWRDIS) added up over the time.
 *
 * Measured from one step of the battery level to a later one, so the level's 0.5 % steps
 * don't matter, over a stretch without missing readings (the head unit slept): the energy for
 * a full battery at that rate, so a changed pack size doesn't spoil it. Plain Java.
 */
final class Wall {
    /** until a session has measured it: 87 % of the wall energy reaches the battery */
    static final float USUAL = 1.15f;
    /** no more than this much from the wall for what the battery gained (climate running while it charges) */
    static final float MAX = 2.5f;
    /** and for a charge it didn't measure: one with the heater running must not make the next ones look dear */
    static final float MAX_USUAL = 1.35f;
    /** AC charging is slower than this on these cars (11 kW) */
    static final float AC_MAX_KW = 12;
    /** points of battery level a stretch must cover to count */
    static final float MIN_RISE = 5;
    static final long GAP_MS = 60000;

    private long session, at;
    private float soc = Float.NaN, kw = Float.NaN;
    private float from = Float.NaN;          // the level at the stretch's first step
    private double sinceStep, toStep;        // kWh since that step; up to the latest step
    private float rise, full = Float.NaN;    // the longest stretch so far, and its result

    /** one reading while charging; the session's kWh from the wall for a full battery so far, NaN until there's enough */
    float add(long session, long time, float level, float power) {
        if (session != this.session) { this.session = session; at = 0; full = Float.NaN; rise = 0; restart(); }
        long dt = time - at;
        if (Float.isNaN(power) || power < 0) restart();
        else if (at == 0 || dt < 0 || dt > GAP_MS || Float.isNaN(kw) || level < soc) restart();
        else {
            if (!Float.isNaN(from)) sinceStep += (kw + power) / 2 * dt / 3600000.0;
            if (level > soc) {
                if (Float.isNaN(from)) { from = level; sinceStep = 0; }
                else {
                    toStep = sinceStep;
                    float r = level - from;
                    if (r >= MIN_RISE && r >= rise) { rise = r; full = (float) (toStep / r * 100); }
                }
            }
        }
        at = time; soc = level; kw = power;
        return full;
    }

    private void restart() { from = Float.NaN; sinceStep = 0; }

    /** the middle of the last eight sessions' measurements, 0 if there are none */
    static float usual(List<Sessions.Session> h) {
        float[] v = new float[8];
        int n = 0;
        for (int i = h.size() - 1; i >= 0 && n < v.length; i--) if (h.get(i).wallFull > 0) v[n++] = h.get(i).wallFull;
        if (n == 0) return 0;
        Arrays.sort(v, 0, n);
        return n % 2 == 1 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2;
    }
}
