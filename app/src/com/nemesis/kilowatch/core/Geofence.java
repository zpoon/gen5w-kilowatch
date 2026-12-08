package com.nemesis.kilowatch.core;

/**
 * Places by position: which saved spot the car is at, and when a place's charge settings
 * should be sent (the owner chose "send automatically").
 *
 * A place is entered when the car is within its radius (with a fix better than the radius)
 * and left again only past the radius plus 75 m, so GPS jitter at the edge doesn't flap.
 * Each arrival sends once; plugging in sends again only if nothing was sent since arriving.
 * "Anywhere else" (the last place, no spot) is sent on plug-in away from every saved spot.
 * The position stays on the car: it's never logged, exported or sent anywhere.
 */
public final class Geofence {
    public static final int EXIT_MARGIN = 75;

    /** metres between two points (haversine) */
    public static double meters(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371008.8, p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    public static boolean hasSpot(ChargePlan p) {
        return p != null && !Double.isNaN(p.lat) && !Double.isNaN(p.lon) && p.radius > 0;
    }

    /** the place index the car is at now (-1: none), kept between calls */
    public int at = -1;
    private boolean sentHere, wasPlugged, sentAway;

    public Geofence() {}

    /**
     * Resumes where the app left off (the app saves {@link #at}): starting the car where it
     * was parked isn't an arrival, so settings changed by hand there aren't sent over again.
     */
    public Geofence(int at, boolean plugged) {
        this.at = at;
        this.sentHere = at >= 0;
        this.wasPlugged = plugged;
        this.sentAway = plugged;
    }

    /**
     * One position (accuracy in metres; NaN position = no fix) and the plug state.
     * Returns the index of the place whose settings should be sent now, or -1.
     */
    public int update(double lat, double lon, float accuracy, boolean plugged, ChargePlan[] places) {
        boolean fix = !Double.isNaN(lat) && !Double.isNaN(lon);
        int send = -1;
        if (fix) {
            if (at >= 0) {
                ChargePlan p = places[at];
                if (!hasSpot(p) || meters(lat, lon, p.lat, p.lon) > p.radius + EXIT_MARGIN) { at = -1; sentHere = false; }
            }
            if (at < 0) {
                double best = Double.MAX_VALUE;
                for (int i = 0; i < places.length; i++) {
                    ChargePlan p = places[i];
                    if (!hasSpot(p) || accuracy > p.radius) continue;
                    double d = meters(lat, lon, p.lat, p.lon);
                    if (d <= p.radius && d < best) { best = d; at = i; }
                }
                if (at >= 0) { sentHere = true; sentAway = false; send = at; }
            }
        }
        boolean plugIn = plugged && !wasPlugged;
        wasPlugged = plugged;
        if (!plugged) sentAway = false;
        if (plugIn && send < 0) {
            if (at >= 0 && !sentHere) { sentHere = true; send = at; }
            else if (at < 0 && fix && !sentAway) {
                int away = places.length - 1;
                if (!hasSpot(places[away])) { sentAway = true; send = away; }
            }
        }
        return send;
    }
}
