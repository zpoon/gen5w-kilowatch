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

    static final String ID = "0.2.0";
    static final String[] LINES = {
        "Works with ccNC: its theme, full screen. ccNC 2.1.2.1 adds widgets.",
        "Stop an AC charge at any level, limits untouched, and resume it.",
        "V2L limit and Utility Mode, on the Plan page.",
        "Regular trips: what each one usually takes (History > Trips).",
        "Backups to a USB drive or your own server (Settings > Backup).",
        "Clearer drive and charge pages: green is better than your usual.",
        "Drives show the energy you recovered, and how your driving did.",
        "Switch off or delete your drive log. Saved logs hide place names.",
        "EV6 and Ioniq 6: your own car on the Charging page.",
        "Fixed: long drives could stop counting at about 34 kWh.",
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
