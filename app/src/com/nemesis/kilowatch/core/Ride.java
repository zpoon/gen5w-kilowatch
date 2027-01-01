package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.List;

/**
 * The drive under way for the Energy page's chart: power over its time, efficiency over its distance; and whether the car's range is
 * out of reach at the rate of the last 24 km. In memory only, from the car's own totals and the odometer, so no position. Starts again
 * when the car's totals do; one joined in the middle starts from there.
 */
public final class Ride {
    static final int MOST = 480;
    /** a drive's own efficiency is shown from here, 2 mi: before, it says more about the first hill than the drive (Nick, 2026-12-28; it was 1) */
    public static final float ENOUGH_KM = 2 * 1.609344f;
    static final float BACK_KM = 24;       // the rate is that of the last 15 mi
    private static final float LOW = 0.9f, FINE = 0.94f;

    /** {seconds, km, Wh of the four, Wh with the losses}, from the start; the last one is now */
    private final List<double[]> p = new ArrayList<double[]>();
    private long t0, step = 15;
    private float odo0, mark = -1;
    private boolean low;
    private float peak;
    /** the range at this rate, km, only while it's clearly less than the car says (a tenth); else NaN */
    public float atRate = Float.NaN;

    /** with every reading, after Drives has put the losses in; leftKwh: what's in the battery */
    public synchronized void update(Snapshot s, float leftKwh) {
        if (s.asleep || !s.carOn || s.driveWh == null || Float.isNaN(s.odoKm)) { atRate = Float.NaN; low = false; return; }
        float m = s.driveWh[1] + s.driveWh[2];   // these only go up during a drive
        double[] last = p.isEmpty() ? null : p.get(p.size() - 1);
        if (last == null || m < mark - 1 || s.odoKm < odo0 + last[1] - 0.2 || s.time < t0 + (long) (last[0] * 1000)) {
            p.clear(); t0 = s.time; odo0 = s.odoKm; step = 15; low = false; peak = 0; last = null;
        }
        mark = m;
        if (s.usingW() > peak) peak = s.usingW();
        double four = 0;
        for (int i = 0; i < 4; i++) four += s.driveWh[i];
        double[] now = { (s.time - t0) / 1000.0, s.odoKm - odo0, four, Power.total(s.driveWh) };
        if (p.size() > 1 && now[0] - p.get(p.size() - 2)[0] < step) p.set(p.size() - 1, now); else p.add(now);
        if (p.size() > MOST) {   // a long one: every other
            step *= 2;
            for (int i = p.size() - 2; i > 0; i -= 2) p.remove(i);
        }
        float kwhKm = rate();
        atRate = Float.NaN;
        if (!(kwhKm > 0) || !(leftKwh > 0) || !(s.rangeKm > 0)) { low = false; return; }
        float km = leftKwh / kwhKm;
        low = km < s.rangeKm * (low ? FINE : LOW);   // not on and off around the line
        if (low) atRate = km;
    }

    /** kWh a km over the last 24 km, losses and all; NaN before that */
    private float rate() {
        if (p.isEmpty()) return Float.NaN;
        double[] now = p.get(p.size() - 1);
        if (now[1] < BACK_KM) return Float.NaN;
        return (float) ((now[3] - at(1, now[1] - BACK_KM, 3)) / 1000 / BACK_KM);
    }

    /** column c where column by (time or distance) reaches v, in between the points */
    private double at(int by, double v, int c) {
        for (int i = 1; i < p.size(); i++) {
            double[] a = p.get(i - 1), b = p.get(i);
            if (b[by] < v) continue;
            return b[by] <= a[by] ? a[c] : a[c] + (b[c] - a[c]) * Math.max(0, Math.min(1, (v - a[by]) / (b[by] - a[by])));
        }
        return p.isEmpty() ? 0 : p.get(p.size() - 1)[c];
    }

    /** the highest single reading, kW; kw() averages over longer */
    public synchronized float peak() { return peak / 1000; }

    /** average kW from the start to now, in at most 60 equal stretches of a quarter minute or more; null under a minute */
    public synchronized float[] kw() {
        double all = p.isEmpty() ? 0 : p.get(p.size() - 1)[0];
        if (all < 60) return null;
        int n = (int) Math.min(60, all / 15);
        float[] o = new float[n];
        double was = p.get(0)[2], w = all / n;
        for (int i = 0; i < n; i++) { double is = at(0, w * (i + 1), 2); o[i] = (float) ((is - was) / w * 3.6); was = is; }
        return o;
    }

    /** kWh for 100 km over the way so far, in at most 40 equal stretches of a mile or more (the odometer has tenths); below 0 downhill; null under 2 mi */
    public synchronized float[] per100() {
        double all = p.isEmpty() ? 0 : p.get(p.size() - 1)[1];
        if (all < ENOUGH_KM) return null;
        int n = (int) Math.min(40, all / 1.609);
        float[] o = new float[n];
        double was = p.get(0)[3], w = all / n;
        for (int i = 0; i < n; i++) { double is = i == n - 1 ? p.get(p.size() - 1)[3] : at(1, w * (i + 1), 3); o[i] = (float) ((is - was) / 1000 / w * 100); was = is; }
        return o;
    }
}
