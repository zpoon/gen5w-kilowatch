package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * A card with what's new, shown once after an update (DashView, over the Charging page), and
 * again from Settings > About. ID changes whenever LINES do, so each set is shown once. Not
 * shown on a fresh install: nothing there is "new" to its owner.
 */
final class WhatsNew {
    private WhatsNew() { }

    static final String ID = "0.1.0";
    static final String[] LINES = {
        "Smart charging (Settings > Smart charging): learns when you leave, charges just in time, only as much as tomorrow needs, and can warm the car on cold mornings. \"Tonight's plan\" shows what changes.",
        "Battery care on the History page: hours each month at 90% or more while plugged in.",
        "Departures can set the climate temperature.",
        "Close the charge port too, from the button under the car or a star key (in Park, unplugged).",
        "Tap Last session on the Charging page for its details; Edit on the Plan page to change presets and places.",
        "Fixed: a 50% limit read as 100%, an occasional flash over the screen, and the Star keys page freezing.",
    };

    /** true once after an update that brought new LINES */
    static boolean due(Context c) {
        SharedPreferences sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        String seen = sp.getString("seenNews", null);
        if (ID.equals(seen)) return false;
        boolean used = seen != null || new java.io.File(c.getFilesDir(), "sessions.csv").exists();
        if (!used) seen(c);   // a fresh install: nothing to show, and not next time either
        return used;
    }

    static void seen(Context c) {
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("seenNews", ID).apply();
    }
}
