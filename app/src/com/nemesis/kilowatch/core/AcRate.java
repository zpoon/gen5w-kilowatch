package com.nemesis.kilowatch.core;

/**
 * AC charging power for a car that doesn't give it (a Niro EV, 2027-01-01), from the time between steps of the battery level:
 * half percents, some four minutes apart at 7 kW, so it's there after the third step. What goes into the battery, so under what the charger
 * gives. A step that is late lowers it, so it doesn't stay up when charging slows down.
 */
public final class AcRate {
    private static final int STEPS = 9;          // at most the last eight gaps: about half an hour
    private static final long HOLE = 120000;     // nothing read for so long: begin again

    private final long[] t = new long[STEPS];
    private final float[] soc = new float[STEPS];
    private int n;
    private long last;
    private float level = Float.NaN;

    /** with every reading; kW, or NaN while it isn't known (and always when the car isn't charging on AC) */
    public float kw(Snapshot s, float capKwh) {
        if (s.state != Snapshot.State.AC || Float.isNaN(s.soc) || !(capKwh > 0)) { n = 0; level = Float.NaN; return Float.NaN; }
        if (s.time < last || s.time - last > HOLE || s.soc < level) { n = 0; level = Float.NaN; }
        last = s.time;
        if (s.soc > level) {   // the first level seen isn't a step: it may have been there a while
            if (n == STEPS) { System.arraycopy(t, 1, t, 0, n - 1); System.arraycopy(soc, 1, soc, 0, n - 1); n--; }
            t[n] = s.time; soc[n] = s.soc; n++;
        }
        level = s.soc;
        if (n < 3) return Float.NaN;
        double gap = (t[n - 1] - t[0]) / (double) (soc[n - 1] - soc[0]);   // ms for 1 %
        if (gap <= 0) return Float.NaN;
        double late = (s.time - t[n - 1]) / 0.5;   // for the half percent that is due
        if (late > gap * 1.5) gap = late;
        float kw = (float) (capKwh / 100 * 3600000 / gap);
        return kw < 25 ? kw : Float.NaN;
    }
}
