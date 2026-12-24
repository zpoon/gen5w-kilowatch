package com.nemesis.kilowatch.core;

/**
 * Where the power goes, for the Energy page: the last ten minutes in five-second steps, and this drive's
 * totals. In memory only. Order everywhere: drivetrain, climate, electronics, battery care.
 */
public final class Power {
    public static final String[] NAMES = { "Drivetrain", "Climate", "Electronics", "Battery care" };
    public static final int STEPS = 120;
    public static final long STEP_MS = 5000;

    private final float[][] sum = new float[STEPS][4];
    private final int[] n = new int[STEPS];
    private final long[] slot = new long[STEPS];
    private float startOdo = Float.NaN, lastOdo = Float.NaN, lastSum = Float.NaN;

    /** watts now, or null when the car doesn't give all four */
    public static float[] now(Snapshot s) {
        return s == null || Float.isNaN(s.usingW()) ? null : new float[] { s.driveW, s.climateW, s.electronicsW, s.batteryCareW() };
    }

    public void add(Snapshot s) {
        if (s.asleep) return;
        float[] w = now(s);
        if (w != null) {
            long at = s.time / STEP_MS;
            int i = (int) (at % STEPS);
            if (slot[i] != at) { slot[i] = at; n[i] = 0; java.util.Arrays.fill(sum[i], 0); }
            for (int k = 0; k < 4; k++) sum[i][k] += w[k];
            n[i]++;
        }
        // the car starts its totals again with each drive: from there the distance counts too. Joined in the
        // middle of a drive (the head unit restarted), it isn't known
        if (s.driveWh == null || Float.isNaN(s.odoKm)) return;
        float t = s.driveWh[1] + s.driveWh[2];
        if (Float.isNaN(lastSum) ? t <= 100 : t < lastSum) startOdo = s.odoKm;
        lastSum = t;
        lastOdo = s.odoKm;
    }

    /** km of this drive, NaN when not known */
    public float km() { return lastOdo - startOdo; }

    /** this drive's total in Wh, net of regen */
    public static float total(float[] wh) {
        float t = 0;
        for (float x : wh) t += x;
        return t;
    }

    /** [step][four], oldest first, the last is now; null where nothing was read. A missed reading or two takes the one before */
    public float[][] series(long now) {
        float[][] o = new float[STEPS][];
        long last = now / STEP_MS;
        int missed = 0;
        for (int k = 0; k < STEPS; k++) {
            long at = last - (STEPS - 1) + k;
            int i = (int) (at % STEPS);
            if (at >= 0 && slot[i] == at && n[i] > 0) {
                o[k] = new float[4];
                for (int j = 0; j < 4; j++) o[k][j] = sum[i][j] / n[i];
                missed = 0;
            } else if (k > 0 && o[k - 1] != null && ++missed <= 3) o[k] = o[k - 1].clone();
        }
        return o;
    }

    /** the chart's top and bottom in kW: round numbers that hold every step (the bottom is 0 without regen) */
    public static int[] scale(float[][] series) {
        float up = 0, down = 0;
        for (float[] w : series) {
            if (w == null) continue;
            float u = 0;
            for (float x : w) u += Math.max(0, x);
            up = Math.max(up, u); down = Math.max(down, -w[0]);
        }
        return new int[] { round(up / 1000), down <= 0 ? 0 : -round(down / 1000) };
    }

    private static int round(float kw) {
        for (int x : new int[] { 2, 5, 10, 20, 50, 100, 200 }) if (kw <= x) return x;
        return 500;
    }
}
