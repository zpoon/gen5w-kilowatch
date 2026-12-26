package com.nemesis.kilowatch.core;

import java.util.List;
import java.util.Locale;

/**
 * How a drive was driven, and what that did to its energy. From the car's speed (whole km/h, once a second,
 * Monitor), added up as it comes: only these sums are kept, never the speeds, a top speed or where.
 *
 * Two things cost energy whoever drives: air, with the square of the speed, and speeding up, as only part of it
 * comes back when slowing down. Both are worked out for a car of this size (the platform's cars are close enough),
 * per km, and compared with the owner's own usual, so what the estimate gets wrong is mostly in both.
 */
public final class Style {
    /** air: half the air's density x drag area (0.75 m2), over the drivetrain's 0.9; Wh/km for each (m/s)^2 */
    static final double AIR = 0.5 * 1.2 * 0.75 / 0.9 / 3.6;
    /** speeding up: 2,100 kg, about a third of it doesn't come back; Wh for each J/kg */
    static final double AGAIN = 2100 * 0.35 / 3600;
    /** a change of speed smaller than this is the reading's own steps, or a foot that isn't still */
    private static final int STEP = 5;
    /** hard: 3 m/s2 (0.3 g) over about two seconds */
    private static final double HARD = 3, EASY = 1.5;

    public double moving, stopped;       // s
    public double km, v2km, up;          // by the speed; the sum of v2 x km; J/kg put in by speeding up
    public double town, road;            // km under 50 km/h, and from there under 90; the rest is faster
    public int go, brake, stops;         // hard starts, hard braking, times stopped

    private long last = -1, before = -1;
    private int v, was, peak, low;       // km/h
    private boolean rising, hard;

    /** a speed; ms from a clock that doesn't jump */
    public synchronized void add(long ms, int kmh) {
        if (kmh < 0 || kmh > 260) { last = before = -1; return; }
        long dt = ms - last;
        if (last < 0 || dt <= 0 || dt > 5000) {   // the first, or after a gap: nothing is made up for it
            last = ms; before = -1; v = peak = low = kmh; rising = hard = false;
            return;
        }
        double s = dt / 1000.0, mean = (v + kmh) / 7.2, d = mean * s / 1000;
        if (v == 0 && kmh == 0) stopped += s; else moving += s;
        km += d; v2km += mean * mean * d;
        if (mean * 3.6 < 50) town += d; else if (mean * 3.6 < 90) road += d;
        if (kmh == 0 && v > 0) stops++;
        if (rising) {
            if (kmh > peak) { up += half(kmh) - half(peak); peak = kmh; }
            else if (kmh <= peak - STEP) { rising = false; low = kmh; }
        } else if (kmh < low) low = kmh;
        else if (kmh >= low + STEP) { rising = true; up += half(kmh) - half(low); peak = kmh; }
        if (before >= 0) {
            double a = (kmh - was) / 3.6 / ((ms - before) / 1000.0);
            if (!hard && Math.abs(a) >= HARD) { hard = true; if (a > 0) go++; else brake++; }
            else if (hard && Math.abs(a) < EASY) hard = false;
        }
        before = last; was = v; last = ms; v = kmh;
    }

    private static double half(int kmh) { return kmh / 3.6 * (kmh / 3.6) / 2; }

    /** Wh per km that air took */
    public double air() { return km <= 0 ? 0 : AIR * v2km / km; }
    /** Wh per km that speeding up took and braking didn't give back */
    public double again() { return km <= 0 ? 0 : AGAIN * up / km; }
    public double speed() { return moving <= 0 ? 0 : km / moving * 3600; }
    /** hard starts and braking, per 10 km */
    public double hard() { return km <= 0 ? 0 : (go + brake) / km * 10; }

    synchronized void plus(Style o) {
        moving += o.moving; stopped += o.stopped; km += o.km; v2km += o.v2km; up += o.up; town += o.town; road += o.road;
        go += o.go; brake += o.brake; stops += o.stops;
    }

    synchronized String csv() {
        return km <= 0 ? "" : String.format(Locale.US, "%.0f:%.0f:%.2f:%.0f:%.0f:%.2f:%.2f:%d:%d:%d", moving, stopped, km, v2km, up, town, road, go, brake, stops);
    }

    static Style parse(String t) {
        Style s = new Style();
        String[] p = t.split(":");
        if (p.length < 10) return s;
        try {
            s.moving = n(p[0]); s.stopped = n(p[1]); s.km = n(p[2]); s.v2km = n(p[3]); s.up = n(p[4]); s.town = n(p[5]); s.road = n(p[6]);
            s.go = (int) n(p[7]); s.brake = (int) n(p[8]); s.stops = (int) n(p[9]);
            return s;
        } catch (RuntimeException e) { return new Style(); }
    }

    private static double n(String s) {
        double v = Double.parseDouble(s);
        if (!(v >= 0 && v < 1e9)) throw new IllegalArgumentException(s);
        return v;
    }

    /** distance by the speed over the odometer's; NaN without either. About 0.62 would mean the car gives mph */
    public static double match(Drives.Drive d) { return d.style.km <= 0 || d.km() < 1 ? Double.NaN : d.style.km / d.km(); }

    /** enough of the drive seen, and the speed agrees with the odometer: a car that reads differently shows nothing */
    public static boolean known(Drives.Drive d) { double m = match(d); return d.km() >= 1.6f && m >= 0.75 && m <= 1.15; }

    // ---------------------------------------------------------------- against the usual

