package com.nemesis.kilowatch.core;

/**
 * Another app's theme on Kilowatch's own colours (ccNC's, read by CcncLook): its accent in place of
 * the cyan, and its background's hue on every dark surface. A surface keeps its brightness, so
 * text on it stays as readable as before; an accent too dark to read is lightened. Colours that mean
 * something (green, amber, red, the energy colours) never change. Only dark themes are followed: with a
 * light one, Kilowatch stays dark and takes the accent. Used from the UI thread.
 */
public final class Skin {
    private Skin() {}

    /** Kilowatch's cyan, as it's drawn and as it glows */
    private static final int CYAN = 0x5CD3F2, CYAN_GLOW = 0x3DC4E6;
    /** dark surfaces tinted with the cyan: something chosen, or a button that's off */
    private static final int[] CHOSEN = { 0x18303A, 0x15303B, 0x2A5867, 0x1F4552, 0x2A4A57, 0x5E7A85 };
    /** the lightest surface text sits on: an accent must be 7:1 on it */
    private static final int LIGHTEST = 0x18303A;

    private static boolean on;
    private static int accent, ground;
    private static final int[] keys = new int[256], vals = new int[256];

    /** accent and background as 0xRRGGBB (any alpha is ignored); true if something changed */
    public static boolean set(int accentColor, int background) {
        int a = readable(accentColor & 0xFFFFFF), g = background & 0xFFFFFF;
        if (on && a == accent && g == ground) return false;
        on = true; accent = a; ground = g;
        forget();
        return true;
    }

    public static boolean clear() {
        if (!on) return false;
        on = false;
        forget();
        return true;
    }

    public static boolean on() { return on; }

    private static void forget() { java.util.Arrays.fill(keys, -1); }

    /** a colour of Kilowatch's as the theme has it, with its own alpha */
    public static int map(int c) {
        if (!on) return c;
        int rgb = c & 0xFFFFFF, i = (rgb * 0x9E3779B1) >>> 24;
        if (keys[i] != rgb) { vals[i] = themed(rgb); keys[i] = rgb; }
        return (c & 0xFF000000) | vals[i];
    }

    private static int themed(int c) {
        if (c == CYAN || c == CYAN_GLOW) return accent;
        for (int x : CHOSEN) if (c == x) return like(accent, luminance(c));
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
        // the surfaces: dark, and leaning to blue
        if (b > r && b >= g && b < 0x70) return like(ground, luminance(c));
        return c;
    }

    /** { accent, background } of a ccNC theme pack's theme.json, or those of t where it has none; a light pack gives only its accent */
    public static int[] pack(String json, int[] t) {
        int[] out = t.clone();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"accent\"\\s*:\\s*\"#(?:[0-9A-Fa-f]{2})?([0-9A-Fa-f]{6})\"").matcher(json);
        if (m.find()) out[0] = Integer.parseInt(m.group(1), 16);
        if (java.util.regex.Pattern.compile("\"light\"\\s*:\\s*true").matcher(json).find()) return out;
        m = java.util.regex.Pattern.compile("\"background\"\\s*:\\s*\\[([^\\]]*)\\]").matcher(json);
        if (m.find()) {
            String[] c = m.group(1).split(",");
            m = java.util.regex.Pattern.compile("#(?:[0-9A-Fa-f]{2})?([0-9A-Fa-f]{6})\"").matcher(c[Math.min(2, c.length - 1)]);
            if (m.find()) out[1] = Integer.parseInt(m.group(1), 16);
        }
        return out;
    }

    /** the hue of h (grey stays grey), as bright as asked */
    static int like(int h, double lum) {
        double r = lin(h >> 16 & 255), g = lin(h >> 8 & 255), b = lin(h & 255), l = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        if (l < 1e-6) { r = g = b = l = 1; }
        double k = lum / l, most = Math.max(r, Math.max(g, b)) * k;
        if (most > 1) {   // that bright in this hue doesn't exist: towards white
            double t = (1 - lum) / (most - lum);
            return pack(lum + (r * k - lum) * t, lum + (g * k - lum) * t, lum + (b * k - lum) * t);
        }
        return pack(r * k, g * k, b * k);
    }

    /** lightened until it reads on the lightest surface */
    static int readable(int c) {
        double need = 7.1 * (luminance(LIGHTEST) + 0.05) - 0.05;
        return luminance(c) >= need ? c : like(c, need);
    }

    public static double luminance(int c) {
        return 0.2126 * lin(c >> 16 & 255) + 0.7152 * lin(c >> 8 & 255) + 0.0722 * lin(c & 255);
    }

    private static double lin(int v) {
        double x = v / 255.0;
        return x <= 0.04045 ? x / 12.92 : Math.pow((x + 0.055) / 1.055, 2.4);
    }

    private static int pack(double r, double g, double b) { return srgb(r) << 16 | srgb(g) << 8 | srgb(b); }

    private static int srgb(double x) {
        x = Math.max(0, Math.min(1, x));
        return (int) Math.round(255 * (x <= 0.0031308 ? x * 12.92 : 1.055 * Math.pow(x, 1 / 2.4) - 0.055));
    }
}
