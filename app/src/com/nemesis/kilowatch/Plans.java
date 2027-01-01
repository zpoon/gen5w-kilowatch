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
 * The first place is Home, whatever it's called: Smart charging holds back there, other AC places without a price go by its, and it can open
 * Kilowatch on arrival. So it can't be deleted, which made the next place Home unseen; another can be made Home (makeHome).
 *
 * Saved as "place<i>" for the owner's places (count in "placeCount") and "placeElse".
 * Before several places, "Anywhere else" was "place2" with a fixed count of 2: moved once.
 */
final class Plans {
    private Plans() {}

    static final int PRESETS = 4;
    /** only there once its owner has made it their own: as it came it's "Charge to 100% once", which puts the limits back too (Nick, 2026-12-29) */
    static final int ROAD_TRIP = 1;
    /** the owner's own places, not counting "Anywhere else" */
    static final int MAX_OWN = 7;

    /** the presets on the Plan page, by number */
    static int[] shown(Context c) {
        boolean trip = prefs(c).contains("preset" + ROAD_TRIP);
        return trip ? new int[] { 0, 1, 2, 3 } : new int[] { 0, 2, 3 };
    }

    /** the AC price wherever nothing better is known: Home's own, else the one from before it had one */
    static float homeRate(Context c) {
        float r = own(c) > 0 ? place(c, 0).pricedAt(System.currentTimeMillis()).rate : Float.NaN;
        return r > 0 ? r : c.getSharedPreferences("settings", Context.MODE_PRIVATE).getFloat("homeRate", 0.17f);
    }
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
        if (i != 0 || isElse(c, 0)) return;
        float r = homeRate(c);
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putFloat("homeRate", r).apply();   // for everything that goes by it
        if (Monitor.sessions != null) Monitor.sessions.homeRate = r;
    }

    /** adds a place before "Anywhere else"; its index, or -1 when there are already MAX_OWN */
    static int add(Context c) {
        int n = own(c);
        if (n >= MAX_OWN) return -1;
        ChargePlan p = new ChargePlan();
        p.name = n == 0 ? "Home" : "Place " + (n + 1);
        p.acLimit = 80; p.dcLimit = 100; p.current = 0;
        prefs(c).edit().putString("place" + n, p.encode()).putInt("placeCount", n + 1).apply();
        listVersion++;
        return n;
    }

    /** the place that's Home */
    static boolean isHome(Context c, int i) { return i == 0 && own(c) > 0; }

    /** makes another of the owner's places Home: it becomes the first, the rest keep their order */
    static void makeHome(Context c, int i) {
        if (i <= 0 || i >= own(c)) return;
        ChargePlan h = place(c, i);
        SharedPreferences.Editor e = prefs(c).edit();
        for (int k = i; k > 0; k--) e.putString("place" + k, place(c, k - 1).encode());
        e.putString("place0", h.encode()).apply();
        SharedPreferences s = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        s.edit().remove("smartKw").apply();   // the other one's charger
        int at = s.getInt("fenceAt", -1);
        moved(c, at == i ? 0 : at >= 0 && at < i ? at + 1 : at);
        savePlace(c, 0, h);   // its price, for everything that goes by it
        CarWriter.log(c, "places: another one is home now");
    }

    /** the list changed, the car didn't: where it is now is at this number, so it's no arrival, which would send that place's settings */
    private static void moved(Context c, int at) {
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt("fenceAt", at).apply();
        listVersion++;
    }

    /** deletes one of the owner's places (Home and "Anywhere else" stay) */
    static void delete(Context c, int i) {
        int n = own(c);
        if (i <= 0 || i >= n) return;
        SharedPreferences.Editor e = prefs(c).edit();
        for (int k = i; k < n - 1; k++) e.putString("place" + k, place(c, k + 1).encode());
        e.remove("place" + (n - 1)).putInt("placeCount", n - 1).apply();
        int at = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("fenceAt", -1);
        moved(c, at == i ? -1 : at > i ? at - 1 : at);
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

    /** a preset or a place was chosen, whether or not the car had its settings already */
    static void chosen(Context c, String name) {
        boolean ours = false;
        for (int i = 0; i < PRESETS; i++) ours |= preset(c, i).name.equals(name);
        for (ChargePlan p : all(c)) ours |= p.name.equals(name);
        if (ours) c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("lastPlan", name).apply();   // not a single setting's name
    }

    /**
     * What a charge away from the places is logged under: the last one chosen while the car still has its settings, else the preset
     * that fits them, else nothing. The limits changed in the car's own menu left it at the old one for good (an owner, 2027-01-01).
     */
    static String inUse(Context c, com.nemesis.kilowatch.core.Snapshot s) {
        String last = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("lastPlan", "");
        ChargePlan car = ChargePlan.fromCar(s);
        if (last == null) last = "";
        if (s.asleep || car.acLimit <= 0 || car.dcLimit <= 0 || CarWriter.stopLeft(c) || FullChargeControl.left(c) || SmartCharge.holding(c)) return last;   // not read, or ours for now
        for (int i = 0; i < PRESETS; i++) if (preset(c, i).name.equals(last) && fits(car, preset(c, i))) return last;
        for (ChargePlan p : all(c)) if (p.name.equals(last) && fits(car, p)) return last;
        for (int i : shown(c)) if (fits(car, preset(c, i))) return preset(c, i).name;
        return "";
    }

    private static boolean fits(ChargePlan car, ChargePlan p) { return com.nemesis.kilowatch.core.Changes.between(car, p).none(); }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("plans", Context.MODE_PRIVATE);
    }
}
