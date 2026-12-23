package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.ChargePlan;

/**
 * Quick presets (limits and current only) and places (a whole plan each), kept in the
 * app's settings. Places: the owner's own (Home and Work to start with; up to MAX_OWN,
 * added and deleted on the places page), then "Anywhere else" always last, the one sent on
 * plug-in away from every saved spot (Geofence). Each place can have its own charging cost.
 *
 * Saved as "place<i>" for the owner's places (count in "placeCount") and "placeElse".
 * Before several places, "Anywhere else" was "place2" with a fixed count of 2: moved once.
 */
final class Plans {
    private Plans() {}

    static final int PRESETS = 4;
    /** the owner's own places, not counting "Anywhere else" */
    static final int MAX_OWN = 7;
    static final String[] PRESET_WHAT = { "Everyday limit, full current", "Full for a long drive", "Gentle, for long stays", "Lowest current, quietest" };

    /** bumped on every add or delete, so the geofence starts over with the new list */
    static volatile int listVersion;

    static ChargePlan preset(Context c, int i) {
        String v = prefs(c).getString("preset" + i, null);
        ChargePlan p = v == null ? null : ChargePlan.decode(v);
        return p != null ? p : defPreset(i);
    }

    /** a preset as the owner edited it: name, limits and current only (nothing else is sent) */
    static void savePreset(Context c, int i, ChargePlan e) {
        ChargePlan p = new ChargePlan();
        p.name = e.name == null || e.name.trim().isEmpty() ? defPreset(i).name : e.name.trim();
        p.acLimit = e.acLimit; p.dcLimit = e.dcLimit; p.current = e.current;
        prefs(c).edit().putString("preset" + i, p.encode()).apply();
    }

    /** back to the preset Kilowatch came with */
    static void resetPreset(Context c, int i) {
        prefs(c).edit().remove("preset" + i).apply();
    }

    static ChargePlan defaultPreset(int i) { return defPreset(i); }

    /** the line under a preset's name: what it's for while it's as it came, else its limits */
    static String presetWhat(int i, ChargePlan p) {
        ChargePlan d = defPreset(i);
        if (d.name.equals(p.name) && d.acLimit == p.acLimit && d.dcLimit == p.dcLimit && d.current == p.current)
            return PRESET_WHAT[i];
        return "AC " + p.acLimit + "% · DC " + p.dcLimit + "%";
    }

    /** the owner's places, not counting "Anywhere else" */
    static int own(Context c) {
        SharedPreferences s = migrate(prefs(c));
        return Math.max(0, Math.min(MAX_OWN, s.getInt("placeCount", 2)));
    }

    /** every place, "Anywhere else" last */
    static ChargePlan[] all(Context c) {
        int n = own(c);
        ChargePlan[] out = new ChargePlan[n + 1];
        for (int i = 0; i <= n; i++) out[i] = place(c, i);
        return out;
    }

    static int count(Context c) { return own(c) + 1; }

    static boolean isElse(Context c, int i) { return i >= own(c); }

    static ChargePlan place(Context c, int i) {
        SharedPreferences s = migrate(prefs(c));
        boolean other = i >= own(c);
        String v = s.getString(other ? "placeElse" : "place" + i, null);
        ChargePlan p = v == null ? null : ChargePlan.decode(v);
        return p != null ? p : other ? defElse() : defPlace(i);
    }

    static void savePlace(Context c, int i, ChargePlan p) {
        prefs(c).edit().putString(isElse(c, i) ? "placeElse" : "place" + i, p.encode()).apply();
    }

    /** adds a place before "Anywhere else"; its index, or -1 when there are already MAX_OWN */
    static int add(Context c) {
        int n = own(c);
        if (n >= MAX_OWN) return -1;
        ChargePlan p = new ChargePlan();
        p.name = "Place " + (n + 1);
        p.acLimit = 80; p.dcLimit = 100; p.current = 0;
        prefs(c).edit().putString("place" + n, p.encode()).putInt("placeCount", n + 1).apply();
        listVersion++;
        return n;
    }

    /** deletes one of the owner's places ("Anywhere else" stays) */
    static void delete(Context c, int i) {
        int n = own(c);
        if (i < 0 || i >= n) return;
        SharedPreferences.Editor e = prefs(c).edit();
        for (int k = i; k < n - 1; k++) e.putString("place" + k, place(c, k + 1).encode());
        e.remove("place" + (n - 1)).putInt("placeCount", n - 1).apply();
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("fenceAt", -1).apply();
        listVersion++;
    }

    /** DC at 100 % except Battery care, here and in the places below: a fast charge that stops at a lower limit while still plugged in can cost idle fees (owner, 2026-12-23) */
    private static ChargePlan defPreset(int i) {
        ChargePlan p = new ChargePlan();
        switch (i) {
            case 0: p.name = "Daily"; p.acLimit = 80; p.dcLimit = 100; p.current = 0; break;
            case 1: p.name = "Road trip"; p.acLimit = 100; p.dcLimit = 100; p.current = 0; break;
            case 2: p.name = "Battery care"; p.acLimit = 60; p.dcLimit = 80; p.current = 1; break;
            default: p.name = "Quiet"; p.acLimit = 80; p.dcLimit = 100; p.current = 2; break;
        }
        return p;
    }

    private static ChargePlan defPlace(int i) {
        ChargePlan p = new ChargePlan();
        p.name = i == 0 ? "Home" : i == 1 ? "Work" : "Place " + (i + 1);
        p.acLimit = i == 1 ? 70 : 80;
        p.dcLimit = 100;
        p.current = 0;
        return p;   // off-peak and departures unset: left as the car has them until edited
    }

    private static ChargePlan defElse() {
        ChargePlan p = new ChargePlan();
        p.name = "Anywhere else";
        p.acLimit = 80; p.dcLimit = 100; p.current = 0;
        return p;
    }

    /** the fixed three places (Home, Work, Anywhere else as "place2") become the list, once */
    private static SharedPreferences migrate(SharedPreferences s) {
        if (s.contains("placeCount")) return s;
        SharedPreferences.Editor e = s.edit().putInt("placeCount", 2);
        String old = s.getString("place2", null);
        if (old != null) e.putString("placeElse", old).remove("place2");
        e.commit();
        return s;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("plans", Context.MODE_PRIVATE);
    }
}