    /** other drives added up */
    public static final class Usual {
        public final Style style = new Style();
        public final float[] wh = new float[5];   // {km, the four in Wh}, of the same drives
        public int n;
        float perKm() { return (wh[1] + wh[2] + wh[3] + wh[4]) / wh[0]; }
    }

    /** the last drives with a known style, one left out; until minKm, at most `most` of them */
    private static Usual sum(List<Drives.Drive> l, Drives.Drive not, float minKm, int most) {
        Usual u = new Usual();
        for (int i = l.size() - 1; i >= 0 && u.wh[0] < minKm && u.n < most; i--) {
            Drives.Drive d = l.get(i);
            if (d == not || !known(d)) continue;
            u.n++; u.style.plus(d.style); u.wh[0] += d.km();
            for (int k = 0; k < 4; k++) u.wh[k + 1] += d.wh[k];
        }
        return u;
    }

    /** the regular trip's other drives, else all driving; null: too few with a speed */
    public static Usual usual(Trips.Route r, List<Drives.Drive> all, Drives.Drive d) {
        if (r != null) {
            Usual u = sum(r.runs, d, Float.MAX_VALUE, Trips.LAST);
            if (u.n >= Trips.MIN - 1 && u.perKm() > 0) return u;
        }
        Usual u = sum(all, d, 480, Integer.MAX_VALUE);
        return u.wh[0] >= 30 && u.perKm() > 0 ? u : null;
    }

    /** true when the usual is the same trip's: then the roads were the same */
    public static boolean sameTrip(Trips.Route r, Drives.Drive d) {
        return r != null && sum(r.runs, d, Float.MAX_VALUE, Trips.LAST).n >= Trips.MIN - 1;
    }

    /** what made the difference, % of the usual energy per km, more is plus; the last is all of it together */
    public static final int SPEED = 0, STOPS = 1, CLIMATE = 2, CAR = 3, REST = 4, ALL = 5;

    public static int[] parts(Drives.Drive d, Usual u) {
        float was = u.perKm(), km = d.km();
        double all = (Power.total(d.wh) / km - was) / was * 100;
        double sp = (d.style.air() - u.style.air()) / was * 100, st = (d.style.again() - u.style.again()) / was * 100;
        double cl = (d.wh[1] / km - u.wh[2] / u.wh[0]) / was * 100;
        double ca = ((d.wh[2] + d.wh[3]) / km - (u.wh[3] + u.wh[4]) / u.wh[0]) / was * 100;
        int[] o = { (int) Math.round(sp), (int) Math.round(st), (int) Math.round(cl), (int) Math.round(ca), 0, (int) Math.round(all) };
        o[REST] = o[ALL] - o[SPEED] - o[STOPS] - o[CLIMATE] - o[CAR];   // so what's shown adds up
        return o;
    }

    /** the same in kWh over this drive: {usual, speed, starts and stops, climate, everything else, this drive}; the first five add up to the last */
    public static float[] steps(Drives.Drive d, Usual u) {
        float was = u.perKm(), km = d.km(), usual = was * km / 1000;
        float sp = (float) (d.style.air() - u.style.air()) * km / 1000, st = (float) (d.style.again() - u.style.again()) * km / 1000;
        float cl = (d.wh[1] - u.wh[2] / u.wh[0] * km) / 1000;
        return new float[] { usual, sp, st, cl, d.kwh() - usual - sp - st - cl, d.kwh() };
    }

    /** how much of the difference was the driving, in %; Integer.MIN_VALUE when not known, or when the roads weren't the same */
    public static int driving(Trips.Route r, List<Drives.Drive> all, Drives.Drive d) {
        if (!known(d) || !sameTrip(r, d)) return Integer.MIN_VALUE;
        int[] p = parts(d, usual(r, all, d));
        return p[SPEED] + p[STOPS];
    }

    /** one line on whether the driving helped */
    public static String verdict(int[] p, boolean sameTrip) {
        int by = p[SPEED] + p[STOPS];
        String who = sameTrip ? "Your driving" : "Speed and stops";
        if (Math.abs(by) < 4) return who + " made little difference this time.";
        int main = by > 0 == p[SPEED] > p[STOPS] ? SPEED : STOPS;
        return who + (by > 0 ? " used about " : " saved about ") + Math.abs(by) + (by > 0 ? "% more, mostly " : "%, mostly ")
            + (main == SPEED ? (by > 0 ? "by going faster." : "by going slower.") : by > 0 ? "by speeding up and braking more." : "by keeping a steadier speed.");
    }

    // ---------------------------------------------------------------- energy recovered

    /** what braking gave back, of all the motors used, 0 to 1; NaN when the car didn't say */
    public static float back(Drives.Drive d) { return Float.isNaN(d.regen) || d.wh[0] + d.regen <= 0 ? Float.NaN : d.regen / (d.wh[0] + d.regen); }

    /** the usual share over the other drives, as above */
    public static float usualBack(Trips.Route r, List<Drives.Drive> all, Drives.Drive d) {
        float v = r == null ? Float.NaN : backOf(r.runs, d, 0, Trips.LAST, Trips.MIN - 1);
        return Float.isNaN(v) ? backOf(all, d, 30, 40, 1) : v;
    }

    private static float backOf(List<Drives.Drive> l, Drives.Drive not, float minKm, int most, int least) {
        float got = 0, used = 0, km = 0; int n = 0;
        for (int i = l.size() - 1; i >= 0 && n < most; i--) {
            Drives.Drive d = l.get(i);
            if (d == not || Float.isNaN(back(d))) continue;
            n++; got += d.regen; used += d.wh[0] + d.regen; km += d.km();
        }
        return n < least || km < minKm || used <= 0 ? Float.NaN : got / used;
    }
}
