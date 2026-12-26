package com.nemesis.kilowatch.core;

/**
 * Another app's theme on Kilowatch's own colours (ccNC's, read by CcncLook): its accent in place of
 * the cyan, and its background's hue on every dark surface. A surface keeps its brightness, so
 * text on it stays as readable as before; an accent too dark to read is lightened. Colours that mean
 * something (green, amber, red, the energy colours) keep their hue. In a light theme it's all turned
 * round: light surfaces, dark text, and the colours darkened until they read. Used from the UI thread.
 */
public final class Skin {
    private Skin() {}

    /** Kilowatch's cyan, as it's drawn and as it glows */
    private static final int CYAN = 0x5CD3F2, CYAN_GLOW = 0x3DC4E6;
    /** dark surfaces tinted with the cyan: something chosen, or a button that's off */
    private static final int[] CHOSEN = { 0x18303A, 0x15303B, 0x2A5867, 0x1F4552, 0x2A4A57, 0x5E7A85 };
    /** the lightest surface text sits on: an accent must be 7:1 on it */
    private static final int LIGHTEST = 0x18303A;

    /** the shade behind a sheet stays dark in a light theme, and so does what's written on a coloured button until it's turned to white */
    private static final int SHADE = 0x040A0E, ON_ACCENT = 0x06161C, ON_AMBER = 0x1A1206, ON_PILL = 0x0B1218;
    /** light themes: text and colours at most this bright, 7:1 on the darkest of the light surfaces */
    private static final double INK = 0.054;

    /** light themes: a coloured bar at most this bright, 3:1 against a light surface */
    private static final double SHOWS = 0.25;

    private static boolean on, light;
    private static int accent, ground, full;
    private static final int[] keys = new int[256], vals = new int[256];

    /** accent and background as 0xRRGGBB (any alpha is ignored); true if something changed */
    public static boolean set(int accentColor, int background) { return set(accentColor, background, false); }

    public static boolean set(int accentColor, int background, boolean lightTheme) {
        int a = accentColor & 0xFFFFFF, g = background & 0xFFFFFF;
        if (on && full != a) on = false;   // two accents can read the same once darkened
        a = !lightTheme ? readable(a) : luminance(a) > INK ? like(a, INK) : a;
        if (on && a == accent && g == ground && light == lightTheme) return false;
        on = true; accent = a; ground = g; light = lightTheme; full = accentColor & 0xFFFFFF;
        forget();
        return true;
    }

    public static boolean clear() {
        if (!on) return false;
        on = light = false;
        forget();
        return true;
    }

    public static boolean on() { return on; }
    public static boolean light() { return light; }

    private static void forget() { java.util.Arrays.fill(keys, -1); }

    /** a colour of Kilowatch's as the theme has it, with its own alpha */
    public static int map(int c) {
        if (!on) return c;
        int rgb = c & 0xFFFFFF, i = (rgb * 0x9E3779B1) >>> 24;
        if (keys[i] != rgb) { vals[i] = themed(rgb); keys[i] = rgb; }
        return (c & 0xFF000000) | vals[i];
    }

    /** the same for what isn't text (a ring, a bar, a glow): in a light theme the accent as it is, not darkened to read */
    public static int fill(int c) {
        int rgb = c & 0xFFFFFF;
        if (!on || !light) return map(c);
        if (rgb == CYAN || rgb == CYAN_GLOW) return c & 0xFF000000 | full;
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255, most = Math.max(r, Math.max(g, b)), least = Math.min(r, Math.min(g, b));
        if (most - least >= 0x50 && luminance(c) > SHOWS) return c & 0xFF000000 | like(rgb, SHOWS);   // amber, green, the energy colours: to stand out, not to read
        return map(c);
    }

    private static int themed(int c) {
        if (c == CYAN || c == CYAN_GLOW) return accent;
        if (light) return inLight(c);
        for (int x : CHOSEN) if (c == x) return like(accent, luminance(c));
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
        // the surfaces: dark, and leaning to blue
        if (b > r && b >= g && b < 0x70) return like(ground, luminance(c));
        return c;
    }

    private static int inLight(int c) {
        if (c == SHADE || c == 0) return c;
        if (c == ON_ACCENT || c == ON_AMBER || c == ON_PILL) return 0xFFFFFF;
        for (int x : CHOSEN) if (c == x) return like(accent, c == 0x5E7A85 ? 0.2 : 0.78);
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255, most = Math.max(r, Math.max(g, b)), least = Math.min(r, Math.min(g, b));
        double l = luminance(c);
        if (b > r && b >= g && b < 0x70) return like(0xF4F6F8, b > 0x3C ? 0.7 : Math.min(0.96, 0.84 + l * 5));   // surfaces; a button a step darker
        if (most - least < 0x50) return like(0x5B6873, l > 0.3 ? 0.012 + Math.max(0, 0.93 - l) * 0.12 : 0.45);   // text; a faint line
        return l > INK ? like(c, INK) : c;
    }

    /** { accent, background } of a ccNC theme pack's theme.json, or those of t where it has none */
    public static int[] pack(String json, int[] t) {
        int[] out = t.clone();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"accent\"\\s*:\\s*\"#(?:[0-9A-Fa-f]{2})?([0-9A-Fa-f]{6})\"").matcher(json);
        if (m.find()) out[0] = Integer.parseInt(m.group(1), 16);
        m = java.util.regex.Pattern.compile("\"background\"\\s*:\\s*\\[([^\\]]*)\\]").matcher(json);
        if (m.find()) {
            String[] c = m.group(1).split(",");
            m = java.util.regex.Pattern.compile("#(?:[0-9A-Fa-f]{2})?([0-9A-Fa-f]{6})\"").matcher(c[Math.min(2, c.length - 1)]);
            if (m.find()) out[1] = Integer.parseInt(m.group(1), 16);
        }
        return out;
    }

    /** one of a pack's four background colours, or or */
    public static int stop(String json, int i, int or) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"background\"\\s*:\\s*\\[([^\\]]*)\\]").matcher(json);
        if (!m.find()) return or;
        String[] c = m.group(1).split(",");
        m = java.util.regex.Pattern.compile("#(?:[0-9A-Fa-f]{2})?([0-9A-Fa-f]{6})\"").matcher(i < c.length ? c[i] : "");
        return m.find() ? Integer.parseInt(m.group(1), 16) : or;
    }

    public static boolean lightPack(String json) { return java.util.regex.Pattern.compile("\"light\"\\s*:\\s*true").matcher(json).find(); }

    /** a file named in theme.json ("wallpaper", or a font's weight), or null; never outside the pack */
    public static String file(String json, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"\\\\]+\\.(?:jpe?g|png|webp|ttf|otf))\"", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(json);
        return m.find() && !m.group(1).contains("..") && !m.group(1).startsWith("/") ? m.group(1) : null;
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
