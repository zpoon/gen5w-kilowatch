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

    static final String ID = "0.1.2";
    static final String[] LINES = {
        "More accurate kWh on a battery with some wear: the car's battery health is counted in, or set your own usable size. Settings > Rates and battery.",
        "Daily and Quiet now let fast charging go to 100%, so it doesn't stop early and cost idle fees. Presets you changed stay as they are.",
        "Fixed: an update could leave your history and settings behind.",
        "Log export says Saved only once the files are really on the drive.",
        "Fixed: a false charge from 0% after the head unit woke while the car was asleep.",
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
