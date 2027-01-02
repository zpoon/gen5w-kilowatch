package com.nemesis.kilowatch.core;

/**
 * The car picture in the owner's colour (Nick, 2026-12-27; the makers' own colours 2026-12-28). The pictures are grey; a mask
 * (tools/car_masks.py) says where the paint is, and there the grey's light and shade go onto the colour. Glass, cabin, wheels and
 * lights stay as they are. The lists are the makers' own paints by name: Ioniq 5 and EV6 of 2022 to 2024, Ioniq 6 of 2023 to 2025. Nobody
 * publishes a screen value for them: these are matched by eye, as the paint looks in even daylight.
 */
public final class CarPaint {
    private CarPaint() { }

    private static final int SHINY = 0, MATTE = 1;

    public static final class Paint {
        /** saved in settings and backups: never change one */
        public final String id;
        public final String name;
        /** in daylight, opaque */
        public final int color;
        public final boolean matte;

        Paint(String id, String name, int color, int finish) { this.id = id; this.name = name; this.color = 0xFF000000 | color; matte = finish == MATTE; }
    }

    /** the picture as it comes */
    private static final Paint GRAY = new Paint("gray", "Gray", 0x6D6E70, SHINY);

    private static final Paint GRAVITY_GOLD = new Paint("gravity-gold", "Gravity Gold", 0xAA9F8C, MATTE);

    private static final Paint[] IONIQ5 = { GRAY,
        new Paint("atlas-white", "Atlas White", 0xECEEEE, SHINY),
        new Paint("cyber-gray", "Cyber Gray", 0x97999B, SHINY),
        new Paint("shooting-star", "Shooting Star", 0x74777A, MATTE),
        GRAVITY_GOLD,
        new Paint("phantom-black", "Phantom Black", 0x171A20, SHINY),
        new Paint("abyss-black", "Abyss Black", 0x0F1012, SHINY),
        new Paint("digital-teal", "Digital Teal", 0x1F5666, SHINY),
        new Paint("lucid-blue", "Lucid Blue", 0x3A5876, SHINY),
        new Paint("mystic-olive", "Mystic Olive", 0x50543F, SHINY) };

    private static final Paint[] EV6 = { GRAY,
        new Paint("snow-white", "Snow White Pearl", 0xEEEEEB, SHINY),
        new Paint("glacier", "Glacier", 0xD6D8D2, SHINY),
        new Paint("steel-gray", "Steel Gray", 0x8E959B, SHINY),
        new Paint("steel-matte", "Steel Matte Gray", 0x80868B, MATTE),   // Moonscape in some countries
        new Paint("interstellar-gray", "Interstellar Gray", 0x44484C, SHINY),
        new Paint("aurora-black", "Aurora Black", 0x121317, SHINY),
        new Paint("gravity-blue", "Gravity Blue", 0x1E3252, SHINY),
        new Paint("yacht-blue", "Yacht Blue", 0x1F6391, SHINY),
        new Paint("runway-red", "Runway Red", 0xA31F28, SHINY) };

    // the Niro EV's of 2020 to 2025 together: Graphite Gray is Interstellar Gray in America. The same ids as the EV6's where it's the same paint
    private static final Paint[] NIRO = { GRAY,
        new Paint("snow-white", "Snow White Pearl", 0xEEEEEB, SHINY),
        new Paint("steel-gray", "Steel Gray", 0x8E959B, SHINY),
        new Paint("interstellar-gray", "Graphite Gray", 0x44484C, SHINY),
        new Paint("aurora-black", "Aurora Black Pearl", 0x121317, SHINY),
        new Paint("gravity-blue", "Gravity Blue", 0x1E3252, SHINY),
        new Paint("mineral-blue", "Mineral Blue", 0x2C5A85, SHINY),
        new Paint("cityscape-green", "Cityscape Green", 0x46584F, SHINY),
        new Paint("runway-red", "Runway Red", 0xA31F28, SHINY) };

