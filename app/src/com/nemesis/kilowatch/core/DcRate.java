package com.nemesis.kilowatch.core;

/**
 * DC charging power estimated from how fast the battery level rises: the EV service has no
 * live DC power reading (VCRM_QCKCHRGPWR_CUSTOM, once taken for one, didn't follow a real
 * fast charge, 2026-12-21; the car's own EV app shows no DC power either). A straight line
 * fitted to the level over the last WINDOW ms, times the pack size: energy into the battery,
 * so a little under what the charger delivers. The level comes in 0.5 % steps, so it needs
 * MIN_SPAN ms of readings and a rise of at least 1 % before it says anything.
 */
public final class DcRate {
    public static final long WINDOW = 180000, MIN_SPAN = 60000;
    private static final int MAX = 400;

    private final long[] t = new long[MAX];
    private final float[] soc = new float[MAX];
    private int n;

    /** with every reading; the estimate in kW while DC charging, else NaN (and forgets) */
    public float kw(Snapshot s, float capKwh) {
        if (s.state != Snapshot.State.DC || Float.isNaN(s.soc) || !(capKwh > 0)) { n = 0; return Float.NaN; }
        if (n > 0 && s.time < t[n - 1]) n = 0;                      // the clock went back
        if (n == MAX) drop(1);
        t[n] = s.time; soc[n] = s.soc; n++;
        int k = 0;
        while (k < n && s.time - t[k] > WINDOW) k++;
        drop(k);
        if (n < 3 || t[n - 1] - t[0] < MIN_SPAN || soc[n - 1] - soc[0] < 1f) return Float.NaN;
        // least squares slope, % per ms
        double mt = 0, ms = 0;
        for (int i = 0; i < n; i++) { mt += t[i] - t[0]; ms += soc[i]; }
        mt /= n; ms /= n;
        double num = 0, den = 0;
        for (int i = 0; i < n; i++) { double dt = t[i] - t[0] - mt; num += dt * (soc[i] - ms); den += dt * dt; }
        if (den <= 0) return Float.NaN;
        double pctPerHour = num / den * 3600000.0;
        float kw = (float) (pctPerHour / 100.0 * capKwh);
        return kw > 0 && kw < 400 ? kw : Float.NaN;
    }

    private void drop(int k) {
        if (k <= 0) return;
        System.arraycopy(t, k, t, 0, n - k);
        System.arraycopy(soc, k, soc, 0, n - k);
        n -= k;
    }
}
