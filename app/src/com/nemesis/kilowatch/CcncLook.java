package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;

import com.nemesis.kilowatch.core.Skin;

/**
 * Follows the theme chosen in ccNC (Settings > Changing settings > Match ccNC's theme, on by
 * default, shown only with ccNC installed). Read from ccNC Home's theme provider, which it shares
 * for this (its docs/DEVELOPING-APPS.md): the theme's id and accent, and a theme pack's theme.json.
 * Only read. Without ccNC, or with the switch off: Kilowatch's own look.
 */
final class CcncLook {
    private CcncLook() {}

    private static final String AT = "content://dev.ccnc.home.theme/";

    /** ccNC's built-in themes: id, background, accent (its Themes.java; JacobPantuso/ccnc-gen5w, MIT, NOTICE.md) */
    private static final Object[][] BUILT_IN = {
        { "nebula", 0x101922, 0x4FB3E8 }, { "starfield", 0x0E1A30, 0x6FA8FF }, { "hyundai", 0x142846, 0x00AAD2 },
        { "midnight", 0x1F3240, 0xE39A5B }, { "graphite", 0x1C1D1F, 0xD9D9D9 }, { "ocean", 0x0B4350, 0x5FE0D0 },
        { "sunset", 0x4A1F2C, 0xFF9C6B }, { "forest", 0x183222, 0xB7D96A }, { "ember", 0x3A1A12, 0xFF6B35 },
        { "mono", 0x121212, 0xFFFFFF }, { "day", 0x101922, 0xE07A3C },
    };

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    static boolean wanted(Context c) { return prefs(c).getBoolean("ccncLook", true); }

    /** ccNC Home is installed: its theme could be read the last time */
    static boolean installed(Context c) { return prefs(c).contains("ccncSeen"); }

    static void want(Context c, boolean on) {
        prefs(c).edit().putBoolean("ccncLook", on).apply();
        show(c);
    }

    /** the look as last read, at once (before the first frame); true if the colours changed */
    static boolean show(Context c) {
        SharedPreferences p = prefs(c);
        if (!wanted(c) || !p.contains("ccncSeen")) return Skin.clear();
        return Skin.set(p.getInt("ccncAccent", 0x4FB3E8), p.getInt("ccncGround", 0x101922));
    }

    /** asks ccNC Home again, off the UI thread, then runs then (from that thread) if the look changed */
    static void refresh(final Context c, final Runnable then) {
        new Thread(new Runnable() { public void run() {
            int[] now = read(c);
            SharedPreferences p = prefs(c);
            if (now == null) {
                if (!p.contains("ccncSeen")) return;
                p.edit().remove("ccncSeen").remove("ccncAccent").remove("ccncGround").apply();
            } else {
                if (p.contains("ccncSeen") && p.getInt("ccncAccent", 0) == now[0] && p.getInt("ccncGround", 0) == now[1]) return;
                p.edit().putBoolean("ccncSeen", true).putInt("ccncAccent", now[0]).putInt("ccncGround", now[1]).apply();
            }
            then.run();
        } }, "kilowatch-look").start();
    }

    /** { accent, background }, or null without ccNC */
    private static int[] read(Context c) {
        Cursor q = null;
        try {
            q = c.getContentResolver().query(Uri.parse(AT + "theme"), null, null, null, null);
            if (q == null || !q.moveToFirst()) return null;
            String id = q.getString(0);
            int own = q.getInt(1);   // an accent the owner picked over the theme's
            int[] t = id != null && id.startsWith("pack.") ? pack(c, id.substring(5)) : builtIn(id);
            return new int[] { (own != 0 ? own : t[0]) & 0xFFFFFF, t[1] };
        } catch (Throwable t) {
            return null;
        } finally {
            if (q != null) q.close();
        }
    }

    /** "auto" (day and night) too: Kilowatch is always dark, so its night theme */
    private static int[] builtIn(String id) {
        for (Object[] t : BUILT_IN) if (t[0].equals(id)) return new int[] { (Integer) t[2], (Integer) t[1] };
        return new int[] { (Integer) BUILT_IN[0][2], (Integer) BUILT_IN[0][1] };
    }

    private static int[] pack(Context c, String id) {
        int[] t = builtIn(null);
        Cursor q = null;
        try {
            q = c.getContentResolver().query(Uri.parse(AT + "packs"), null, null, null, null);
            while (q != null && q.moveToNext()) {
                if (!id.equals(q.getString(0))) continue;
                return Skin.pack(q.getString(1), t);
            }
        } catch (Throwable e) {
            // a pack that can't be read: ccNC's own look
        } finally {
            if (q != null) q.close();
        }
        return t;
    }
}
