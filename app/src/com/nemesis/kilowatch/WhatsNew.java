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
        "AC charging costs now count the power lost while charging, measured on your car, so they match your bill more closely. Older sessions stay as they are.",
        "Up to six time-of-use rates per place, and prices can be typed in cents (14 for $0.14). Plan > Edit > the place > Cost.",
        "Fast charging now goes to 100% unless you choose less, so it doesn't stop early and cost idle fees. Presets and places you saved stay as they are.",
        "Open Kilowatch from a star key, or by itself when you plug in: Settings > Keys and pop-ups.",
        "Smart charging: choose the level it never holds back below (30% or more), and enter your charger's speed.",
        "History: This month shows its dates, and Care can count from 80, 85 or 90%.",
        "Precondition says straight away when the car won't do it: below 20%, or in utility mode.",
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
