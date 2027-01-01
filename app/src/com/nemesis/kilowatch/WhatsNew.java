package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * A screen with what's new, shown once after an update (DashView.news), and
 * again from Settings > About. ID changes whenever LINES do, so each set is shown once. Not
 * shown on a fresh install: nothing there is "new" to its owner.
 */
final class WhatsNew {
    private WhatsNew() { }

    static final String ID = "0.2.4-1";
    /** the six that most owners notice: what it is, and a few words. No pictures: a new version is only new words. Everything is in the release notes, a scan away (Nick, 2026-12-30) */
    static final String[][] LINES = {
        { "Preconditioning", "Asks again if the car doesn't start" },
        { "Your own settings", "Kept until the car has them back" },
        { "Price per kWh", "Matches the price you typed" },
        { "Opened by itself?", "Steps aside when you drive off" },
        { "New or reset car", "Your old backup stays on top" },
        { "Your own server", "Update it too" },
    };

    /** "0.2.3" and "Test build 366" of "0.2.3-beta.366"; the second empty for a release */
    static String[] parts(String version) {
        String[] v = version.split("-beta\\.", 2);
        return new String[] { v[0], v.length > 1 ? "Test build " + v[1] : "" };
    }

    /** this version's release notes; a test build has none of its own, so the list */
    static String link(String version) {
        String all = "https://github.com/zpoon/gen5w-kilowatch/releases";
        return version != null && version.matches("[0-9]+(\\.[0-9]+)+") ? all + "/tag/v" + version : all;
    }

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
