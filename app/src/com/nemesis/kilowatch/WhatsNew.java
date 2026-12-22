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

    static final String ID = "0.1.1";
    static final String[] LINES = {
        "Smart charging looks after your minimum: it never holds back a low battery (below 30%, or the level you choose), and waits only at Home.",
        "Skip tonight, on the Charging page, puts your own schedule and limit back when plans change.",
        "Raise your limit and tonight is planned again. If a night ends short, Smart charging pauses there and tells you.",
        "Simpler screens: Settings in six sections, a shorter Plan page, and places with a line each for off-peak hours, departures and cost.",
        "Not charging? Your range is now the big number, with the last session below it.",
        "Fixed: some charges could be missing from History, mostly ones while the head unit slept.",
        "Fixed: Smart charging could be cut short by the end of your own off-peak hours.",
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
