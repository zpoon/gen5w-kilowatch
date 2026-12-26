package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;

import com.nemesis.kilowatch.core.Skin;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * With ccNC installed, Kilowatch looks like one of its apps (Settings > Changing settings > Look like
 * ccNC, on by default): full screen between ccNC's bars (CcncBar), in the owner's theme: accent,
 * colours, wallpaper and font.
 *
 * The theme comes from ccNC Home's provider, which it shares for this (its docs/DEVELOPING-APPS.md);
 * its own wallpapers, fonts and the back and home pictures are read from the ccNC Home that's
 * installed on the head unit. None of them are in Kilowatch: they belong to Hyundai and Kia. What
 * can't be read is left out (a gradient, the system's font, icons drawn by hand). Only reads.
 */
final class CcncLook {
    private CcncLook() {}

    static final String HOME = "dev.ccnc.home";
    private static final String AT = "content://dev.ccnc.home.theme/";

    /** one of ccNC's themes, as drawn */
    static final class Theme {
        int accent, glow1, glow2, shade;
        int[] bg = new int[4];
        boolean light;
        String wall;                    // "asset:<path in ccNC Home>" or "pack:<id>/<file>", or null
        Bitmap picture, back, home, media;
        Typeface regular, semibold, numeric;
        String key = "";
    }

    /** ccNC's built-in themes (its Themes.java, MIT, licenses/ccnc-gen5w-MIT.txt): id, accent, the background's four stops, two glows, the shade, its wallpaper */
    private static final Object[][] BUILT_IN = {
        { "nebula", 0xFF4FB3E8, 0xFF05070A, 0xFF0B1118, 0xFF101922, 0xFF06090C, 0, 0, 0x99000000, "nebula" },
        { "starfield", 0xFF6FA8FF, 0xFF060A14, 0xFF0B1426, 0xFF0E1A30, 0xFF060A14, 0, 0, 0x80000000, "starfield" },
        { "hyundai", 0xFF00AAD2, 0xFF0A1220, 0xFF0F1D33, 0xFF142846, 0xFF0A1220, 0x40285AA0, 0x2018408A, 0x80040A14, null },
        { "midnight", 0xFFE39A5B, 0xFF0A131A, 0xFF16242F, 0xFF1F3240, 0xFF0E1820, 0x553C5E78, 0x302C4A60, 0x80050A0E, null },
        { "graphite", 0xFFD9D9D9, 0xFF080808, 0xFF151617, 0xFF1C1D1F, 0xFF0B0B0C, 0x40505356, 0x20404244, 0x90000000, null },
        { "ocean", 0xFF5FE0D0, 0xFF03161C, 0xFF07303A, 0xFF0B4350, 0xFF041D24, 0x6036A3B5, 0x40207E8E, 0x80021014, null },
        { "sunset", 0xFFFF9C6B, 0xFF1A0E1F, 0xFF34172E, 0xFF4A1F2C, 0xFF1C0D16, 0x60D2694A, 0x408E3F7A, 0x800C050A, null },
        { "forest", 0xFFB7D96A, 0xFF07120C, 0xFF102419, 0xFF183222, 0xFF09150E, 0x504E8A5E, 0x30305E40, 0x80030805, null },
        { "ember", 0xFFFF6B35, 0xFF140A08, 0xFF2A130E, 0xFF3A1A12, 0xFF160B08, 0x60C8501E, 0x40803214, 0x80080302, null },
        { "mono", 0xFFFFFFFF, 0xFF000000, 0xFF0A0A0A, 0xFF121212, 0xFF000000, 0, 0, 0x99000000, null },
        { "day", 0xFFE07A3C, 0xFFF0F0F0, 0xFFF0F0F0, 0xFFF0F0F0, 0xFFF0F0F0, 0, 0, 0, null },
    };

    /** the accent the owner picked over the theme's own: left out for now (Nick, 2026-12-26), the theme's is used */
    private static final boolean CUSTOM_ACCENT = false;

