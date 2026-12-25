package com.nemesis.kilowatch.core;

/**
 * Where the power goes, for the Energy page: the last ten minutes in five-second steps.
 * In memory only (the drive log is Drives). Order everywhere: drivetrain, climate, electronics, battery care.
 */
public final class Power {
    public static final String[] NAMES = { "Drivetrain", "Climate", "Electronics", "Battery care" };
    public static final int STEPS = 132;   // ten minutes and a little: a point sliding off the left edge stays whole
    public static final long STEP_MS = 5000;

    private final float[][] sum = new float[STEPS][4];
    private final int[] n = new int[STEPS];
    private final long[] slot = new long[STEPS];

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
    }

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

    public static final long WINDOW_MS = 600000, POINT_MS = 15000;

    /**
     * The chart's points, oldest first: {ms before now, the four in kW, all of it}, one per quarter minute by the
     * clock, never counted back from now: that grouped the past anew every few seconds, and its peaks jumped
     * about (seen on a car, 2026-12-24). A finished point sits at its end and never changes; the last one is
     * the quarter minute under way, at now. Only the unbroken stretch up to the latest reading.
     */
    public java.util.List<float[]> points(long now) {
        java.util.LinkedList<float[]> o = new java.util.LinkedList<float[]>();
        float[][] v = series(now);
        long first = now / STEP_MS - (STEPS - 1);
        int per = (int) (POINT_MS / STEP_MS);
        for (long g = now / POINT_MS; g * per >= first; g--) {
            float[] a = new float[6];
            int got = 0;
            for (int i = 0; i < per; i++) {
                long k = g * per + i - first;
                if (k >= STEPS || v[(int) k] == null) continue;
                got++;
                for (int j = 0; j < 4; j++) a[j + 1] += v[(int) k][j];
            }
            if (got == 0) { if (o.isEmpty()) continue; break; }
            for (int j = 1; j < 5; j++) { a[j] /= got * 1000f; a[5] += a[j]; }
            a[0] = Math.max(0, now - (g + 1) * POINT_MS);
            o.addFirst(a);
            if (a[0] > WINDOW_MS) break;   // one past the edge, for the line to run off it
        }
        // the one under way starts at the last one and moves to its own average as it fills: one or two readings
        // aren't an average yet, and a short kick would throw the line and its scale about
        if (o.size() > 1 && o.getLast()[0] == 0) {
            float[] b = o.getLast(), was = o.get(o.size() - 2);
            float f = Math.min(1, (now % POINT_MS + 1000) / (float) POINT_MS);
            for (int j = 1; j < 6; j++) b[j] = was[j] + (b[j] - was[j]) * f;
        }
        return o;
    }

    private int top = 2, bottom = 0;
    private long lowerSince;

    /** scale(), growing at once but shrinking only after a minute: kicks near a limit don't flip it back and forth */
    public int[] steady(float up, float down, long now) {
        int[] w = scale(up, down);
        if (w[0] >= top && w[1] <= bottom) { top = w[0]; bottom = w[1]; lowerSince = now; }
        else {
            if (w[0] > top) top = w[0];
            if (w[1] < bottom) bottom = w[1];
            if (now - lowerSince > 60000 || now < lowerSince) { top = w[0]; bottom = w[1]; lowerSince = now; }
        }
        return new int[] { top, bottom };
    }

    /** the chart's top and bottom in kW: round numbers that hold the highest and the lowest (0 without regen) */
    public static int[] scale(float up, float down) {
        return new int[] { round(up), down <= 0 ? 0 : -round(down) };
    }

    private static int round(float kw) {
        for (int x : new int[] { 2, 5, 10, 20, 50, 100, 200 }) if (kw <= x) return x;
        return 500;
    }
}