    // 2023 to 2025: the American cars' seven, and the two most sold elsewhere. Owners: Digital Green looks black but in the sun, Transmission Blue is
    // close to Nardo Gray, Biophilic Blue is taken for black
    private static final Paint[] IONIQ6 = { GRAY,
        new Paint("serenity-white", "Serenity White", 0xEDEEEC, SHINY),
        new Paint("curated-silver", "Curated Silver", 0xB3B6B7, SHINY),
        GRAVITY_GOLD,
        new Paint("transmission-blue", "Transmission Blue", 0x757E85, SHINY),
        new Paint("nocturne-gray", "Nocturne Gray", 0x4B4E52, SHINY),
        new Paint("onyx-black", "Onyx Black", 0x101114, SHINY),   // Abyss Black in other countries
        new Paint("digital-green", "Digital Green", 0x162D28, SHINY),
        new Paint("biophilic-blue", "Biophilic Blue", 0x172639, SHINY),
        new Paint("ultimate-red", "Ultimate Red", 0xAE1F25, SHINY) };

    /** the choices for a picture (DashView.carFile) */
    public static Paint[] list(String carFile) {
        if (carFile.endsWith("plain.png")) return new Paint[] { GRAY };   // nobody's car: nobody's paints
        if (carFile.endsWith("niro.png")) return NIRO;
        return carFile.endsWith("ev6.png") ? EV6 : carFile.endsWith("ioniq6.png") ? IONIQ6 : IONIQ5;
    }

    /** which one an id is; anything not in the list is the picture as it comes */
    public static int index(Paint[] list, String id) {
        for (int i = 1; i < list.length; i++) if (list[i].id.equals(id)) return i;
        return 0;
    }

    /** the app's light is dimmer than day: a white car shouldn't glare at night */
    private static final float DAY = 0.85f;

    /**
     * Paints car (ARGB, not premultiplied) in place. mask: the same size, any of its colour channels 0-255.
     * base: how bright the bonnet is in the picture; a pixel that bright gets the colour as it is, in the app's light.
     */
    public static void paint(int[] car, int[] mask, Paint paint, float base) {
        float r = (paint.color >> 16 & 255) * DAY, g = (paint.color >> 8 & 255) * DAY, b = (paint.color & 255) * DAY;
        // a dark colour hides the shape, and a black car would be gone on a dark page, so its lights are lifted; a light one shows every shadow anyway
        float dark = Math.max(0, 1 - (0.299f * r + 0.587f * g + 0.114f * b) / 90f);
        for (int i = 0; i < car.length; i++) {
            int m = mask[i] >> 8 & 255, p = car[i];
            if (m == 0 || p >>> 24 == 0) continue;
            float pr = p >> 16 & 255, pg = p >> 8 & 255, pb = p & 255;
            float k = (0.299f * pr + 0.587f * pg + 0.114f * pb) / base;
            if (paint.matte && k > 0.8f) k = 0.8f + (k - 0.8f) * 0.6f + 0.08f * Math.min(1, (k - 0.8f) / 0.2f);   // no bright spots, the bonnet as it was
            float shade = Math.min(k, 1.18f), shine = 14 * Math.max(0, 2 * dark - 1) * Math.min(1, k) + dark * (26 * Math.max(0, k - 0.72f) + 60 * Math.max(0, k - 1.02f));
            float a = m / 255f;
            car[i] = p & 0xFF000000 | mix(pr, r * shade + shine, a) << 16 | mix(pg, g * shade + shine, a) << 8 | mix(pb, b * shade + shine, a);
        }
    }

    /** how hard a car in this paint is to tell from the page, 0-1: a dark one on a dark page, a light one on a light theme */
    public static float need(Paint paint, boolean lightPage) {
        float l = (0.299f * (paint.color >> 16 & 255) + 0.587f * (paint.color >> 8 & 255) + 0.114f * (paint.color & 255)) * DAY;
        return Math.max(0, Math.min(1, lightPage ? (l - 140) / 50 : (62 - l) / 44));
    }

    private static int mix(float from, float to, float a) { return Math.max(0, Math.min(255, Math.round(from + (to - from) * a))); }

    /** how bright the bonnet is: the middle of its pixels (the same place in every picture) */
    public static float base(int[] car, int w) {
        int[] n = new int[256];
        int all = 0;
        for (int y = 100; y < 250; y += 2) for (int x = 40; x < 140; x += 2) {
            int p = car[y * w + x];
            n[(int) (0.299f * (p >> 16 & 255) + 0.587f * (p >> 8 & 255) + 0.114f * (p & 255))]++; all++;
        }
        int seen = 0;
        for (int i = 0; i < 256; i++) { seen += n[i]; if (seen * 2 >= all) return Math.max(1, i); }
        return 255;
    }
}
