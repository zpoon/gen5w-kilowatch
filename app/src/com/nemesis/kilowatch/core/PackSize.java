package com.nemesis.kilowatch.core;

/**
 * The battery's usable size, behind every kWh the app works out from the level. The car's own
 * figure (BMS_EVENERGYCAPA, 77.4 kWh on both a new and a worn pack) is the size when new, so:
 *
 * - the owner's own size, when they set one (from an OBD app, or a full charge), as it is;
 * - else the size when new x the battery health the car reports (HS_BMS_SOH, whole %);
 * - else the size when new. Some cars never report the health: a 2022 EV6's stays 0.
 *
 * The health is only there while the car is on (0 or 255 otherwise), so the last one is kept:
 * Monitor saves it, and sets both values from the settings at the start.
 */
public final class PackSize {
    private PackSize() { }

    public static final float MIN = 20, MAX = 130;

    /** the owner's size in kWh; NaN: none set */
    public static volatile float own = Float.NaN;
    /** the last health the car gave, %; 0: none yet */
    public static volatile int health;
    private static int candidate;

    /** a health reading; true when it's a new value to keep (the same one twice running) */
    public static boolean seen(int raw) {
        if (raw < 50 || raw > 100) return false;
        boolean twice = raw == candidate;
        candidate = raw;
        if (!twice || raw == health) return false;
        health = raw;
        return true;
    }

    /** the size to use, from the car's size when new (NaN: not read) */
    public static float usable(float whenNew) {
        if (valid(own)) return own;
        if (health <= 0) return whenNew;
        return (Float.isNaN(whenNew) ? Decoder.DEFAULT_CAPACITY_KWH : whenNew) * health / 100f;
    }

    public static final int WAITING = 0, READ = 1, MAKER = 2, ASSUMED = 3;

    /** where the size when new comes from; WAITING while the car hasn't said anything yet, or sleeps */
    public static int from(Snapshot s) {
        if (s == null || s.asleep || Float.isNaN(s.soc)) return WAITING;
        return s.capacityRead ? READ : Float.isNaN(s.capacityNewKwh) ? ASSUMED : MAKER;
    }

    public static boolean valid(float kwh) { return kwh >= MIN && kwh <= MAX; }

    /** what was typed: a size, NaN for "use the car's" (empty or 0), null when it isn't one */
    public static Float parse(String s) {
        s = s == null ? "" : s.trim().replace(',', '.');
        if (s.isEmpty()) return Float.NaN;
        try {
            float f = Float.parseFloat(s);
            return f == 0 ? Float.valueOf(Float.NaN) : valid(f) ? Float.valueOf(f) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
