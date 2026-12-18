package com.nemesis.kilowatch;

import com.nemesis.kilowatch.core.Snapshot;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Text for the screens. A value the car didn't give is a dash, never a made-up number. */
final class Format {
    private Format() {}

    static final String DASH = "—";

    static String num(float v, int decimals) {
        if (Float.isNaN(v)) return DASH;
        return String.format(Locale.US, "%." + decimals + "f", v);
    }

    static String pct(float v) {
        return Float.isNaN(v) || v < 0 ? DASH : String.format(Locale.US, "%.0f", v);
    }

    static String duration(int minutes) {
        if (minutes < 0) return DASH;
        if (minutes < 60) return minutes + " min";
        return String.format(Locale.US, "%d hr %02d min", minutes / 60, minutes % 60);
    }

    static String clock(long t) {
        return new SimpleDateFormat("h:mm a", Locale.US).format(new Date(t));
    }

    static String day(long t) {
        return new SimpleDateFormat("MMM d", Locale.US).format(new Date(t));
    }

    static String doneAt(Snapshot s) {
        return s.minutesLeft < 0 ? DASH : clock(s.time + s.minutesLeft * 60000L);
    }

    /** distance in the unit the car shows */
    static String dist(Snapshot s, float km) {
        if (Float.isNaN(km)) return DASH;
        return String.format(Locale.US, "%.0f", s.miles ? km / 1.609344f : km);
    }

    /** driving efficiency in the car's units: mi/kWh, or kWh/100 km */
    static String efficiency(Snapshot s, float km, float kwh) {
        if (!(km > 0) || !(kwh > 0)) return DASH;
        return s.miles ? String.format(Locale.US, "%.1f mi/kWh", km / 1.609344f / kwh)
                       : String.format(Locale.US, "%.1f kWh/100 km", kwh / km * 100);
    }

    static String unit(Snapshot s) {
        return s.miles ? "mi" : "km";
    }

    /** a whole-degree C reading in the unit the car shows (Snapshot.fahrenheit) */
    static String temp(Snapshot s, int c) {
        if (c == Integer.MIN_VALUE) return DASH;
        return s.fahrenheit ? Math.round(c * 9 / 5f + 32) + "°F" : c + "°C";
    }

    static String money(float v) {
        return Float.isNaN(v) ? DASH : String.format(Locale.US, "$%.2f", v);
    }
}