    /** the look now, or null: Kilowatch's own (no ccNC, or switched off) */
    static Theme now;
    private static volatile Theme read;      // the last one read, whether wanted or not
    private static volatile String readId = "";

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }

    static boolean wanted(Context c) { return prefs(c).getBoolean("ccncLook", true); }

    /** ccNC Home is installed (its theme could be read the last time) */
    static boolean installed(Context c) { return prefs(c).contains("ccncTheme"); }

    static void want(Context c, boolean on) {
        prefs(c).edit().putBoolean("ccncLook", on).apply();
        show(c);
    }

    /** UI thread: the look as last read (at a start, a built-in theme's colours before its pictures are in); true if it changed */
    static boolean show(Context c) {
        Theme t = null;
        if (wanted(c) && installed(c)) {
            t = read;
            if (t == null) t = builtIn(prefs(c).getString("ccncTheme", ""), prefs(c).getInt("ccncAccent", 0));
        }
        return use(t);
    }

    static boolean use(Theme t) {
        boolean changed = t != now;
        now = t;
        return (t == null ? Skin.clear() : Skin.set(t.accent, t.bg[2], t.light)) | changed;
    }

    private static volatile boolean lightNow;
    private static volatile long lightAt;

    /** ccNC's theme is a light one now, whether Kilowatch takes its look or not; asked at most twice a minute, never on the UI thread */
    static boolean light(Context c) {
        long at = android.os.SystemClock.uptimeMillis();
        if (lightAt != 0 && at - lightAt < 30000) return lightNow;
        Cursor q = null;
        try {
            q = c.getContentResolver().query(Uri.parse(AT + "theme"), null, null, null, null);
            String id = q != null && q.moveToFirst() ? q.getString(0) : null;
            if (id != null) lightNow = id.equals("auto") ? !night(c) : id.startsWith("pack.") ? Skin.lightPack(String.valueOf(pack(c, id.substring(5)))) : id.equals("day");
        } catch (Throwable ignored) {   // dark, as most of its themes are
        } finally { if (q != null) q.close(); }
        lightAt = at;
        return lightNow;
    }

    /** asks ccNC Home again, off the UI thread, then runs then (from that thread) if the look changed */
    static void refresh(final Context c, final Runnable then) {
        new Thread(new Runnable() { public void run() {
            try { if (ask(c)) then.run(); } catch (Throwable ignored) { }   // the look only: Kilowatch goes on as it is
        } }, "kilowatch-look").start();
    }

    private static synchronized boolean ask(Context c) {
        String[] chosen = new String[2];   // theme, font
        int accent = 0;
        Cursor q = null;
        boolean there = false;
        try {
            q = c.getContentResolver().query(Uri.parse(AT + "theme"), null, null, null, null);
            if (q != null && q.moveToFirst()) {
                there = true;
                chosen[0] = q.getString(0);
                if (CUSTOM_ACCENT) accent = q.getInt(1);
                int f = q.getColumnIndex("font");
                chosen[1] = f < 0 ? null : q.getString(f);
            }
        } finally { if (q != null) q.close(); }
        SharedPreferences p = prefs(c);
        if (!there) {
            if (!p.contains("ccncTheme")) return false;
            p.edit().remove("ccncTheme").remove("ccncAccent").apply();
            read = null; readId = "";
            return true;
        }
        String id = chosen[0] == null ? "" : chosen[0], font = chosen[1] == null ? "" : chosen[1];
        if (id.equals("auto")) id = night(c) ? "nebula" : "day";
        String json = id.startsWith("pack.") ? pack(c, id.substring(5)) : null, fontJson = font.isEmpty() ? null : pack(c, font);
        String key = id + "|" + accent + "|" + font + "|" + (json == null ? 0 : json.hashCode()) + "|" + (fontJson == null ? 0 : fontJson.hashCode()) + "|" + version(c);
        if (key.equals(readId) && read != null) return false;
        Theme t = json == null ? builtIn(id, accent) : fromPack(id.substring(5), json, accent);
        t.key = key;
        t.picture = picture(c, t);
        t.back = asset(c, "ccnc/chrome/back.png");
        t.home = asset(c, "ccnc/chrome/home.png");
        fonts(c, t, font, fontJson);
        p.edit().putString("ccncTheme", json == null ? id : t.light ? "day" : "nebula").putInt("ccncAccent", t.accent).apply();
        read = t; readId = key;
        return true;
    }

    static Theme builtIn(String id, int accent) {
        Object[] x = BUILT_IN[0];
        for (Object[] y : BUILT_IN) if (y[0].equals(id)) x = y;
        Theme t = new Theme();
        t.accent = accent != 0 ? accent : (Integer) x[1];
        for (int i = 0; i < 4; i++) t.bg[i] = (Integer) x[2 + i];
        t.glow1 = (Integer) x[6]; t.glow2 = (Integer) x[7]; t.shade = (Integer) x[8];
        t.light = x[0].equals("day");
        t.wall = x[9] == null ? null : "asset:ccnc/wallpaper/" + x[9] + ".jpg";
        return t;
    }

    private static Theme fromPack(String id, String json, int accent) {
        Theme t = builtIn(Skin.lightPack(json) ? "day" : "nebula", 0);
        int[] c = Skin.pack(json, new int[] { t.accent, t.bg[2] });
        t.accent = accent != 0 ? accent : 0xFF000000 | c[0];
        for (int i = 0; i < 4; i++) t.bg[i] = 0xFF000000 | (i == 2 ? c[1] : Skin.stop(json, i, t.bg[i]));
        String w = Skin.file(json, "wallpaper");
        t.wall = w == null ? null : "pack:" + id + "/" + w;
        return t;
    }

    private static String pack(Context c, String id) {
        Cursor q = null;
        try {
            q = c.getContentResolver().query(Uri.parse(AT + (id.equals("~usb") ? "userfont" : "packs")), null, null, null, null);
            while (q != null && q.moveToNext()) if (id.equals(q.getString(0)) || id.equals("~usb")) return q.getString(1);
        } catch (Throwable e) {
            // a pack that can't be read: ccNC's own look
        } finally { if (q != null) q.close(); }
        return null;
    }

    private static InputStream open(Context c, String what) throws Exception {
        if (what.startsWith("pack:")) return c.getContentResolver().openInputStream(Uri.parse(AT + "file/" + what.substring(5)));
        return c.createPackageContext(HOME, 0).getAssets().open(what.substring(6));
    }

    private static Bitmap asset(Context c, String path) { return bitmap(c, "asset:" + path, 1); }

    private static Bitmap bitmap(Context c, String what, int sample) {
        InputStream in = null;
        try {
            in = open(c, what);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            o.inSampleSize = sample;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable t) {   // not there, or no memory for it
            return null;
        } finally { if (in != null) try { in.close(); } catch (Throwable ignored) { } }
    }

    /** the wallpaper; one far bigger than the screen at half its size */
    private static Bitmap picture(Context c, Theme t) {
        if (t.wall == null) return null;
        InputStream in = null;
        int sample = 1;
        try {
            in = open(c, t.wall);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(in, null, o);
            while (o.outWidth / (sample * 2) >= 1920) sample *= 2;
        } catch (Throwable e) { return null; }
        finally { if (in != null) try { in.close(); } catch (Throwable ignored) { } }
        return bitmap(c, t.wall, sample);
    }

    /** the owner's font: a pack's, or ccNC's own for the car's make */
    private static void fonts(Context c, Theme t, String id, String json) {
        if (json != null) {
            String r = Skin.file(json, "regular"), s = Skin.file(json, "semibold"), n = Skin.file(json, "numeric");
            if (r != null) {
                t.regular = face(c, "pack:" + id + "/" + r, t.key);
                t.semibold = s == null ? t.regular : face(c, "pack:" + id + "/" + s, t.key);
                t.numeric = n == null ? t.regular : face(c, "pack:" + id + "/" + n, t.key);
            }
        }
        if (t.regular == null) {
            String dir = "asset:fonts/" + (kia() ? "kia" : "hyundai") + "/";
            t.regular = face(c, dir + "sans_regular.ttf", version(c));
            t.semibold = face(c, dir + "sans_semibold.ttf", version(c));
            t.numeric = face(c, dir + "numeric_regular.ttf", version(c));
        }
        if (t.regular == null) t.semibold = t.numeric = null;   // all or nothing: a mix looks worse than neither
        else {
            if (t.semibold == null) t.semibold = t.regular;
            if (t.numeric == null) t.numeric = t.regular;
        }
    }

    /** 4.4 makes typefaces from files only: copied into the cache once */
    private static Typeface face(Context c, String what, String key) {
        File f = new File(c.getCacheDir(), "face-" + Integer.toHexString((what + key).hashCode()) + ".ttf");
        try {
            if (f.length() == 0) {
                InputStream in = open(c, what);
                File part = new File(f.getPath() + ".part");
                FileOutputStream o = new FileOutputStream(part);
                try {
                    byte[] b = new byte[16384];
                    for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
                } finally { o.close(); in.close(); }
                if (!part.renameTo(f)) return null;
            }
            return Typeface.createFromFile(f);
        } catch (Throwable t) {
            f.delete();
            return null;
        }
    }

    private static String version(Context c) {
        try { return String.valueOf(c.getPackageManager().getPackageInfo(HOME, 0).versionCode); } catch (Throwable t) { return "0"; }
    }

    static String prop(String key) {
        try {
            Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, key);
            return v instanceof String ? (String) v : "";
        } catch (Throwable t) { return ""; }
    }

    /** as ccNC tells them apart (its Fonts.detectBrand) */
    private static boolean kia() {
        String own = prop("persist.sys.ccnc.brand"), product = prop("ro.build.product"), brand = prop("ro.product.brand").toLowerCase(java.util.Locale.US);
        if (own.equals("kia") || own.equals("hyundai")) return own.equals("kia");
        return product.startsWith("CVEV") || !product.startsWith("CEEV") && !product.startsWith("NEEV") && (brand.contains("kia") || brand.endsWith("kmc"));
    }

    private static Object screens;

    /** ccNC's Auto theme: day or night as the car's own screens decide it (its DayNight) */
    private static boolean night(Context c) {
        try {
            if (screens == null) screens = Class.forName("com.hkmc.setup.VideoSetupManager").getConstructor(Context.class).newInstance(c.getApplicationContext());
            Object m = screens;
            int dim = ((Number) m.getClass().getMethod("getDim").invoke(m)).intValue();
            if (dim == 1 || dim == 2) return dim == 2;
            return !(Boolean) m.getClass().getMethod("getIlluminateStatus").invoke(m);
        } catch (Throwable t) {
            int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
            return h < 7 || h >= 19;
        }
    }
}
