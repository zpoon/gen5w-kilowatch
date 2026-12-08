package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.ChargePlan;

/**
 * Quick presets (limits and current only) and places (a whole plan each), kept in the
 * app's settings. Places are picked by hand: Kilowatch never reads the car's location.
 */
final class Plans {
    private Plans() {}

    static final int PRESETS = 4, PLACES = 3;
    static final String[] PRESET_WHAT = { "Everyday limit, full current", "Full for a long drive", "Gentle, for long stays", "Lowest current, quietest" };

    static ChargePlan preset(Context c, int i) {
        String v = prefs(c).getString("preset" + i, null);
        ChargePlan p = v == null ? null : ChargePlan.decode(v);
        return p != null ? p : defPreset(i);
    }

    static ChargePlan place(Context c, int i) {
        String v = prefs(c).getString("place" + i, null);
        ChargePlan p = v == null ? null : ChargePlan.decode(v);
        return p != null ? p : defPlace(i);
    }

    static void savePlace(Context c, int i, ChargePlan p) {
        prefs(c).edit().putString("place" + i, p.encode()).apply();
    }

    private static ChargePlan defPreset(int i) {
        ChargePlan p = new ChargePlan();
        switch (i) {
            case 0: p.name = "Daily"; p.acLimit = 80; p.dcLimit = 80; p.current = 0; break;
            case 1: p.name = "Road trip"; p.acLimit = 100; p.dcLimit = 100; p.current = 0; break;
            case 2: p.name = "Battery care"; p.acLimit = 60; p.dcLimit = 80; p.current = 1; break;
            default: p.name = "Quiet"; p.acLimit = 80; p.dcLimit = 80; p.current = 2; break;
        }
        return p;
    }

    private static ChargePlan defPlace(int i) {
        ChargePlan p = new ChargePlan();
        p.name = i == 0 ? "Home" : i == 1 ? "Work" : "Anywhere else";
        p.acLimit = i == 1 ? 70 : 80;
        p.dcLimit = 80;
        p.current = 0;
        return p;   // off-peak and departures unset: left as the car has them until edited
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("plans", Context.MODE_PRIVATE);
    }
}
