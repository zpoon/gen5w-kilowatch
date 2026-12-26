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

    static final String ID = "0.1.4";
    static final String[] LINES = {
        "Your regular trips, in History > Trips: what each usually takes, and why one took more.",
        "Backups, in Settings > Backup: to a USB drive or your own server, and back again.",
        "New pages for drives and charges: green is better than your usual, amber and red worse.",
        "A drive shows the energy you got back by slowing down, and whether how you drove helped.",
        "Your drive log can be switched off or deleted, and saved logs hide the names of your places.",
        "With ccNC installed, Kilowatch takes its theme and fills the screen. ccNC 2.1.2.1 also gets Kilowatch widgets and routine steps.",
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
