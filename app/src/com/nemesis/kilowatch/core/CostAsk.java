package com.nemesis.kilowatch.core;

/**
 * Whether to ask what a charge costs: once for each, only when the position says the car is clearly away from every saved
 * spot, and not at a charger whose price is known. No position, no question: it could be the owner's own drive.
 */
public final class CostAsk {
    public static final int NOTHING = 0, ASK = 1, KNOWN = 2;
    /** a question nobody answered is dropped after this */
    public static final long KEEP_MS = 3 * 24 * 3600000L;

    /** the charge last dealt with, and the one a question is open for (their start; 0: none). Kept over a restart */
    public long done, asking;
    /** the charge the position is for, and where; in memory only: nothing is stored until a price is given */
    public long at;
    public double lat = Double.NaN, lon = Double.NaN;
    /** after KNOWN: the price here, per kWh or an hour (the other NaN) */
    public float rate = Float.NaN, hourly = Float.NaN;

    public static CostAsk decode(String t) {
        CostAsk a = new CostAsk();
        try { String[] p = t.split(","); a.done = Long.parseLong(p[0]); a.asking = Long.parseLong(p[1]); } catch (RuntimeException e) { a.done = a.asking = 0; }
        return a;
    }
    public String encode() { return done + "," + asking; }

    /**
     * A reading while x charges (or once it's found to have charged while the head unit was off). away: Geofence.awayFrom, on a
     * position that can be trusted; the coordinates count only then.
     */
    public int step(Sessions.Session x, boolean away, double la, double lo, Chargers known, boolean on, long now) {
        if (asking != 0 && Math.abs(now - asking) > KEEP_MS) asking = 0;
        if (x == null) return NOTHING;
        if (!x.where.isEmpty()) {          // one of the owner's places after all: that has its own price
            if (asking == x.start) asking = 0;
            done = x.start;
            return NOTHING;
        }
        if (!away) return NOTHING;
        if (at != x.start) { at = x.start; lat = la; lon = lo; }
        if (done == x.start) return NOTHING;
        done = x.start;
        if (x.priced()) return NOTHING;
        rate = known.rate(la, lo, x.fast());
        hourly = known.hourly(la, lo, x.fast());
        if (x.estimated) hourly = Float.NaN;   // how long it charged while the head unit was off isn't known, only how long that was
        if (!Float.isNaN(rate) || !Float.isNaN(hourly)) return KNOWN;
        if (!on) return NOTHING;
        asking = x.start;
        return ASK;
    }

    /** is the position for this charge known, so its price can be remembered */
    public boolean here(long start) { return at == start && start != 0 && !Double.isNaN(lat); }
}
