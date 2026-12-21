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

    static final String ID = "2026-12-21b";
    static final String[] LINES = {
        "Close the charge port too: the button under the car and the star key close it while it's open (in Park, unplugged).",
        "The Charging page shows when the charge port is open, and warns if it's open out of Park.",
        "Star keys page: changes show right away, and say if they can't go through instead of freezing.",
        "Fixed: an occasional flash of light over the screen.",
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
