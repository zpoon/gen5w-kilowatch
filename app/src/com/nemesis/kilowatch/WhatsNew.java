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

    static final String ID = "0.1.3";
    static final String[] LINES = {
        "New Energy page: what the drivetrain, climate, electronics and battery care use, live.",
        "New drive log in History: where each drive's energy went, against your usual.",
        "Larger, brighter text and bigger buttons on every screen. Hold − or + to keep going.",
        "Fixed: Kilowatch could make the head unit restart by itself, most likely on cars with Digital Key.",
        "Fixed: when the head unit restarted while charging, Energy added started again from 0 and History showed one charge as two.",
        "Fixed: after a drive with no GPS, a charge could be logged at the last place, with its price.",
        "Fixed: climate power showed five times too high.",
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
