package com.nemesis.kilowatch.core;

import java.util.Locale;

/**
 * Energy in the battery, from the level and the pack size: about how much is in it now and how
 * much it takes to reach the limit. Worked out (level x pack size), not read from the car, so
 * it's shown as an estimate. The pack size is the car's, else Decoder's default.
 */
public final class Energy {
    private Energy() { }

    /** kWh at a level (%) */
    public static float kwh(float soc, float capKwh) {
        if (Float.isNaN(soc) || !(capKwh > 0)) return Float.NaN;
        return soc / 100f * capKwh;
    }

    /** the battery card's line: "≈ 41.8 kWh · 20.1 kWh to 80%", or "≈ 41.8 kWh" at or above the limit */
    public static String line(float soc, float target, float capKwh) {
        float now = kwh(soc, capKwh);
        if (Float.isNaN(now)) return "";
        String s = "\u2248 " + num(now) + " kWh";
        if (target > 0 && target > soc + 0.5f) s += " \u00b7 " + num(kwh(target - soc, capKwh)) + " kWh to " + Math.round(target) + "%";
        return s;
    }

    private static String num(float v) {
        return String.format(Locale.US, "%.1f", v);
    }
}
