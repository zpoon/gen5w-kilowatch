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

    static final String ID = "2026-12-21";
    static final String[] LINES = {
        "Open charge port: a button under the car, in Park.",
        "Star keys can open the charge port as well as precondition (Settings > Star keys).",
        "Fast charging shows an estimated kW, and range added with the energy.",
        "Plug-in reminder: a pop-up when you arrive at a place below a level you choose (Settings > Pop-ups, off until you switch it on).",
        "The battery card shows about how many kWh are in the battery, and how many to the limit.",
        "Fixed: the Back button could close Kilowatch with an error.",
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
