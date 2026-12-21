package com.nemesis.kilowatch.core;

/**
 * The plug-in reminder (Settings > Keys and pop-ups, off by default): on arriving at one of the owner's
 * saved places with the battery below the level they chose, and not plugged in, the car's own
 * pop-up says so. It only reads the car; nothing is sent to it. Once per arrival (the geofence
 * reports each arrival once), never for "Anywhere else".
 */
public final class PlugReminder {
    private PlugReminder() { }

    public static final int DEFAULT_BELOW = 50;

    /** the pop-up's text, or null when there's nothing to remind */
    public static String message(String place, boolean anywhereElse, float soc, boolean plugged, int below) {
        if (anywhereElse || plugged || Float.isNaN(soc) || below <= 0 || soc >= below) return null;
        return "At " + place + " with " + Math.round(soc) + "% (below " + below + "%): plug in?";
    }

    /** a level the owner typed, kept to 10-100 %; anything else gives the default */
    public static int level(String typed) {
        try {
            int v = Math.round(Float.parseFloat(typed.trim().replace("%", "")));
            return Math.max(10, Math.min(100, v));
        } catch (RuntimeException e) {
            return DEFAULT_BELOW;
        }
    }
}
