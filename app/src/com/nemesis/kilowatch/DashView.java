package com.nemesis.kilowatch;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.widget.EditText;

import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.FullCharge;
import com.nemesis.kilowatch.core.TimeOfUse;
import com.nemesis.kilowatch.core.CarPower;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.Qr;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.PackSize;
import com.nemesis.kilowatch.core.Drives;
import com.nemesis.kilowatch.core.Style;
import com.nemesis.kilowatch.core.Power;
import com.nemesis.kilowatch.core.Precondition;
import com.nemesis.kilowatch.core.Racer;
import com.nemesis.kilowatch.core.Trips;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/**
 * The whole app is drawn here at 1920x720 (the head unit's screen) and scaled to the
 * view: a rail on the left (Charging, Plan, History, Remote, Signals) and the page.
 * Only the Plan page's "Send" (after the owner allowed changes) sends anything to the car,
 * through CarWriter.
 */
final class DashView extends View {
    static final int W = 1920, H = 720;
    static final int CYAN = 0xFF5CD3F2, AMBER = 0xFFF5B550, BLUE = 0xFF8FC0DA, GREY = 0xFFB4C0CA, GREEN = 0xFF5FD69C;
    static final int TEXT = 0xFFF4F8FB, DIM = 0xFFD0D9E1, LINE = 0xFF334656;

    volatile String exportMsg;

    /** every colour goes through the theme (core/Skin); gradients take theirs through sk() */
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG) {   // dithered: dark gradients show bands otherwise
        @Override public void setColor(int color) { super.setColor(plain ? color : inked ? com.nemesis.kilowatch.core.Skin.map(color) : sk(color)); }
        @Override public void setTextSize(float size) { super.setTextSize(grown(size)); }
        @Override public void setShadowLayer(float radius, float dx, float dy, int color) { super.setShadowLayer(radius, dx, dy, sk(color)); }
    };
    /** between ccNC's bars the plain pages come out smaller: their small text is drawn larger, so it's 24 px on the screen there too */
    private float least;            // the smallest size on this page, as drawn (0: any)
    private float grown(float size) { return size >= least + 8 ? size : Math.max(size, least + (size - 24) * (size > 26 ? 0.65f : 0.2f)); }
    private static int sk(int color) { return com.nemesis.kilowatch.core.Skin.fill(color); }
    private boolean inked, plain;   // the colour being set is text's, or has text on it; or isn't the theme's at all (a QR code)

    /** the ccNC look: its font in the owner's choice, and the bars it comes with */
    private final CcncBar bar = new CcncBar(this);
    CcncBar.Nav nav;                // what the bars can do outside Kilowatch; null in the preview
    private boolean framed;         // this frame is drawn between ccNC's bars, on its background
    private boolean roomy;          // and this page has a layout of its own there (chargingCcnc, planCcnc), in the screen's own pixels
    private float dimNow = -1;      // how much the wallpaper is dimmed: less behind the roomy pages, eased from one to the other
    private Shader wash, glowA, glowB, shade;
    private int washW, washH;
    /** what the bar's back does here: the open sheet's or page's own way back (null: to the Charging page, then out) */
    private Runnable wayBack;
    Runnable lookChanged;           // MainActivity: full screen or not
    private boolean inSheet;

    Typeface plain() { return regular; }
    Typeface strong() { return medium; }
    float squeeze() { return squeeze; }
    boolean clock24() { return android.text.format.DateFormat.is24HourFormat(getContext()); }
    boolean bluetooth() {
        try { return android.provider.Settings.Global.getInt(getContext().getContentResolver(), "bluetooth_on", 0) != 0; } catch (Throwable t) { return false; }
    }

    /** a tap target of the bars, in the view's own pixels */
    void barHit(float l, float t, float rr, float b, Runnable run) {
        hits.add(new Hit(new RectF((l - ox) / scale, (t - oy) / scale, (rr - ox) / scale, (b - oy) / scale), run));
    }

    /** a tab's icon in the bottom row */
    void tab(Canvas to, int which, float x, float y, float k, boolean on) {
        Canvas was = c;
        c = to;
        c.save(); c.translate(x, y); c.scale(k, k);
        solid(which, on ? TEXT : com.nemesis.kilowatch.core.Skin.light() ? tint(TEXT, 0x99) : tint(TEXT, 0x80));
        c.restore();
        c = was;
    }

    /** the way back from here, as the bar's back (and the car's own Back) does; false: nothing left to close */
    boolean back() {
        Runnable r = wayBack;
        if (race != null) race = null;
        else if (r != null) r.run();
        else if (page != 0) go(0);
        else return false;
        invalidate();
        return true;
    }

    /** another look (CcncLook): the kept gradients are made again in its colours */
    void look() { CcncLook.show(getContext()); restyle(); }

    void restyle() {
        CcncLook.Theme t = CcncLook.now;
        boolean own = t == null || t.regular == null;
        light = own ? LIGHT : t.numeric; regular = own ? REGULAR : t.regular; medium = own ? MEDIUM : t.semibold;
        squeeze = 1;
        if (!own) {
            Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
            String[] say = { "Charging status 6.6 kW, Last 10 minutes, Usual departure 7:40 AM 0123456789", "charges at plug-in" };
            Typeface[] a = { REGULAR, MEDIUM, LIGHT }, b = { regular, medium, light };
            m.setTextSize(100);
            for (int i = 0; i < 3; i++) for (String s : say) {
                m.setTypeface(a[i]); float was = m.measureText(s);
                m.setTypeface(b[i]); squeeze = Math.min(squeeze, was / m.measureText(s));
            }
            squeeze = Math.max(0.75f, squeeze * 0.98f);
        }
        p.setTextScaleX(squeeze);
        wash = null;
        bg = glow = platform = railShader = energyGlow = null;
        cardShaders.clear(); sheetShaders.clear();
        shownKey = Integer.MIN_VALUE; transAt = 0;   // no slide between two looks
        invalidate();
    }

    private static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL), REGULAR = Typeface.create("sans-serif", Typeface.NORMAL),
        MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private Typeface light = LIGHT, regular = REGULAR, medium = MEDIUM;
    /** ccNC's font is wider than the one the pages are laid out for: drawn this much narrower, so nothing runs out of its place */
    private float squeeze = 1;
    private final RectF r = new RectF();
    private final Path path = new Path();
    private float scale = 1, ox, oy;
    // The view is wider than 1920x720 once the car's top bar takes its share of the height: the
    // drawing is scaled to the height and lw is the view's width at that scale. The pages use
    // the extra width E (their right-hand cards reach further, right-aligned items move with
    // them); the rail keeps its size. hx: how far the tap targets being added are shifted (shift).
    private float lw = W, E, hx;

    /** draws what follows x further right (undone with c.restore() and unshift) */
    private void shift(float x) { c.save(); c.translate(x, 0); hx += x; }
    private void unshift(float x) { c.restore(); hx -= x; }

    DashView(Context c) {
        super(c);
        useHardware(c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("hwDraw", true));
        pixelMode = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("pixelMode", false);
        restyle();
    }

    /**
     * Hardware drawing (the GPU) by default, for smooth transitions and animations; software
     * drawing as a fallback (Settings > Diagnostics) if a unit draws something wrong. 4.4's
     * hardware renderer ignores shadow layers on shapes (text keeps them), so shape glows are
     * drawn as soft halos there instead (glowRect, glowArc).
     */
    void useHardware(boolean on) {
        setLayerType(on ? LAYER_TYPE_NONE : LAYER_TYPE_SOFTWARE, null);
    }

    /** a soft halo around a rounded rectangle, drawn before it: rings fading outwards */
    private void glowRect(RectF box, float radius, float spread, int color) {
        if (!c.isHardwareAccelerated()) { p.setShadowLayer(spread, 0, 0, color); return; }
        int a0 = color >>> 24;
        RectF g = new RectF();
        for (int i = 3; i >= 1; i--) {
            float d = spread * i / 3f;
            g.set(box.left - d, box.top - d, box.right + d, box.bottom + d);
            p.setColor(tint(color, a0 * (4 - i) / 10));
            c.drawRoundRect(g, radius + d, radius + d, p);
        }
    }

    /** the same for the battery ring's arc: wider, fainter strokes under it */
    private void glowArc(RectF box, float start, float sweep, float width, float spread, int color) {
        if (!c.isHardwareAccelerated()) { p.setShadowLayer(spread, 0, 0, color); return; }
        int a0 = color >>> 24;
        for (int i = 3; i >= 1; i--) {
            p.setStrokeWidth(width + spread * i * 2 / 3f);
            p.setColor(tint(color, a0 * (4 - i) / 12));
            c.drawArc(box, start, sweep, false, p);
        }
        p.setStrokeWidth(width);
    }

    // ---------------------------------------------------------------- drawing helpers

    /*
     * Gradients are made once and kept. Android 4.4's hardware renderer turns a gradient into a
     * texture per shader object, so a new one on every frame made a new texture every frame; on a
     * car (2026-12-21) a frame now and then came out with the background's round glow far too
     * bright, a light patch over the page for a frame or two.
     */
    private Shader bg, glow, platform, railShader;
    private int bgAccent, platformColor;
    private float bgE = -1;
    private final java.util.HashMap<String, Shader> cardShaders = new java.util.HashMap<String, Shader>();

    private void card(float l, float t, float rr, float b) {
        r.set(l, t, rr, b);
        p.setStyle(Paint.Style.FILL);
        if (framed) { glassy(r); return; }
        String key = (int) l + "," + (int) t + "," + (int) rr + "," + (int) b;
        Shader g = cardShaders.get(key);
        if (g == null) {
            if (cardShaders.size() > 160) cardShaders.clear();
            cardShaders.put(key, g = new LinearGradient(l, t, rr, b, sk(0xEB1C2A37), sk(0xEB0F171F), Shader.TileMode.CLAMP));
        }
        p.setShader(g);
        c.drawRoundRect(r, 18, 18, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(LINE);
        c.drawRoundRect(r, 18, 18, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** ccNC's card: the wallpaper shows through, darkened enough for the text on it, with a thin light edge */
    private void glassy(RectF o) {
        boolean day = com.nemesis.kilowatch.core.Skin.light();
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        p.setColor(day ? 0xE6172029 : roomy && !inSheet ? 0x8C2A343D : 0xB8172029);
        c.drawRoundRect(o, 24, 24, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f);
        p.setColor(day ? 0x26203040 : 0x24FFFFFF);
        c.drawRoundRect(o, 24, 24, p);
        p.setStyle(Paint.Style.FILL);
    }

    private float text(String s, float x, float y, float size, int color, Typeface tf, Paint.Align a) {
        if (words != null) return word(s, x, y, size, color, tf, a);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(size);
        inked = true; p.setColor(color); inked = false;
        p.setTypeface(tf);
        p.setTextAlign(a);
        c.drawText(s, x, y, p);
        return p.measureText(s);
    }

    private void label(String s, float x, float y) {
        text(s, x, y, 26, DIM, medium, Paint.Align.LEFT);
    }

    private Canvas c;

    // ---------------------------------------------------------------- touch targets, rebuilt every frame

    private static final class Hit {
        final RectF r;
        final Runnable run;
        boolean repeat;   // held down, it goes on (a stepper's - and +)
        Hit(RectF r, Runnable run) { this.r = r; this.run = run; }
    }

    private final List<Hit> hits = new ArrayList<Hit>();

    private void hit(float l, float t, float rr, float b, Runnable run) {
        hits.add(new Hit(new RectF(l + hx, t, rr + hx, b), run));
        if (rr - l > 1500) cover(l, t, rr, b);   // a sheet's shade
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (race != null && !(pixelMode && parkedNow())) race = null;   // out of Park: over, and the plain screen
        if (pixels()) drawPixels(canvas); else drawAll(canvas);
    }

    // ---------------------------------------------------------------- something for whoever keeps tapping the bolt

    /** the size of a block, in the view's own pixels */
    private static final int BLOCK = 5;
    boolean pixelMode;              // package-visible for the preview
    private int boltTaps;
    private long boltAt;
    private Bitmap small;
    private Typeface pixelFont;
    private final Paint blocks = new Paint();
    private final Matrix at = new Matrix();
    private final float[] pt = new float[4];
    private List<Word> words;       // while the small picture is drawn: the text for on top of it

    private static final class Word {
        String s; float x, y, size, width; int color; Paint.Align a;
    }

    /** in Park, or with the car off: while driving the screen is the plain one */
    private static boolean still() {
        Snapshot s = Monitor.latest;
        return s == null || s.park || !s.carOn;
    }

    private boolean pixels() { return pixelMode && still(); }

    void boltTapped() {
        long t = SystemClock.uptimeMillis();
        boltTaps = t - boltAt < 1200 ? boltTaps + 1 : 1;
        boltAt = t;
        if (boltTaps < 7 || !still()) return;
        boltTaps = 0;
        pixelMode = !pixelMode;
        prefs().edit().putBoolean("pixelMode", pixelMode).apply();
        if (pixelMode) {
            List<String> l = new ArrayList<String>();
            l.add("Tap the car to race it. Seven more taps go back.");
            show("Insert coin", l, 5000);
        }
    }

    /** everything but the text drawn small and blown up into blocks, then the text over it in a pixel font */
    private void drawPixels(Canvas canvas) {
        int w = (getWidth() + BLOCK - 1) / BLOCK, h = (getHeight() + BLOCK - 1) / BLOCK;
        if (small == null || small.getWidth() != w || small.getHeight() != h) {
            small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            small.setDensity(Bitmap.DENSITY_NONE);   // never resized to the screen's density
        }
        List<Word> l = words = new ArrayList<Word>();
        qrAt = null;
        p.setAntiAlias(false);
        try {
            Canvas tiny = new Canvas(small);
            tiny.scale(1f / BLOCK, 1f / BLOCK);
            drawAll(tiny);
        } finally { words = null; p.setAntiAlias(true); }
        canvas.save();
        canvas.scale(BLOCK, BLOCK);   // scaled this way 4.4's GPU keeps the edges hard; a scaled destination it smooths
        blocks.setFilterBitmap(false);
        canvas.drawBitmap(small, 0, 0, blocks);
        canvas.restore();
        if (pixelFont == null) {
            try { pixelFont = Typeface.createFromAsset(getContext().getAssets(), "vt323.ttf"); } catch (RuntimeException e) { pixelFont = medium; }
        }
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setTypeface(pixelFont);
        for (Word o : l) {
            float z = o.size * 1.3f;   // a small font for its size: this makes its capitals as tall as the plain one's
            p.setTextSize(z);
            // never wider than the layout was made for; in steps, as each letter's width is rounded to whole pixels
            for (int i = 0; i < 20 && p.measureText(o.s) > o.width * 1.02f; i++) p.setTextSize(z *= 0.97f);
            p.setColor(o.color); p.setTextAlign(o.a);
            canvas.drawText(o.s, o.x, o.y, p);
        }
        if (qrAt != null) qrCode(canvas, qrAt[0], qrAt[1], qrAt[2]);
    }

    /** icons drawn by hand, a character a block: the bolt, the five of the rail (by page number), the Energy page's four */
    private static final String[][] SPRITE = {
        { "....##", "...##.", "..##..", ".#####", "...##.", "..##..", ".##...", "##...." },
        { "###.###", "#.#.#.#", "###.###", ".......", "###.###", "#.#.#.#", "###.###" },
        { "..###..", ".#...#.", "#..#..#", "#..##.#", "#.....#", ".#...#.", "..###.." },
        { ".....##", ".....##", "..##.##", "..##.##", "....###", "##.####", "##.####", "#######" },
        { "..#.#..", ".#####.", "###.###", ".#...#.", "###.###", ".#####.", "..#.#.." },
        { "....###", "...#...", "..#....", "#######", "..#....", "...#...", "....###" },
        { "..####..", ".#.##.#.", "#..##..#", "########", "########", "#..##..#", ".#.##.#.", "..####.." },
        { "..#..#..", "#..##..#", ".#.##.#.", "..####..", "..####..", ".#.##.#.", "#..##..#", "..#..#.." },
        { ".#.#.#.", "#######", ".#...#.", "##.#.##", ".#...#.", "#######", ".#.#.#." },
        { ".######.", "##....##", "#.#.#..#", "#.#.#..#", "#.#.#..#", "##....##", ".######." },
    };

    /** one of them centred at x, y, on the blocks' own grid */
    private void sprite(int i, float x, float y, int color) {
        String[] q = SPRITE[i];
        float b = BLOCK / scale;
        c.getMatrix(at);
        pt[0] = x; pt[1] = y; pt[2] = pt[3] = 0;
        at.mapPoints(pt);
        float l = x + (Math.round(pt[0] - q[0].length() / 2f) - pt[0]) * b, t = y + (Math.round(pt[1] - q.length / 2f) - pt[1]) * b;
        p.setStyle(Paint.Style.FILL); p.setColor(color);
        for (int a = 0; a < q.length; a++) for (int k = 0; k < q[a].length(); k++)
            if (q[a].charAt(k) == '#') c.drawRect(l + k * b, t + a * b, l + (k + 1) * b, t + (a + 1) * b, p);
    }

    // ---------------------------------------------------------------- the pixel car, tapped: a race (core/Racer)

    Racer race;                     // null: none (package-visible for the preview)
    private long raceAt, raceOver;
    private boolean raceBest;
    private static final float ROAD = 190, LANE_H = 112;   // four lanes, 190 to 638

    /** as still(), and only on a reading of the last seconds: nothing here while the car may be moving */
    private static boolean parkedNow() {
        Snapshot s = Monitor.latest;
        return s != null && still() && Math.abs(System.currentTimeMillis() - s.time) < 10000;
    }

    private void newRace() {
        if (!parkedNow()) return;
        Sessions.Session cur = Monitor.sessions == null ? null : Monitor.sessions.current();
        race = new Racer(cur == null ? 0 : cur.kwh, lw, SystemClock.uptimeMillis());
        raceAt = 0;
        raceBest = false;
        popupTitle = null;
    }

    private String raced(float metres) {
        Snapshot s = Monitor.latest;
        boolean mi = s != null && s.miles;
        return String.format(java.util.Locale.US, mi ? "%.2f mi" : "%.2f km", metres / (mi ? 1609.344f : 1000));
    }

    private static int laneAt(float y) { return (int) Math.floor((y - ROAD) / LANE_H); }

    // the car from above, front to the right: its upper half, mirrored for the lower one. 0 body, 1 glass, 2 roof, 3 lamps, 4 tail lamps, 5 its shade
    private static final String[] RACER = {
        "..........................00............",
        "....55555555555555555555555055555.......",
        "..500000000000000000000000000000000055..",
        ".4000000000000000000000000000000000003..",
        ".40001111111111111111111110000000000003.",
        "500011022222222222222201111100000000003.",
        "5001110222222222222222011111000000000000",
        "5001110222222222222222011111000000000000",
        "5001110222222222222222011111000000000000",
    };
    private static final String[] ELECTRON = { "....00", "...00.", "..00..", ".00000", "...00.", "..00..", ".00...", "00...." };
    private static final String[] CONE = { "....00....", "....00....", "...0000...", "...1111...", "..111111..", "..000000..", ".00000000.", ".11111111.", "0000000000", "0000000000" };
    private static final String[] SHOP = {   // a charger beside the road
        ".000000.", "0000000011..", "0222222001.1", "0222222001.1", "0000000001.1", "0003300001.1", "0033000001.1", "0003300001.1", "0030000001.1", "00000000011.", "00000000....", "00000000....",
    };

    /** a picture in blocks with its middle at x, y; a digit is one of the colours; mirrored: its rows again below, last first */
    private void art(String[] q, float x, float y, boolean mirrored, int... colors) {
        float b = BLOCK / scale;
        int rows = mirrored ? q.length * 2 - 1 : q.length;
        float l = Math.round(x / b - q[q.length - 1].length() / 2f) * b, t = Math.round(y / b - rows / 2f) * b;
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        for (int a = 0; a < rows; a++) {
            String o = q[a < q.length ? a : rows - 1 - a];
            for (int k = 0; k < o.length();) {
                char ch = o.charAt(k);
                int from = k;
                while (k < o.length() && o.charAt(k) == ch) k++;
                if (ch == '.') continue;
                p.setColor(colors[ch - '0']);
                c.drawRect(l + from * b, t + a * b, l + k * b, t + (a + 1) * b, p);
            }
        }
    }

    private void block(float l, float t, float rr, float b, int color) {
        p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(color);
        c.drawRect(l, t, rr, b, p);
    }

    private void race() {
        final Racer g = race;
        long now = SystemClock.uptimeMillis();
        if (g.phase == Racer.RUN) g.step(raceAt == 0 ? 0 : (now - raceAt) / 1000f);
        raceAt = now;
        if (g.phase == Racer.OVER && raceOver == 0) {
            raceOver = now;
            raceBest = g.metres > prefs().getFloat("racerBest", 0);
            if (raceBest) prefs().edit().putFloat("racerBest", g.metres).apply();
        }
        if (g.phase != Racer.OVER) raceOver = 0;
        float gone = g.metres * 20, end = ROAD + Racer.LANES * LANE_H;

        // the sky, two rows of houses going by at their own speed, the verge
        block(0, 0, lw, ROAD, 0xFF0B1430);
        for (int i = 0; i < 40; i++) block((i * 1231 % 1990) * lw / 1990, 10 + i * i * 37 % 90, (i * 1231 % 1990) * lw / 1990 + 5, 15 + i * i * 37 % 90, i % 3 == 0 ? 0xFFB4C0CA : 0xFF4A5A78);
        for (int deep = 1; deep >= 0; deep--) {
            float off = gone * (deep == 1 ? 0.05f : 0.12f), wide = deep == 1 ? 130 : 170;
            for (int i = (int) (off / wide); i * wide - off < lw; i++) {
                int z = (i * 7919 + deep * 31) & 0x7fff;
                float x = i * wide - off, tall = (deep == 1 ? 70 : 35) + z % 5 * 10;
                block(x, ROAD - 20 - tall, x + wide - 25, ROAD - 20, deep == 1 ? 0xFF16224A : 0xFF1F2E5E);
                if (deep == 0) for (int w = 0; w < 6; w++) if ((z >> w & 1) == 1) block(x + 20 + w % 3 * 40, ROAD - 45 - w / 3 * 20, x + 35 + w % 3 * 40, ROAD - 35 - w / 3 * 20, 0xFFF5B550);
            }
        }
        block(0, ROAD - 20, lw, ROAD, 0xFF1B5E4A);
        block(0, end, lw, H, 0xFF1B5E4A);
        for (int i = (int) (gone / 90); i * 90 - gone < lw; i++) {
            block(i * 90 - gone, ROAD - 5, i * 90 - gone + 45, ROAD, 0xFFF4F8FB);
            block(i * 90 - gone, end, i * 90 - gone + 45, end + 5, 0xFFF4F8FB);
            block(i * 90 - gone + i * 37 % 60, end + 25 + i * 29 % 40, i * 90 - gone + i * 37 % 60 + 15, end + 30 + i * 29 % 40, 0xFF2F8A6A);
        }
        block(0, ROAD, lw, end, 0xFF242B38);
        for (int l = 1; l < Racer.LANES; l++)
            for (int i = (int) (gone / 160); i * 160 - gone < lw; i++)
                block(i * 160 - gone, ROAD + l * LANE_H - 5, i * 160 - gone + 80, ROAD + l * LANE_H, 0xFF6B7788);
        for (int i = (int) (gone / 2600); i * 2600 - gone < lw + 100; i++)
            if (i > 0) art(SHOP, i * 2600 - gone, end + 45, false, 0xFFD0D9E1, 0xFF5CD3F2, 0xFF123040, 0xFF5FD69C);

        for (Racer.Thing t : g.things) {
            float y = ROAD + (t.lane + 0.5f) * LANE_H;
            if (t.kind == Racer.CONE) { if (!t.hit) art(CONE, t.x, y, false, 0xFFFF7A2F, 0xFFF4F8FB); else art(CONE, t.x, y + 25, false, 0x80FF7A2F, 0x80F4F8FB); }
            else {
                float up = (now / 200 + t.lane) % 2 * 5;
                block(t.x - 25, y - 30 - up, t.x + 25, y + 20 - up, 0x335CD3F2);
                block(t.x - 20, y - 35 - up, t.x + 20, y + 25 - up, 0x335CD3F2);
                art(ELECTRON, t.x, y - 5 - up, false, 0xFF9BF0FF);
            }
        }
        float y = ROAD + (g.lane + 0.5f) * LANE_H, mid = (Racer.BACK + Racer.FRONT) / 2;
        if (g.hurt == 0 || (int) (g.hurt * 10) % 2 == 0) {
            if (g.phase == Racer.RUN) { block(Racer.FRONT + 5, y - 30, Racer.FRONT + 90, y - 20, 0x40F4F8FB); block(Racer.FRONT + 5, y + 20, Racer.FRONT + 90, y + 30, 0x40F4F8FB); }
            art(RACER, mid, y, true, 0xFFB8C4CE, 0xFF101820, 0xFF93A1AD, 0xFFFFFFFF, 0xFFFF4A5A, 0xFF7C8996);
        }

        // battery (its size: what was charged), distance, electrons
        int n = Math.round(g.size / 5), full = (int) Math.ceil(g.battery / 5);
        int color = g.battery < 15 ? 0xFFFF4A5A : g.battery < 30 ? AMBER : CYAN;
        block(35, 25, 35 + n * 20 + 15, 80, 0xFFD0D9E1); block(40, 30, 35 + n * 20 + 10, 75, 0xFF0B1218);
        block(35 + n * 20 + 15, 40, 35 + n * 20 + 25, 65, 0xFFD0D9E1);
        for (int i = 0; i < full && i < n; i++) block(45 + i * 20, 35, 60 + i * 20, 70, color);
        block(560, 15, 1210, 90, 0xC00B1218);
        text(raced(g.metres), 740, 66, 44, TEXT, light, Paint.Align.CENTER);
        art(ELECTRON, 920, 52, false, 0xFF9BF0FF);
        text(String.valueOf(g.electrons), 945, 63, 34, TEXT, light, Paint.Align.LEFT);
        if (prefs().getFloat("racerBest", 0) > 0) text("Best " + raced(prefs().getFloat("racerBest", 0)), 1190, 62, 28, DIM, regular, Paint.Align.RIGHT);
        button("Leave", lw - 220, 18, lw - 36, 88, false, true, new Runnable() { public void run() { race = null; } });

        if (g.phase == Racer.RUN) return;
        boolean over = g.phase == Racer.OVER;
        shift(E / 2);
        r.set(580, 230, 1340, 600);
        cover(580, 230, 1340, 600);
        p.setColor(0xF20F171F); p.setStyle(Paint.Style.FILL); c.drawRoundRect(r, 18, 18, p);
        p.setColor(CYAN); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(5); c.drawRoundRect(r, 18, 18, p); p.setStyle(Paint.Style.FILL);
        text(over ? raceBest ? "New best!" : "Out of electrons" : "Pixel racer", 960, 300, 48, TEXT, light, Paint.Align.CENTER);
        String a, b;
        if (over) {
            a = raced(g.metres) + " · " + g.electrons + (g.electrons == 1 ? " electron" : " electrons") + " · " + g.cones + (g.cones == 1 ? " cone" : " cones");
            b = g.size < 100 ? "Charge longer for a bigger battery." : "That was on the biggest battery.";
        } else {
            a = "Tap a lane to steer. Miss the cones, grab the electrons.";
            b = g.size > 50 ? "This charge gives you a " + Math.round(g.size) + "% battery." : "Plug in for a bigger battery.";
        }
        text(a, 960, 366, 28, TEXT, regular, Paint.Align.CENTER);
        text(b, 960, 412, 28, CYAN, regular, Paint.Align.CENTER);
        boolean ready = !over || now - raceOver > 700;   // not on a last tap meant for the road
        button(over ? "Race again" : "Start", 760, 470, 1160, 566, true, ready, new Runnable() { public void run() {
            if (g.phase == Racer.OVER) newRace();
            if (race != null) race.start();
        } });
        unshift(E / 2);
    }

    /** a finger on the road steers at once, held or not; true: it was for the car */
    private boolean steer(int act, float x, float y) {
        if (race == null || race.phase != Racer.RUN || act == MotionEvent.ACTION_CANCEL || y < 110) return false;
        if (act != MotionEvent.ACTION_UP) race.steer(laneAt(y));
        return true;
    }

    /** keeps a text for later, where it lands on the screen; its width is the plain font's, so nothing moves */
    private float word(String s, float x, float y, float size, int color, Typeface tf, Paint.Align a) {
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        p.setTextSize(size); p.setColor(color); p.setTypeface(tf); p.setTextAlign(a);
        float w = p.measureText(s);
        c.getMatrix(at);
        pt[0] = x; pt[1] = y; pt[2] = x + 1; pt[3] = y;
        at.mapPoints(pt);
        Word o = new Word();
        float k = (pt[2] - pt[0]) * BLOCK;
        o.s = s; o.x = pt[0] * BLOCK; o.y = pt[1] * BLOCK; o.size = size * k; o.width = w * k; o.color = color; o.a = a;
        words.add(o);
        return w;
    }

    /** something is drawn over the page here: the text under it goes (all of it under a sheet) */
    private void cover(float l, float t, float rr, float b) {
        if (words == null) return;
        r.set(l, t, rr, b);
        c.getMatrix(at);
        pt[0] = l; pt[1] = t; pt[2] = rr; pt[3] = b;
        at.mapPoints(pt);
        for (java.util.Iterator<Word> i = words.iterator(); i.hasNext();) {
            Word o = i.next();
            float left = o.a == Paint.Align.LEFT ? o.x : o.a == Paint.Align.RIGHT ? o.x - o.width : o.x - o.width / 2;
            if (left < pt[2] * BLOCK && left + o.width > pt[0] * BLOCK && o.y > pt[1] * BLOCK && o.y - o.size * 0.7f < pt[3] * BLOCK) i.remove();
        }
    }

    /** from here on drawn in the screen's own pixels (1920x720); the tap targets so far move along */
    private void native720(float k) {
        for (Hit h : hits) h.r.set((h.r.left * scale + ox) / k, (h.r.top * scale + oy) / k, (h.r.right * scale + ox) / k, (h.r.bottom * scale + oy) / k);
        scale = k; ox = oy = 0;
        lw = getWidth() / k; E = Math.max(0, lw - W);
    }

    private void drawAll(Canvas canvas) {
        c = canvas;
        hits.clear();
        // fit the height; a view narrower than 1920x720 (not seen on these units) fits the width
        scale = getHeight() / (float) H;
        if (W * scale > getWidth()) scale = getWidth() / (float) W;
        lw = getWidth() / scale;
        E = Math.max(0, lw - W);
        ox = 0;
        oy = (getHeight() - H * scale) / 2;
        framed = CcncLook.now != null && words == null && race == null;
        roomy = false;
        wayBack = null; inSheet = false;
        if (framed) {   // between ccNC's bars: the pages (128 to 1896 + E, 24 to 696 as drawn) without the rail
            float k = getHeight() / 720f, room = getWidth() - 2 * CcncBar.SIDE * k, high = getHeight() - (CcncBar.TOP + CcncBar.BOTTOM) * k;
            scale = Math.min(high / 672f, room / 1768f);
            E = Math.max(0, room / scale - 1768);
            lw = W + E;
            ox = CcncBar.SIDE * k - 128 * scale;
            oy = CcncBar.TOP * k + (high - 672 * scale) / 2 - 24 * scale;
            roomy = Monitor.latest != null && (page == 0 || page == 4 || page == 1 && !editing);
            if (roomy) native720(k);
            float want = roomy ? 0x38 : 0x78;
            dimNow = dimNow < 0 || !animations ? want : Math.abs(want - dimNow) < 2 ? want : dimNow + (want - dimNow) * 0.25f;
            if (dimNow != want) postInvalidateDelayed(16);
            backdrop(canvas, 1);
        } else canvas.drawColor(sk(0xFF080D12));
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(scale, scale);

        if (race != null) {
            hx = 0;
            race();
            pressed(SystemClock.uptimeMillis());
            canvas.restore();
            postInvalidateDelayed(race != null && race.phase == Racer.RUN || pressedHit != null ? 16 : 250);
            return;
        }

        Snapshot s = Monitor.latest;
        int accent = roomy ? unthemed(accent(s)) : accent(s);
        // the accent glow only behind the car on the Charging page, over the same dark vignette on every
        // page, so it doesn't show through the other pages' cards
        if (bg == null || bgAccent != accent || bgE != E) {
            bg = new RadialGradient(992 + E / 2, 450, 760 + E / 2, new int[] { sk(0xFF0B1218), sk(0xFF0B1218), sk(0xFF080D12) },
                new float[] { 0, .55f, 1 }, Shader.TileMode.CLAMP);
            glow = new RadialGradient(992 + E / 2, 450, (760 + E / 2) * .55f, sk(tint(accent, 0x30)), sk(tint(accent, 0)), Shader.TileMode.CLAMP);
            bgAccent = accent; bgE = E;
        }
        // a short slide and fade into a new screen (a rail tab, a session, the places editor),
        // and a fade of the right side for another settings section
        long t = SystemClock.uptimeMillis();
        int key = screenKey();
        if (key != shownKey) {
            pressedHit = null;   // the shade belongs to the old screen
            if (shownKey != Integer.MIN_VALUE && animations) {
                boolean sectionOnly = key / 1000 == 3 && shownKey / 1000 == 3;
                transAt = t;
                transLeft = sectionOnly ? 624 : 104;
                transDx = sectionOnly ? 0 : key > shownKey ? 56 : -56;
                glowFrom = shownKey == 0 ? 1 : 0;
            }
            shownKey = key;
        }
        float k = transAt == 0 ? 1 : Math.min(1, (t - transAt) / (float) TRANS_MS);
        float ease = 1 - (1 - k) * (1 - k) * (1 - k);
        boolean moving = k < 1;
        if (!moving) transAt = 0;
        // the glow comes and goes with the screens: gone or there at once, it flashed at every switch
        float glowing = page == 0 ? 1 : 0;
        if (moving) glowing = glowFrom + (glowing - glowFrom) * ease;
        if (!framed) background(0, glowing, 1);
        else if (glowing > 0 && !(roomy && page == 1)) { p.setStyle(Paint.Style.FILL); p.setShader(glow); p.setAlpha(Math.round(255 * glowing)); c.drawRect(0, -200, lw, H + 200, p); p.setShader(null); p.setAlpha(255); }
        hx = 0;
        if (!framed) rail();
        int base = c.save();
        if (moving) {
            if (framed) c.saveLayerAlpha(0, 0, lw, H, Math.round(255 * ease), Canvas.ALL_SAVE_FLAG);   // over a wallpaper the page itself fades in
            else c.clipRect(104, 0, lw, H);   // sliding in from the left, it went over the rail
            c.translate(transDx * (1 - ease), 0);
        }
        least = framed && !roomy ? 24.1f * getHeight() / 720f / scale : 0;
        if (page == 3) settings(s);
        else if (page == 2 && session != null) session(session);
        else if (page == 2 && drive != null) drive(drive);
        else if (page == 2 && trip != null && tripRoute() != null) trip(tripRoute());
        else if (page == 2) history();
        else if (s == null) waiting();
        else if (roomy) { p.setTextScaleX(1); if (page == 0) chargingCcnc(s, accent); else if (page == 4) energyCcnc(s); else planCcnc(s); p.setTextScaleX(squeeze); }
        else if (page == 0) charging(s, accent);
        else if (page == 4) energy(s);
        else if (page == 1 && editing) places(s);
        else plan(s);
        least = 0;
        c.restoreToCount(base);   // also anything a page shifted and returned early from
        hx = 0;
        if (moving && !framed) {   // the page's own background, fading out over the new screen: the content fades
            // in while the background (and the Charging page's glow) stays as it is, not dimmed and lit again
            background(transLeft, glowing, 0.92f * (1 - ease));
        }
        if (framed) {   // ccNC's bars: in the screen's own pixels, under a sheet and its shade
            canvas.restore();
            bar.draw(canvas, getWidth(), getHeight(), CcncLook.now, page, nav);
            native720(getHeight() / 720f);   // sheets lie over the bars, so they have the whole screen: at full size
            canvas.save(); canvas.translate(ox, oy); canvas.scale(scale, scale);
        }
        // sheets and the popup: centred over the pages
        inSheet = true;
        shift(E / 2);
        if (popupTitle != null) { popup(); wayBack = new Runnable() { public void run() { popupTitle = null; } }; }
        if (costEdit && edit != null && page == 1 && editing) costSheet();
        if (placeSheet > 0 && edit != null && page == 1 && editing && s != null) placeSheet(ChargePlan.fromCar(s), s.fahrenheit);
        if (presetIdx >= 0 && presetEdit != null && page == 1 && !editing && s != null) presetSheet();
        if (tonightOpen) tonightSheet(s);
        if (powerOpen) powerSheet(s);
        if (supportOpen) supportSheet();
        if (Backups.found != null) restoreSheet(Backups.found);
        Sessions.Session a = Monitor.awaySession;
        if (a != null) { away(a, s); wayBack = new Runnable() { public void run() { Monitor.awaySession = null; } }; }
        else if (page == 0 && popupTitle == null && newsWanted()) news();
        unshift(E / 2);
        pressed(t);   // tap targets are kept in the view's own coordinates
        canvas.restore();

        boolean animate = (page == 0 || page == 4) && s != null && (s.state == Snapshot.State.AC || s.state == Snapshot.State.DC
            || s.state == Snapshot.State.V2L || heating(s));
        postInvalidateDelayed(moving || pressedHit != null ? 16 : page == 4 && flowing ? 30 : animate ? 50 : 1000);
    }

    // ---------------------------------------------------------------- feel: transitions, press, sound

    /** off in the off-car preview, which draws each screen once */
    static boolean animations = true;
    private static final long TRANS_MS = 220, PRESS_MS = 140;
    private int shownKey = Integer.MIN_VALUE;
    private long transAt;
    private float transLeft, transDx, glowFrom;

    /** the vignette and, over it, as much of the glow as asked; both at an alpha when laid over a screen fading in */
    private void background(float from, float glowing, float alpha) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(bg); p.setAlpha(Math.round(255 * alpha));
        c.drawRect(from, 0, lw, H, p);
        int a = Math.round(255 * alpha * glowing);
        if (a > 0) { p.setShader(glow); p.setAlpha(a); c.drawRect(from, 0, lw, H, p); }
        p.setShader(null); p.setAlpha(255);
    }

    /** ccNC's background: the theme's wallpaper filling the screen, or its gradient and glows; a shade at the bottom, and one over all of it for the text */
    private void backdrop(Canvas to, float alpha) {
        CcncLook.Theme t = CcncLook.now;
        int w = getWidth(), h = getHeight();
        if (wash == null || washW != w || washH != h) {
            washW = w; washH = h;
            wash = new LinearGradient(0, 0, w, h, t.bg, new float[] { 0, .35f, .6f, 1 }, Shader.TileMode.CLAMP);
            glowA = new RadialGradient(w * .4f, -h * .1f, Math.max(w, h) * .5f, t.glow1, t.glow1 & 0xFFFFFF, Shader.TileMode.CLAMP);
            glowB = new RadialGradient(w * .8f, h * .3f, Math.max(w, h) * .32f, t.glow2, t.glow2 & 0xFFFFFF, Shader.TileMode.CLAMP);
            shade = new LinearGradient(0, h * .55f, 0, h, t.shade & 0xFFFFFF, t.shade, Shader.TileMode.CLAMP);
        }
        Paint q = back;
        q.setStyle(Paint.Style.FILL);
        if (t.picture != null) {
            float z = Math.max(w / (float) t.picture.getWidth(), h / (float) t.picture.getHeight()), bw = t.picture.getWidth() * z, bh = t.picture.getHeight() * z;
            r.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2);
            q.setShader(null); q.setAlpha(255);
            to.drawBitmap(t.picture, null, r, q);
            q.setColor(t.light ? Math.round(dimNow * 0.75f) << 24 | 0xFFFFFF : Math.round(dimNow) << 24); to.drawRect(0, 0, w, h, q);
        } else for (Shader x : new Shader[] { wash, glowA, glowB }) { q.setColor(0xFF000000); q.setShader(x); to.drawRect(0, 0, w, h, q); q.setShader(null); }
        if (t.picture == null && !t.light) { q.setColor(0x47000000); to.drawRect(0, 0, w, h, q); }
        q.setColor(0xFF000000); q.setShader(shade); to.drawRect(0, 0, w, h, q);
        q.setShader(null);
    }
    private final Paint back = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);

    /** which screen is showing: the rail tab, then the screen within it */
    private int screenKey() {
        if (page == 4) return 500;   // between Charging and Plan, as on the rail
        int k = page * 1000;
        if (page == 1 && editing) k += 1;
        if (page == 2 && (session != null || drive != null)) k += 1;
        if (page == 2 && trip != null) k += 3;
        if (page == 3) k += section * 10 + remotePage;
        return k;
    }

    private Hit pressedHit;
    private long pressedUntil;

    /** a light shade over what's under the finger, held a moment after it lifts */
    private void pressed(long t) {
        Hit h = pressedHit;
        if (h == null) return;
        if (pressedUntil != 0 && t > pressedUntil) { pressedHit = null; return; }
        // only while something tappable is still there: a tap that changed the screen (a new
        // page, a sheet or popup closed, a button gone) would leave a ghost of the old button
        // over the new screen until the shade times out
        boolean still = false;
        for (Hit o : hits) if (o.r.left == h.r.left && o.r.top == h.r.top && o.r.right == h.r.right && o.r.bottom == h.r.bottom) { still = true; break; }
        if (!still) { pressedHit = null; return; }
        p.setColor(0x22FFFFFF);
        c.drawRoundRect(h.r, 14, 14, p);
    }

    // ---------------------------------------------------------------- widgets

    private void button(String s, float l, float t, float rr, float b, boolean primary, boolean enabled, Runnable run) {
        if (s.equals("Back") || inSheet && (s.equals("Done") || s.equals("Cancel"))) {
            wayBack = run;
            if (framed && s.equals("Back")) return;   // ccNC's own back is on screen
        }
        r.set(l, t, rr, b);
        p.setStyle(Paint.Style.FILL);
        inked = true; p.setColor(primary ? (enabled ? CYAN : 0xFF1F4552) : (enabled ? 0xFF2E3A47 : 0xFF1A232C)); inked = false;
        c.drawRoundRect(r, (b - t) / 2, (b - t) / 2, p);
        text(s, (l + rr) / 2, (t + b) / 2 + 9, b - t >= 90 ? 32 : 26, primary ? (enabled ? 0xFF06161C : 0xFF5E7A85) : (enabled ? TEXT : GREY), medium, Paint.Align.CENTER);
        if (enabled && run != null) hit(l, t, rr, b, run);
    }

    /** an on/off switch, 80 x 44, its right end at x + 56, its middle at y + 16 */
    private void toggle(float x, float y, boolean on, Runnable run) {
        toggle(x, y, on, CYAN, run);
    }

    private void toggle(float x, float y, boolean on, int color, Runnable run) {
        r.set(x - 24, y - 6, x + 56, y + 38);
        if (framed) {   // ccNC's switch: a dim track, the thumb in the accent
            boolean day = com.nemesis.kilowatch.core.Skin.light();
            plain = !on;
            p.setColor(on ? tint(color, 0x66) : day ? 0x66404B55 : 0x668A97A3); c.drawRoundRect(r, 22, 22, p);
            p.setColor(on ? color : day ? 0xFFFFFFFF : 0xFFDDE3E8);
            plain = false;
        } else {
            p.setColor(on ? color : 0xFF33404D); c.drawRoundRect(r, 22, 22, p);
            p.setColor(on ? 0xFF06161C : GREY);
        }
        c.drawCircle(on ? x + 34 : x - 2, y + 16, 16, p);
        if (run != null) hit(x - 30, y - 20, x + 62, y + 52, run);
    }

    /** − value + ; the value centred at x */
    private void stepper(float x, float y, String value, float width, Runnable minus, Runnable plus) {
        float l = x - width / 2 - 36, rr = x + width / 2 + 36;
        for (int k = 0; k < 2; k++) {
            float cx = k == 0 ? l : rr;
            p.setColor(0xFF2E3A47); c.drawCircle(cx, y, 30, p);
            p.setColor(TEXT); p.setStrokeWidth(3.5f); p.setStyle(Paint.Style.STROKE);
            c.drawLine(cx - 12, y, cx + 12, y, p);
            if (k == 1) c.drawLine(cx, y - 12, cx, y + 12, p);
            p.setStyle(Paint.Style.FILL);
            hit(cx - 32, y - 32, cx + 32, y + 32, k == 0 ? minus : plus);
            hits.get(hits.size() - 1).repeat = true;
        }
        text(value, x, y + 9, 32, TEXT, regular, Paint.Align.CENTER);
    }

    private void chip(String s, float l, float t, float rr, float b, boolean on, Runnable run) {
        r.set(l, t, rr, b);
        p.setColor(on ? 0xFF18303A : 0xFF1D2733);
        c.drawRoundRect(r, 12, 12, p);
        if (on) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(CYAN); c.drawRoundRect(r, 12, 12, p); p.setStyle(Paint.Style.FILL); }
        text(s, (l + rr) / 2, (t + b) / 2 + 8, 24, on ? CYAN : DIM, regular, Paint.Align.CENTER);
        hit(l, t, rr, b, run);
    }

    /** a label on the left and a value on the right, with a line under; tap to edit if run != null */
    private void row(String a, String b, float l, float rr, float y, int color, Runnable run) {
        text(a, l, y, 26, DIM, regular, Paint.Align.LEFT);
        text(b, rr, y, 26, color, regular, Paint.Align.RIGHT);
        p.setColor(0xFF1E2731); c.drawRect(l, y + 18, rr, y + 19, p);
        if (run != null) hit(l, y - 37, rr, y + 19, run);
    }

    /** from one line of wrapped text to the next */
    private float lineOf(float size) { float g = grown(size); return g > size ? g * 1.16f : size * 1.3f; }

    /** text wrapped to a width; returns the y after the last line */
    private float wrap(String s, float x, float y, float width, float size, int color) {
        p.setTextSize(size); p.setTypeface(regular);
        StringBuilder line = new StringBuilder();
        for (String w : s.split(" ")) {
            String next = line.length() == 0 ? w : line + " " + w;
            if (p.measureText(next) > width && line.length() > 0) {
                text(line.toString(), x, y, size, color, regular, Paint.Align.LEFT);
                y += lineOf(size);
                line = new StringBuilder(w);
            } else {
                line = new StringBuilder(next);
            }
        }
        if (line.length() > 0) { text(line.toString(), x, y, size, color, regular, Paint.Align.LEFT); y += lineOf(size); }
        return y;
    }

    /** how tall wrap() draws it */
    private float wrapHeight(String s, float width, float size) {
        p.setTextSize(size); p.setTypeface(regular);
        int n = 0;
        String line = "";
        for (String w : s.split(" ")) {
            String next = line.isEmpty() ? w : line + " " + w;
            if (p.measureText(next) > width && !line.isEmpty()) { n++; line = w; } else line = next;
        }
        return (line.isEmpty() ? n : n + 1) * lineOf(size);
    }

    interface Answer { void got(String v); }

    private void ask(String title, String value, int type, final Answer a) {
        final EditText e = new EditText(getContext());
        e.setText(value);
        e.setSingleLine();
        e.setInputType(type);
        e.setSelection(e.getText().length());
        new AlertDialog.Builder(getContext()).setTitle(title).setView(e)
            .setPositiveButton("OK", new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int w) { a.got(e.getText().toString().trim()); invalidate(); }
            })
            .setNegativeButton("Cancel", null).show();
    }

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static int accent(Snapshot s) {
        if (s == null) return CYAN;
        if (heating(s) && !s.charging && s.state != Snapshot.State.V2L) return AMBER;   // warming the battery
        switch (s.state) {
            case DC: case STOPPED: case V2L: return AMBER;
            case WAITING: return BLUE;
            case UNPLUGGED: case UNKNOWN: return GREY;
            default: return CYAN;
        }
    }

    /**
     * The car's colours on the Charging page say what it's doing, so there they're Kilowatch's own in every ccNC theme
     * (Nick, 2026-12-26): grey unplugged, pale blue waiting, cyan charging, amber fast charging, V2L or warming. In an orange
     * theme, charging looked like fast charging. Shades the theme doesn't know as the accent or as text.
     */
    static int unthemed(int A) {
        return A == CYAN ? 0xFF5CD4F2 : A == BLUE && com.nemesis.kilowatch.core.Skin.light() ? 0xFF7FB4DC : A;
    }

    static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    // ---------------------------------------------------------------- rail

    /** the rail from the top, as page numbers: Charging, Energy, Plan, History, Settings */
    static final int[] RAIL = { 0, 4, 1, 2, 3 };

    private void rail() {
        if (railShader == null) railShader = new LinearGradient(0, 0, 0, H, sk(0xFF111A23), sk(0xFF0B1117), Shader.TileMode.CLAMP);
        p.setShader(railShader);
        c.drawRect(0, 0, 104, H, p);
        p.setShader(null);
        p.setColor(0xFF1E2A36);
        c.drawRect(103, 0, 104, H, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(CYAN);
        r.set(26, 28, 78, 80); c.drawRoundRect(r, 16, 16, p);
        p.setStyle(Paint.Style.FILL);
        bolt(52, 54, 1.1f, CYAN);
        hit(8, 14, 96, 94, new Runnable() { public void run() { go(0); boltTapped(); } });   // home
        for (int i = 0; i < RAIL.length; i++) {
            final int k = RAIL[i];
            float y = 124 + i * 84;
            boolean on = k == page;
            if (on) {
                r.set(18, y, 86, y + 68);
                p.setColor(0xFF15303B); c.drawRoundRect(r, 18, 18, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(0xFF2A5867); c.drawRoundRect(r, 18, 18, p);
                p.setStyle(Paint.Style.FILL);
            }
            icon(k, 52, y + 34, on ? CYAN : GREY);
            hit(0, y - 6, 104, y + 74, new Runnable() { public void run() { go(k); } });
        }
    }

    /** a tab from its start, with nothing open on it */
    void go(int tab) {
        page = tab;
        editing = false; placeSheet = 0; costEdit = false; remotePage = 0; session = null; drive = null; trip = null; drivesFrom = chargesFrom = 0; presetIdx = -1; tonightOpen = false; powerOpen = false; planEdit = false; sessionFromCharging = false;
    }

    private void icon(int i, float x, float y, int color) {
        if (words != null) { sprite(new int[] { 1, 2, 3, 4, 5 }[i], x, y, color); return; }
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f); p.setStrokeCap(Paint.Cap.ROUND);
        if (i == 0) { for (int k = 0; k < 4; k++) { float dx = (k % 2) * 16 - 15, dy = (k / 2) * 16 - 15; r.set(x + dx, y + dy, x + dx + 13, y + dy + 13); c.drawRoundRect(r, 3, 3, p); } }
        else if (i == 1) { c.drawCircle(x, y, 14, p); c.drawLine(x, y, x, y - 8, p); c.drawLine(x, y, x + 6, y + 4, p); }
        else if (i == 2) { c.drawLine(x - 14, y + 12, x + 14, y + 12, p); for (int k = 0; k < 3; k++) c.drawLine(x - 9 + k * 9, y + 12, x - 9 + k * 9, y - 4 - k * 5, p); }
        else if (i == 4) {   // energy: one flow parting into three
            c.drawCircle(x - 13, y, 3, p);
            for (int k = -1; k <= 1; k++) {
                path.reset(); path.moveTo(x - 9, y); path.cubicTo(x, y, x - 1, y + k * 12, x + 14, y + k * 12);
                c.drawPath(path, p);
            }
        }
        else {   // settings: a gear
            c.drawCircle(x, y, 6, p);
            for (int k = 0; k < 8; k++) {
                double a = Math.PI / 4 * k;
                c.drawLine(x + (float) Math.cos(a) * 11, y + (float) Math.sin(a) * 11, x + (float) Math.cos(a) * 15, y + (float) Math.sin(a) * 15, p);
            }
            c.drawCircle(x, y, 11, p);
        }
        p.setStyle(Paint.Style.FILL);
    }


    /** a tab's icon filled in, as ccNC's are, around 0,0; what's cut out shows the screen's darkness (or lightness) */
    private void solid(int i, int color) {
        int hole = com.nemesis.kilowatch.core.Skin.light() ? 0xFFF0F2F4 : 0xFF0A0E13;
        p.setStyle(Paint.Style.FILL); p.setStrokeCap(Paint.Cap.ROUND); inked = true; p.setColor(color); inked = false;
        if (i == 0) for (int k = 0; k < 4; k++) { float dx = (k % 2) * 16 - 15, dy = (k / 2) * 16 - 15; r.set(dx, dy, dx + 14, dy + 14); c.drawRoundRect(r, 3.5f, 3.5f, p); }
        else if (i == 1) {
            c.drawCircle(0, 0, 15.5f, p);
            plain = true; p.setColor(hole); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
            c.drawLine(0, 0, 0, -8.5f, p); c.drawLine(0, 0, 6, 4, p); plain = false;
        } else if (i == 2) for (int k = 0; k < 4; k++) { float h = 9 + k * 6.5f; r.set(-15 + k * 8, 14 - h, -9 + k * 8, 14); c.drawRoundRect(r, 1.5f, 1.5f, p); }
        else if (i == 4) {
            c.drawCircle(-12, 0, 5, p);
            for (int k = -1; k <= 1; k++) c.drawCircle(13, k * 11.5f, 3.6f, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3);
            path.reset();
            for (int k = -1; k <= 1; k++) { path.moveTo(-9, 0); path.cubicTo(0, 0, -1, k * 11.5f, 12, k * 11.5f); }
            c.drawPath(path, p);
        } else {
            c.drawCircle(0, 0, 11, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(6); p.setStrokeCap(Paint.Cap.BUTT);
            for (int k = 0; k < 8; k++) { double a = Math.PI / 4 * k; float x = (float) Math.cos(a), y = (float) Math.sin(a); c.drawLine(x * 9, y * 9, x * 15.5f, y * 15.5f, p); }
            p.setStyle(Paint.Style.FILL); plain = true; p.setColor(hole); c.drawCircle(0, 0, 5, p); plain = false;
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void bolt(float x, float y, float k, int color) {
        if (words != null) { sprite(0, x, y, color); return; }
        path.reset();
        path.moveTo(x + 1 * k * 10 / 10, y - 10 * k);
        path.lineTo(x - 8 * k, y + 2 * k);
        path.lineTo(x - 1 * k, y + 2 * k);
        path.lineTo(x - 2 * k, y + 10 * k);
        path.lineTo(x + 7 * k, y - 2 * k);
        path.lineTo(x, y - 2 * k);
        path.close();
        p.setColor(color); p.setStyle(Paint.Style.FILL);
        c.drawPath(path, p);
    }

    // ---------------------------------------------------------------- pages

    private void waiting() {
        text("Waiting for the car", 1010, 340, 46, TEXT, light, Paint.Align.CENTER);
        text(Monitor.status == null ? "" : Monitor.status, 1010, 390, 26, DIM, regular, Paint.Align.CENTER);
    }

    private void charging(Snapshot s, int A) {
        // in pixel mode the car is there to be raced; the buttons on and around it are drawn later, so they go first
        if (words != null && parkedNow()) hit(620 + E / 2, 250, 1330 + E / 2, 560, new Runnable() { public void run() { newRace(); } });
        long now = SystemClock.uptimeMillis();
        boolean live = s.state == Snapshot.State.AC || s.state == Snapshot.State.DC;
        boolean v2l = s.state == Snapshot.State.V2L;
        float target = s.targetForState();

        // battery card
        card(128, 24, 528, 696);
        label("Battery", 154, 62);
        float cx = 328, cy = 264, rad = 125;
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(18); p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xFF1E2C38); c.drawCircle(cx, cy, rad, p);
        if (!Float.isNaN(s.soc)) {
            r.set(cx - rad, cy - rad, cx + rad, cy + rad);
            if (live || v2l) glowArc(r, -90, s.soc * 3.6f, 18, 14, A);
            p.setColor(A);
            c.drawArc(r, -90, s.soc * 3.6f, false, p);
            p.clearShadowLayer();
        }
        p.setStyle(Paint.Style.FILL);
        if (target > 0) {
            double ang = Math.toRadians(-90 + target * 3.6);
            p.setColor(TEXT);
            c.drawCircle(cx + (float) (rad * Math.cos(ang)), cy + (float) (rad * Math.sin(ang)), 8, p);
        }
        float w = text(Format.pct(s.soc), cx - 14, cy + 30, 96, TEXT, light, Paint.Align.CENTER);
        text("%", cx - 14 + w / 2 + 4, cy + 30, 38, TEXT, light, Paint.Align.LEFT);
        text(target > 0 ? (v2l ? "STOPS AT " : "TARGET ") + (int) target + "%" : "", cx, cy + 70, 24, GREY, medium, Paint.Align.CENTER);
        // warming: a slow amber halo turning around the ring
        final boolean heat = heating(s);
        if (heat) halo(cx, cy, rad + 22, now);

        // about how much energy is in the battery, and to the limit (core/Energy: level x pack size);
        // not while warming, when the halo and the warming bar take that space
        if (!heat) text(com.nemesis.kilowatch.core.Energy.line(s.soc, v2l ? 0 : target, capKwh()), cx, 438, 24, DIM, regular, Paint.Align.CENTER);

        // battery temperature and conditioning (read only; BatteryInfo)
        String[] bc = conditioningLine(s);
        if (heat && s.battTempC != Integer.MIN_VALUE) {
            warmBar(s, PrecondControl.state, bc[0], now);
        } else {
            if (s.battTempC != Integer.MIN_VALUE) text("Battery " + Format.temp(s, s.battTempC), cx, 474, 26, TEXT, regular, Paint.Align.CENTER);
            if (bc[1] != null) text(bc[0], cx, 508, 24, heat ? AMBER : A, medium, Paint.Align.CENTER);   // only while it's running
        }

        // Precondition battery: a button that stays lit while on (core/Precondition; starting isn't wired yet)
        final Precondition pc = PrecondControl.state;
        if (held(s)) {
            button("Resume charging", 144, 540, 512, 640, true, CarWriter.allowed(getContext()), new Runnable() { public void run() { resumeNow(); } });
        } else if (SmartCharge.holding(getContext()) && s.plugged && !s.charging) {
            // Smart charging is holding the charge back, or ended it at tonight's lower limit: skip it tonight (the car's own schedule and limit back now)
            button("Skip tonight", 144, 540, 512, 640, false, CarWriter.allowed(getContext()), new Runnable() { public void run() {
                SmartCharge.skip(getContext()); } });
            text("Uses the car's own schedule", cx, 676, 24, GREY, regular, Paint.Align.CENTER);
        } else if (pc.offered(s) && !(s.charging && !pc.shownOn(s))) {   // while charging, Stop comes first
            boolean shown = pc.shownOn(s);
            final Snapshot snap = s;
            precondButton(144, 540, 512, 640, shown, new Runnable() { public void run() { PrecondControl.toggle(getContext(), snap); } });
            if (!shown && pc.suggest(s)) {   // cold: an amber outline as a hint (it never starts on its own)
                r.set(142, 538, 514, 642); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2);
                p.setColor(AMBER); c.drawRoundRect(r, 52, 52, p); p.setStyle(Paint.Style.FILL);
            }
            String ps = pc.status(s, System.currentTimeMillis());
            p.setTextSize(24); p.setTypeface(regular);
            while (ps.length() > 4 && p.measureText(ps) > 348) ps = ps.substring(0, ps.length() - 2).trim() + "\u2026";
            text(ps, cx, 676, 24, shown || pc.suggest(s) ? AMBER : GREY, regular, Paint.Align.CENTER);
        } else if (s.charging) {
            // charging (AC or fast): Stop (CarWriter.stop)
            final Snapshot snap = s;
            String why = com.nemesis.kilowatch.core.Stop.why(s);
            boolean ok = why == null && CarWriter.allowed(getContext());
            button("Stop charging", 144, 540, 512, 640, false, ok, new Runnable() { public void run() { stopNow(); } });
            String line = why != null ? (why.startsWith("the battery is below") ? "Can't stop below 50%" : "Can't stop: " + why)
                : !CarWriter.allowed(getContext()) ? "Changes are off in Settings"
                : s.fast ? "Limit returns when you unplug" : "";
            p.setTextSize(24); p.setTypeface(regular);
            while (line.length() > 4 && p.measureText(line) > 348) line = line.substring(0, line.length() - 2).trim() + "\u2026";
            text(line, cx, 676, 24, why != null || !CarWriter.allowed(getContext()) ? GREY : A, regular, Paint.Align.CENTER);
        } else if (CarWriter.limited(getContext())) {
            // stopped from here or the remote page, still plugged in: the limits can go back now
            button("Put limits back", 144, 540, 512, 640, true, CarWriter.allowed(getContext()), new Runnable() { public void run() { resumeNow(); } });
            text("Limits return when you unplug", cx, 676, 24, AMBER, regular, Paint.Align.CENTER);
        } else {
            p.setColor(LINE); c.drawRect(154, 556, 502, 557, p);
            text(s.plugged ? "Plugged in" : "", cx, 612, 28, A, regular, Paint.Align.CENTER);
        }

        // centre: title, line, status, car
        String[] t = titles(s);
        float t0w = text(t[0], 552, 84, 48, TEXT, light, Paint.Align.LEFT);
        if (SmartCharge.active != null && "Smart charging".equals(t[0])) smartMark(552 + t0w + 32, 68, 44, false);
        float t1w = text(t[1], 552, 124, 28, s.state == Snapshot.State.STOPPED ? AMBER : DIM, regular, Paint.Align.LEFT);
        // tonight's Smart charging plan as a picture
        if (SmartCharge.tonight(getContext()) != null && s.plugged) {
            chip("Tonight's plan", 552 + t1w + 20, 88, 552 + t1w + 220, 146, true, new Runnable() { public void run() { tonightOpen = true; } });
        }
        // before leaving: what the usual outing from here takes (core/Trips), and what would be left
        final Trips.Next nx = live || v2l ? null : nextTrip(s);
        if (nx != null) {
            int back = nx.back(s.soc);
            boolean low = back < 15;
            text(fitW(nx.to + " and back: about " + nx.need + "%, " + (back < 5 ? "charge first" : (low ? "back with only " : "back with ") + back + "%"), 860, 26), 552, 172, 26, low ? AMBER : CYAN, regular, Paint.Align.LEFT);
        }
        shift(E / 2);
        car(s, A, now, live, v2l);
        String said = Monitor.notice;
        if (said != null && System.currentTimeMillis() - Monitor.noticeTime < 15 * 60000) {
            plate(fitW(said, 860, 26), 992, 684, 26, CYAN);
        } else if (!Monitor.place.isEmpty()) {
            plate("At " + Monitor.place, 992, 684, 26, DIM);
        }
        // the charge port door, under the car (ChargePort): in Park and not plugged in, a button that
        // opens it, or closes it while the car reports it open; out of Park, a warning while it's open
        final boolean doorOpen = s.portDoor == ChargePort.DOOR_OPEN;
        if (s.park && !s.plugged) {
            boolean ok = CarWriter.allowed(getContext());
            button("", 806, 582, 1178, 650, false, ok, new Runnable() { public void run() { portDoor(doorOpen); } });
            // a charging socket (a round inlet with its pins) before the label, centred together
            String label = doorOpen ? "Close charge port" : "Open charge port";
            p.setTextSize(28); p.setTypeface(medium);
            float tw = p.measureText(label), iw = 24, gap = 10, x = 992 - (tw + iw + gap) / 2, my = 616;
            socket(x + iw / 2, my, ok ? (doorOpen ? AMBER : CYAN) : GREY);
            text(label, x + iw + gap, my + 10, 28, ok ? TEXT : GREY, medium, Paint.Align.LEFT);
            if (doorOpen) plate("Charge port open", 992, 562, 24, AMBER);
        } else if (doorOpen && !s.plugged) {
            plate("Charge port open", 992, 621, 26, AMBER);
        }
        unshift(E / 2);

        // charging status card
        shift(E);
        card(1456, 24, 1896, 428);
        String[] st = status(s);
        final boolean idle = "Last session".equals(st[0]);   // nothing flowing: the range is the big number, the last session below
        String at = Float.isNaN(s.rangeAtTargetKm) || v2l || target <= 0 ? "" : Format.dist(s, s.rangeAtTargetKm) + " " + Format.unit(s) + " at " + (int) target + "%";
        if (idle) {
            label("Estimated range", 1482, 62);
            float bw = text(Format.dist(s, s.rangeKm), 1482, 196, 116, TEXT, light, Paint.Align.LEFT);
            text(Format.unit(s), 1482 + bw + 10, 196, 36, A, regular, Paint.Align.LEFT);
            text(at, 1482, 256, 26, DIM, regular, Paint.Align.LEFT);
        } else {
            label(st[0], 1482, 62);
            bolt(1508, 158, 2.2f, live || v2l ? A : tint(A, 0x99));
            if (live || v2l) p.setShadowLayer(22, 0, 0, tint(A, 0x66));
            float bw = text(st[1], 1540, 196, 116, live ? 0xFFF2FBFE : TEXT, light, Paint.Align.LEFT);
            p.clearShadowLayer();
            text(st[2], 1540 + bw + 10, 196, 36, A, regular, Paint.Align.LEFT);
            text(st[3], 1482, 250, 26, DIM, regular, Paint.Align.LEFT);
            text(st[4], 1482, 278, 26, GREY, regular, Paint.Align.LEFT);
        }
        r.set(1482, 296, 1870, 402);
        p.setColor(0x990A1016); c.drawRoundRect(r, 12, 12, p);
        p.setColor(0xFF1E2A36); c.drawRect(1498, 349, 1854, 350, p);
        text(st[5], 1498, 330, 26, DIM, regular, Paint.Align.LEFT);
        text(st[6], 1854, 330, 26, TEXT, regular, Paint.Align.RIGHT);
        text(st[7], 1498, 383, 26, DIM, regular, Paint.Align.LEFT);
        text(st[8], 1854, 383, 26, TEXT, regular, Paint.Align.RIGHT);

        card(1456, 452, 1896, 696);
        if (idle) {
            // the last session: the whole card opens its page (power and battery graph, cost, the drive before)
            final Sessions.Session last = lastSession();
            label("Last session", 1482, 490);
            float rw = text(st[1], 1482, 580, 64, TEXT, light, Paint.Align.LEFT);
            text(st[2], 1482 + rw + 8, 580, 30, DIM, regular, Paint.Align.LEFT);
            text(st[3], 1482, 626, 26, DIM, regular, Paint.Align.LEFT);
            text(st[4], 1482, 656, 26, GREY, regular, Paint.Align.LEFT);
            if (last != null) {
                text("Details \u203a", 1870, 490, 24, DIM, medium, Paint.Align.RIGHT);
                hit(1456, 452, 1896, 696, new Runnable() { public void run() { page = 2; session = last; drive = null; trip = null; sessionFromCharging = true; } });
            }
        } else {
            label("Estimated range", 1482, 490);
            float rw = text(Format.dist(s, s.rangeKm), 1482, 580, 64, TEXT, light, Paint.Align.LEFT);
            text(Format.unit(s), 1482 + rw + 8, 580, 30, DIM, regular, Paint.Align.LEFT);
            text(at, 1482, 626, 26, A, regular, Paint.Align.LEFT);
        }
        unshift(E);
    }

    // ---------------------------------------------------------------- the Charging and Plan pages between ccNC's bars
    //
    // Laid out for the space there (24-1896 by 62-618, the screen's own pixels) in ccNC's way: 28 px text, the numbers and
    // lists straight on the wallpaper with thin lines, cards only for what's tapped, the accent only for what's lit.

    /** a line of a list: what it is, how it stands, a line under it; "›" when it opens something */
    private void item(String a, String b, float l, float rr, float y, Runnable run) {
        float w = text(a, l, y, 28, DIM, regular, Paint.Align.LEFT), end = run == null ? rr : rr - 26;
        text(fitW(b, end - l - w - 24, 28), end, y, 28, TEXT, medium, Paint.Align.RIGHT);
        if (run != null) { text("›", rr, y, 32, DIM, regular, Paint.Align.RIGHT); hit(l - 8, y - 38, rr + 8, y + 22, run); }
        hair(l, rr, y + 21);
    }

    private void hair(float l, float rr, float y) {
        plain = true; p.setStyle(Paint.Style.FILL); p.setColor(com.nemesis.kilowatch.core.Skin.light() ? 0x33203040 : 0x33FFFFFF); plain = false;
        c.drawRect(l, y, rr, y + 1.5f, p);
    }

    private void chargingCcnc(final Snapshot s, int A) {
        final Context ctx = getContext();
        long now = SystemClock.uptimeMillis();
        final boolean live = s.state == Snapshot.State.AC || s.state == Snapshot.State.DC, v2l = s.state == Snapshot.State.V2L, ok = CarWriter.allowed(ctx), heat = heating(s);
        float target = s.targetForState();

        // the car, in the middle, a little higher than on the page of its own
        c.save(); c.translate(E / 2 - 52, -34);
        car(s, A, now, live, v2l);
        c.restore();

        // left: what it's doing, and the battery
        float l = 44, rr = 480;
        String[] t = titles(s);
        text(t[0], l, 112, 42, TEXT, medium, Paint.Align.LEFT);
        // only what the title and the numbers don't say (Nick, 2026-12-26: less text here)
        int to = Math.round(target);
        String sub = live ? (to > 0 ? to + "% at " : "Done at ") + Format.doneAt(s) : heat && !v2l || t[1].equals("Not plugged in") ? "" : t[1];
        text(fitW(sub, 640, 28), l, 154, 28, s.state == Snapshot.State.STOPPED ? AMBER : DIM, regular, Paint.Align.LEFT);
        float w = text(Format.pct(s.soc), l - 6, 298, 148, TEXT, light, Paint.Align.LEFT);
        text("%", l + w + 4, 298, 56, DIM, light, Paint.Align.LEFT);
        r.set(l, 326, rr, 348);
        boolean day = com.nemesis.kilowatch.core.Skin.light();
        plain = day; p.setColor(day ? 0xFFC9D0D6 : 0xFF1E2C38); plain = false; c.drawRoundRect(r, 11, 11, p);
        if (!Float.isNaN(s.soc) && s.soc > 0) { r.set(l, 326, l + Math.max(22, (rr - l) * s.soc / 100f), 348); p.setColor(A); c.drawRoundRect(r, 11, 11, p); }
        if (target > 0 && target < 100) { float x = l + (rr - l) * target / 100f; r.set(x - 2.5f, 318, x + 2.5f, 356); p.setColor(TEXT); c.drawRoundRect(r, 2.5f, 2.5f, p); }
        String[] bc = conditioningLine(s);
        if (heat && s.battTempC != Integer.MIN_VALUE) {
            c.save(); c.translate(l - 154, -62); warmBar(s, PrecondControl.state, bc[0], now); c.restore();
        } else {
            String b = s.battTempC == Integer.MIN_VALUE ? "" : "Battery " + Format.temp(s, s.battTempC);
            if (bc[1] != null) b += (b.isEmpty() ? "" : " · ") + (b.isEmpty() ? bc[0] : bc[0].toLowerCase(java.util.Locale.US));
            text(fitW(b, 520, 28), l, 396, 28, heat ? AMBER : DIM, regular, Paint.Align.LEFT);
        }

        // the one button that matters now, and its line
        final float bt = 494, bb = 586;
        String line; int lc = DIM;
        final Precondition pc = PrecondControl.state;
        if (held(s)) {
            button("Resume charging", l, bt, rr, bb, true, ok, new Runnable() { public void run() { resumeNow(); } });
            line = "";
        } else if (SmartCharge.holding(ctx) && s.plugged && !s.charging) {
            button("Skip tonight", l, bt, rr, bb, false, ok, new Runnable() { public void run() { SmartCharge.skip(ctx); } });
            line = "";
        } else if (pc.offered(s) && !(s.charging && !pc.shownOn(s))) {
            boolean shown = pc.shownOn(s), cold = !shown && pc.suggest(s);
            precondButton(l, bt, rr, bb, shown, new Runnable() { public void run() { PrecondControl.toggle(ctx, s); } });
            line = shown || cold || !pc.note.isEmpty() ? pc.status(s, System.currentTimeMillis()) : "";   // not what the button is for
            if (shown || cold) lc = AMBER;
        } else if (s.charging) {
            String why = com.nemesis.kilowatch.core.Stop.why(s);
            button("Stop charging", l, bt, rr, bb, false, why == null && ok, new Runnable() { public void run() { stopNow(); } });
            line = why != null ? (why.startsWith("the battery is below") ? "Can't stop below 50%" : "Can't stop: " + why) : !ok ? "Changes are off in Settings" : "";   // what happens to the limit is said when it's tapped
        } else if (CarWriter.limited(ctx)) {
            button("Put limits back", l, bt, rr, bb, true, ok, new Runnable() { public void run() { resumeNow(); } });
            line = "Limits return when you unplug"; lc = AMBER;
        } else line = "";
        if (!heat || s.battTempC == Integer.MIN_VALUE) text(fitW(line, 520, 26), l, 460, 26, lc, regular, Paint.Align.LEFT);

        // under the car: the charge port, and the last thing worth telling
        float mid = 940 + E / 2;
        final boolean open = s.portDoor == ChargePort.DOOR_OPEN;
        if (s.park && !s.plugged) {
            button("", mid - 140, 540, mid + 140, 598, false, ok, new Runnable() { public void run() { portDoor(open); } });
            String label = open ? "Close port" : "Charge port";
            p.setTextSize(28); p.setTypeface(medium);
            float tw = p.measureText(label), x = mid - (tw + 34) / 2;
            socket(x + 12, 569, ok ? (open ? AMBER : TEXT) : GREY);
            text(label, x + 34, 579, 28, ok ? TEXT : GREY, medium, Paint.Align.LEFT);
        }
        String said = Monitor.notice;
        if (said != null && System.currentTimeMillis() - Monitor.noticeTime < 15 * 60000) text(fitW(said, 860, 28), mid, 622, 28, TEXT, regular, Paint.Align.CENTER);
        else if (open && !s.plugged) text("Charge port open", mid, 622, 28, AMBER, medium, Paint.Align.CENTER);

        // right: the number of the moment over a short list
        float L = 1420 + E, R = 1876 + E, y = 300;
        String[] st = status(s);
        boolean idle = "Last session".equals(st[0]);
        String range = Format.dist(s, s.rangeKm) + " " + Format.unit(s);
        text(idle ? "" : s.powerEstimated && live ? "Estimated" : live ? "" : st[0], R, 112, 28, DIM, regular, Paint.Align.RIGHT);
        String unit = idle ? Format.unit(s) : st[2];
        float uw = text(unit, R, 226, 42, DIM, regular, Paint.Align.RIGHT);
        text(idle ? Format.dist(s, s.rangeKm) : st[1], R - uw - 12, 226, 120, TEXT, light, Paint.Align.RIGHT);
        String more = idle ? "" : st[4].isEmpty() ? st[3] : st[3].isEmpty() ? st[4] : st[3] + " " + st[4];
        if (!more.isEmpty()) text(fitW(more, R - L, 26), R, 262, 26, s.derated ? AMBER : DIM, regular, Paint.Align.RIGHT);
        final float step = 62;
        if (idle) {
            item("Limits", "AC " + st[6] + " · DC " + st[8], L, R, y, null); y += step;
            final Sessions.Session last = lastSession();
            item("Last session", last == null ? Format.DASH : st[1] + " " + st[2], L, R, y, last == null ? null : new Runnable() { public void run() {
                page = 2; session = last; drive = null; trip = null; sessionFromCharging = true; } }); y += step;
        } else {
            item(live ? "Time left" : st[5], st[6], L, R, y, null); y += step;
            item(live ? "Added" : st[7], st[8], L, R, y, null); y += step;
            item("Range", range, L, R, y, null); y += step;
        }
        if (SmartCharge.tonight(ctx) != null && s.plugged) {
            item("Smart charging", "Tonight's plan", L, R, y, new Runnable() { public void run() { tonightOpen = true; } }); y += step;
        }
        Trips.Next nx = live || v2l ? null : nextTrip(s);
        if (nx != null) {   // the usual outing from here, and what would be left
            int left = nx.back(s.soc);
            item(nx.to + " and back", left < 5 ? "Charge first" : left + "% left", L, R, y, null);
            if (left < 15) { r.set(L - 20, y - 26, L - 14, y + 6); p.setColor(AMBER); c.drawRoundRect(r, 3, 3, p); }   // tight
        }
    }

    /** the car's charge settings as a list on the left, the presets and places as tiles on the right */
    private void planCcnc(final Snapshot s) {
        final Context ctx = getContext();
        final ChargePlan car = ChargePlan.fromCar(s);
        final boolean ok = CarWriter.allowed(ctx);
        float l = 44, rr = 760;
        item("Charge limits", "AC " + pct(car.acLimit) + "  ·  DC " + pct(car.dcLimit), l, rr, 100, null);
        item("AC charging current", cur(car.current), l, rr, 158, null);
        boolean same = car.weekday != null && java.util.Arrays.equals(car.weekday, car.weekend);
        text("Off-peak hours", l, 216, 28, DIM, regular, Paint.Align.LEFT);
        text(Changes.window(car.weekday) + (car.weekday == null ? "" : same ? " every day" : " weekdays"), rr, 216, 28, TEXT, medium, Paint.Align.RIGHT);
        if (car.offPeakMode >= 0) text(ChargePlan.modeName(car.offPeakMode), l, 250, 26, DIM, regular, Paint.Align.LEFT);
        if (!same && car.weekend != null) text(Changes.window(car.weekend) + " weekends", rr, 250, 28, TEXT, medium, Paint.Align.RIGHT);
        hair(l, rr, 270);
        text("Departures", l, 310, 28, DIM, regular, Paint.Align.LEFT);
        text(car.hasDepartures() ? fitW(Changes.dep(car.deps[0]), 520, 28) : Format.DASH, rr, 310, 28, TEXT, medium, Paint.Align.RIGHT);
        if (car.hasDepartures()) text(car.deps[1].on ? fitW(Changes.dep(car.deps[1]), 520, 28) : "Second one off", rr, 344, 28, car.deps[1].on ? TEXT : DIM, car.deps[1].on ? medium : regular, Paint.Align.RIGHT);
        hair(l, rr, 364);
        text("Battery conditioning", l, 412, 28, DIM, regular, Paint.Align.LEFT);
        if (car.conditioning < 0) text(Format.DASH, rr, 412, 28, TEXT, medium, Paint.Align.RIGHT);
        else toggle(rr - 56, 386, car.conditioning == 1, new Runnable() { public void run() {
                ChargePlan w = new ChargePlan();
                w.name = car.conditioning == 1 ? "Battery conditioning off" : "Battery conditioning on";
                w.conditioning = car.conditioning == 1 ? 0 : 1;
                open(car, w);
            } });
        hair(l, rr, 440);

        final FullCharge fc = FullChargeControl.get(ctx);
        final boolean full = fc.active() || fc.once;
        String back = fc.active() ? FullCharge.limits(fc.back()) : "";
        text("Charge to 100% once", l, 482, 28, TEXT, medium, Paint.Align.LEFT);
        text(fitW(!full ? "Then your own limits go back" : (fc.kind == FullCharge.MONTHLY ? "Monthly full charge" : "On")
            + (back.isEmpty() ? ": waiting for the car's limits" : ": back to " + back + " when full"), 540, 26), l, 516, 26, DIM, regular, Paint.Align.LEFT);
        button(full ? "Cancel" : "Start", rr - 160, 460, rr, 520, false, full || ok, new Runnable() { public void run() {
            new Thread(new Runnable() { public void run() { if (full) FullChargeControl.cancel(ctx); else FullChargeControl.once(ctx); postInvalidate(); } }, "kilowatch-fullcharge").start();
        } });
        hair(l, rr, 536);
        String ml = monthlyLine(fc, ok);
        text("Full charge once a month", l, 578, 28, TEXT, medium, Paint.Align.LEFT);
        text(fitW(ml, 600, 26), l, 612, 26, fc.monthly && ml.startsWith("Needs") ? AMBER : DIM, regular, Paint.Align.LEFT);
        toggle(rr - 56, 566, fc.monthly, new Runnable() { public void run() { FullChargeControl.setMonthly(ctx, !FullChargeControl.get(ctx).monthly); } });

        float L = 824, R = 1876 + E, pw = (R - L - 20) / 2;
        for (int i = 0; i < Plans.PRESETS; i++) {
            final ChargePlan pr = Plans.preset(ctx, i);
            final int k = i;
            float x = L + (i % 2) * (pw + 20), y = 64 + (i / 2) * 136;
            tile(x, y, x + pw, y + 120);
            text(fitW(pr.name, pw - 190, 34), x + 26, y + 52, 34, TEXT, medium, Paint.Align.LEFT);
            text(cur(pr.current) + " current", x + 26, y + 92, 28, DIM, regular, Paint.Align.LEFT);
            text(pr.acLimit + "%", x + pw - (planEdit ? 66 : 26), y + 78, 52, TEXT, light, Paint.Align.RIGHT);
            if (planEdit) { editable(x, y, x + pw, y + 120); pencil(x + pw - 30, y + 28, CYAN); }
            hit(x, y, x + pw, y + 120, new Runnable() { public void run() {
                if (planEdit) { presetIdx = k; presetEdit = Plans.preset(getContext(), k).copy(); } else open(car, pr);
            } });
        }
        text("Places", L, 386, 28, DIM, regular, Paint.Align.LEFT);
        button(planEdit ? "Done" : "Edit", R - 150, 344, R, 404, planEdit, true, new Runnable() { public void run() { planEdit = !planEdit; } });
        if (planEdit) button("+ Add place", R - 390, 344, R - 166, 404, false, Plans.own(ctx) < Plans.MAX_OWN, new Runnable() { public void run() {
            int k = Plans.add(ctx);
            if (k >= 0) { editPlace(k); editing = true; }
        } });
        else if (CarWriter.stopped(ctx)) button(undo(ctx), R - 440, 344, R - 166, 404, true, ok, new Runnable() { public void run() { resumeNow(); } });
        else button("V2L and Utility Mode", R - 476, 344, R - 166, 404, false, true, new Runnable() { public void run() { powerOpen = true; v2lTo = 0; utilityArmed = 0; } });
        final ChargePlan[] all = Plans.all(ctx);
        int n = all.length, cols = n <= 3 ? 3 : n <= 8 ? 4 : 5;
        float gap = 14, cw = (R - L - gap * (cols - 1)) / cols, ch = n <= 3 ? 112 : 80;
        for (int i = 0; i < n; i++) {
            final ChargePlan pl = all[i];
            final int k = i;
            boolean auto = i == n - 1 ? com.nemesis.kilowatch.core.Geofence.awayArmed(all) : com.nemesis.kilowatch.core.Geofence.hasSpot(pl);
            float x = L + (i % cols) * (cw + gap), y = 418 + (i / cols) * (ch + 10);
            tile(x, y, x + cw, y + ch);
            text(fitW(pl.name, cw - 44, 28), x + 20, y + (n <= 3 ? 48 : 35), 28, TEXT, medium, Paint.Align.LEFT);
            String rate = pl.tou.on ? touTag(pl) : Float.isNaN(pl.rate) ? "" : " · " + rateText(pl.rate);
            if (n > 3) rate = rate.replace("/kWh", "");   // no room, and the sum says it
            text(fitW("AC " + pct(pl.acLimit) + (rate.isEmpty() && n <= 3 ? " · " + cur(pl.current) : rate) + (auto ? " · auto" : ""), cw - 32, 26), x + 20, y + (n <= 3 ? 86 : 66), 26, DIM, regular, Paint.Align.LEFT);
            if (planEdit) { editable(x, y, x + cw, y + ch); pencil(x + cw - 26, y + 26, CYAN); }
            hit(x, y, x + cw, y + ch, new Runnable() { public void run() {
                if (planEdit) { editPlace(k); editing = true; } else open(car, pl);
            } });
        }
        String hint = planEdit ? "Tap a preset or place to change it" : CarWriter.stopped(ctx) ? CarWriter.limited(ctx) ? "Charge stopped: your limits are lowered until you unplug" : "Charge stopped"
            : ok ? "Tap a preset or place to send it to the car" : "Sending is off: switch it on in Settings";
        text(hint, L, 614, 26, planEdit || ok && !CarWriter.stopped(ctx) ? DIM : AMBER, regular, Paint.Align.LEFT);
    }

    /** something to tap: ccNC's see-through card */
    private void tile(float l, float t, float rr, float b) {
        r.set(l, t, rr, b);
        glassy(r);
    }

    /**
     * The battery warming: an amber wave washes across the cells from the middle out, and
     * heat shimmers rise through the pack.
     */
    private void heatPack(float x0, float y0, float cw, float ch, float gap, int lit, long now) {
        float w = CELLS * cw + (CELLS - 1) * gap, h = 2 * ch + gap;
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < CELLS; col++) {
                boolean on = col < lit;
                double ph = now / 1600.0 * 2 * Math.PI - Math.abs(col - (CELLS - 1) / 2.0) * 0.7 - row * 0.4;
                float wave = 0.5f + 0.5f * (float) Math.sin(ph);
                r.set(x0 + col * (cw + gap), y0 + row * (ch + gap), x0 + col * (cw + gap) + cw, y0 + row * (ch + gap) + ch);
                p.setColor(0xFF120D08); c.drawRoundRect(r, 7, 7, p);   // cover the charge colours
                int a = ((int) ((on ? 150 : 45) + (on ? 90 : 45) * wave)) / 12 * 12;   // in steps, so the gradients can be kept
                if (on) glowRect(r, 7, 8 + 8 * wave, tint(0xFFFF8A2B, 0xAA));
                String key = "w" + (int) r.top + "," + (int) r.bottom + "," + a;
                Shader g = cardShaders.get(key);
                if (g == null) {
                    if (cardShaders.size() > 160) cardShaders.clear();
                    cardShaders.put(key, g = new LinearGradient(0, r.bottom, 0, r.top, tint(0xFFFF7A2A, a), tint(AMBER, a * 2 / 3), Shader.TileMode.CLAMP));
                }
                p.setShader(g);
                c.drawRoundRect(r, 7, 7, p);
                p.setShader(null); p.clearShadowLayer();
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(tint(AMBER, on ? 0xE6 : 0x66));
                c.drawRoundRect(r, 7, 7, p); p.setStyle(Paint.Style.FILL);
            }
        }
        c.save();
        c.clipRect(x0, y0, x0 + w, y0 + h);
        // shimmers: wavy strokes rising from the bottom of the pack, fading as they climb
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(3);
        for (int k = 0; k < 7; k++) {
            float t = (float) (((now / 2200.0) + k * 0.37) % 1.0);
            float x = x0 + 22 + k * (w - 44) / 6f;
            float yb = y0 + h - t * (h + 40), len = 46;
            path.reset();
            for (int i = 0; i <= 8; i++) {
                float yy = yb - len * i / 8f;
                float xx = x + 6 * (float) Math.sin(yy / 14.0 + k);
                if (i == 0) path.moveTo(xx, yy); else path.lineTo(xx, yy);
            }
            int a = (int) (200 * Math.sin(Math.PI * t));
            p.setColor(tint(0xFFFFE2B0, Math.max(0, a)));
            c.drawPath(path, p);
        }
        c.restore();
        p.setStyle(Paint.Style.FILL);
    }

    /** the battery in the car, on the Charging and Energy pages: five pairs of 20 % each, the last filled as far as the level goes; a slow wave and the next one coming up while charging */
    private void cells(Snapshot s, float x0, float y0, float w, float ch, float gap, int A, long now, boolean live, boolean v2l) {
        float cw = (w - (CELLS - 1) * gap) / CELLS, level = Float.isNaN(s.soc) ? 0 : Math.max(0, Math.min(100, s.soc)) / 100f * CELLS;
        int lit = (int) (level + 0.001f);
        float part = level - lit;   // of the pair after the full ones
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < CELLS; col++) {
                boolean on = col < lit;
                boolean filling = live && col == lit;
                boolean draining = v2l && col == lit - 1;
                float a = on ? 0.85f : filling ? 0.2f : 0.5f;
                if ((live || v2l) && on) {
                    int order = v2l ? (lit - 1 - col) : col;
                    double ph = ((now / (s.state == Snapshot.State.DC ? 2000.0 : 3200.0)) - order * 0.09) * 2 * Math.PI;
                    a = draining ? 0.73f + 0.12f * (float) Math.cos(ph) : 0.85f + 0.07f * (float) Math.sin(ph);
                } else if (filling) {
                    a = 0.25f + 0.09f * (float) Math.sin(now / 3200.0 * 2 * Math.PI);
                }
                r.set(x0 + col * (cw + gap), y0 + row * (ch + gap), x0 + col * (cw + gap) + cw, y0 + row * (ch + gap) + ch);
                if (on && (live || v2l)) glowRect(r, 7, 10, A);
                // the car is dark in a light theme too, so what's empty in it stays dark
                if (roomy && filling) a += 0.15f;
                plain = roomy || !(on || filling);
                p.setColor(on || filling ? tint(A, (int) (a * 255)) : 0x800E1A22);
                plain = false;
                c.drawRoundRect(r, 7, 7, p);
                p.clearShadowLayer();
                if (col == lit && part > 0.03f) {
                    c.save();
                    c.clipRect(r.left, r.top, r.left + cw * part, r.bottom);
                    plain = roomy; p.setColor(tint(A, 0xD8)); plain = false; c.drawRoundRect(r, 7, 7, p);
                    c.restore();
                }
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); plain = roomy; p.setColor(tint(A, on ? 0xE6 : 0x55)); plain = false;
                c.drawRoundRect(r, 7, 7, p); p.setStyle(Paint.Style.FILL);
            }
        }
        if (heating(s)) { plain = true; heatPack(x0, y0, cw, ch, gap, Math.round(level), now); plain = false; }   // in the dark car, whatever the theme
    }

    private static final int CELLS = 5;   // 20 % each: easier to read at a glance than sixths (a tester, 2026-12-25)

    android.graphics.Bitmap carImg;
    boolean carTried;
    static final float CAR_L = 612, CAR_T = 222;
    private float portX = 1290, portY = 263;

    /**
     * The owner's own model, from the head unit's product: an EV6 (CVEV), an Ioniq 6 (CEEV), else the Ioniq 5. Every picture is
     * 760 x 391 with the body in the same place, so the cells fit each one; the charge port is where that car has it.
     */
    static String carFile() {
        String car = carShown != null ? carShown : PrecondControl.product();
        return car.startsWith("CVEV") ? "car_top_ev6.png" : car.startsWith("CEEV") ? "car_top_ioniq6.png" : "car_top.png";
    }

    static String carShown;   // the preview's choice

    private void carImage() {
        if (carImg == null && !carTried) {
            carTried = true;
            String file = carFile();
            boolean six = file.endsWith("ioniq6.png");   // its port sits further forward
            portX = six ? 1230 : 1290; portY = six ? 267 : 263;
            try {
                java.io.InputStream in = getContext().getAssets().open(file);
                try { carImg = android.graphics.BitmapFactory.decodeStream(in); } finally { in.close(); }
            } catch (Exception ignored) { }
        }
    }

    /** the top-down car (front to the left) with the battery lit inside the floor */
    private void car(Snapshot s, int A, long now, boolean live, boolean v2l) {
        // platform
        if (platform == null || platformColor != A) {
            platform = new RadialGradient(992, 560, 380, sk(tint(A, 0x50)), sk(tint(A, 0)), Shader.TileMode.CLAMP);
            platformColor = A;
        }
        p.setShader(platform);
        r.set(612, 500, 1372, 620); c.drawOval(r, p); p.setShader(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f);
        float[][] rings = { { 400, 66, 0x30 }, { 320, 52, 0x55 }, { 230, 36, 0x75 } };
        for (float[] g : rings) { p.setColor(tint(A, (int) g[2])); r.set(992 - g[0], 560 - g[1], 992 + g[0], 560 + g[1]); c.drawOval(r, p); }
        p.setStyle(Paint.Style.FILL);
        // the car: the maintainer's licensed renders (carFile, app/assets/NOTICE.md), front to the left, darkened
        carImage();
        if (carImg != null) {
            r.set(CAR_L, CAR_T, CAR_L + 760, CAR_T + 391);
            p.setShader(null); p.setColor(0xFFFFFFFF); p.setFilterBitmap(true);
            c.drawBitmap(carImg, null, r, p);
        }

        // centred on the car body: its outline in car_top.png spans rows 28-318 (centre 173 + CAR_T = 395)
        cells(s, 786, 306, 390, 86, 6, A, now, live, v2l);

        // cable to the charge port (rear right: top edge near the back), pulses while energy flows
        if (s.plugged || v2l) {
            path.reset(); path.moveTo(1432, 196); path.cubicTo(1400, 196, 1360, 226, portX, portY);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(12); p.setColor(tint(A, live || v2l ? 0x44 : 0x18)); c.drawPath(path, p);
            p.setStrokeWidth(4); p.setColor(A); c.drawPath(path, p);
            p.setStyle(Paint.Style.FILL);
            if (live || v2l) {
                PathMeasure pm = new PathMeasure(path, false);
                float len = pm.getLength(), period = s.state == Snapshot.State.DC ? 600 : 1600;
                float ph = (now % (long) period) / period;
                float[] pos = new float[2];
                for (int k = 0; k < 3; k++) {
                    float f = (ph + k / 3f) % 1f;
                    pm.getPosTan((v2l ? 1 - f : f) * len, pos, null);
                    p.setColor(0xE6FFFFFF); c.drawCircle(pos[0], pos[1], 3, p);
                }
            }
            p.setColor(A); c.drawCircle(portX, portY, 6, p);
        }
    }

    private static String lim(int t) {
        return t > 0 ? "full to " + t + "% " : "";
    }

    /** title, line under it, status line */
    private String[] titles(Snapshot s) {
        if (held(s)) return new String[] { "Charging stopped", "Plugged in, until you resume" };
        String done = Format.doneAt(s);
        if (heating(s) && !s.charging && s.state != Snapshot.State.V2L) {
            return new String[] { "Warming the battery", (s.battTempC == Integer.MIN_VALUE ? "" : "Battery " + Format.temp(s, s.battTempC) + " · ")
                + "ready for fast charging when it's warm" };
        }
        switch (s.state) {
            case AC: return new String[] { "Charging", "AC · " + lim(s.targetAc) + "at " + done };
            case DC: return new String[] { "Fast charging", "DC · " + lim(s.targetDc) + "at " + done };
            case WAITING: {
                com.nemesis.kilowatch.core.JustInTime.Plan sp = SmartCharge.active;
                if (sp != null) return new String[] { "Smart charging", "Starts " + com.nemesis.kilowatch.core.Habits.clock(sp.startMin)
                    + " · ready by " + Format.clock(sp.ready) };
                return new String[] { "Scheduled", "Plugged in, waiting to start" };
            }
            case DONE: return new String[] { "Charge complete", "At your limit · unplug any time" };
            case STOPPED: return new String[] { "Charging stopped", "Stopped before your limit (code " + Math.max(s.stopCode, s.alarmCode) + ")" };
            case V2L: return new String[] { "V2L", "Powering devices" + (s.v2lStopSoc > 0 ? " · stops at " + s.v2lStopSoc + "%" : "") };
            case IDLE: if (s.utility) return new String[] { "Utility Mode", "Press the car's power button to end it" };
                return new String[] { "Parked", "Car on · climate running" };
            default: return s.utility ? new String[] { "Utility Mode", "Press the car's power button to end it" } : new String[] { "Ready to drive", "Not plugged in" };
        }
    }

    /** warming now: the car's indicator, or our request on its way */
    static boolean heating(Snapshot s) {
        Precondition.Phase ph = PrecondControl.state.phase;
        return Precondition.running(s) || ph == Precondition.Phase.STARTING || ph == Precondition.Phase.ON;
    }

    /**
     * While warming: the battery temperature on a bar from where it started to the
     * temperature the car stops heating at (Precondition.WARM_C), with the time left at the
     * rate seen so far, and a light running along the filled part.
     */
    private void warmBar(Snapshot s, Precondition pc, String what, long now) {
        float l = 154, rr = 502, y = 471, h = 4;
        text("Battery " + Format.temp(s, s.battTempC), l, 456, 24, TEXT, regular, Paint.Align.LEFT);
        text(Format.temp(s, Precondition.WARM_C), rr, 456, 24, GREY, regular, Paint.Align.RIGHT);
        r.set(l, y, rr, y + h);
        p.setColor(0xFF1C2833); c.drawRoundRect(r, h / 2, h / 2, p);
        float f = Math.max(0, pc.progress(s));
        r.set(l, y, l + Math.max(h, (rr - l) * f), y + h);
        p.setColor(tint(AMBER, 0xB0)); c.drawRoundRect(r, h / 2, h / 2, p);
        int m = pc.minutesLeft();
        String eta = f >= 1 ? " · warm" : m > 0 ? " · about " + Format.duration(m) : "";
        text(fitW((m > 0 && f < 1 ? what.replace("Conditioning · ", "").replace("heating", "Heating") : what) + eta, rr - l, 24), l, 504, 24, AMBER, regular, Paint.Align.LEFT);
    }

    /** the Precondition button: dark when off, amber when on, a heat icon before the word */
    private void precondButton(float l, float t, float rr, float b, boolean on, Runnable run) {
        r.set(l, t, rr, b);
        float rad = (b - t) / 2;
        if (on) {
            inked = true; p.setColor(AMBER); inked = false; c.drawRoundRect(r, rad, rad, p);
        } else {
            p.setColor(0xFF233040); c.drawRoundRect(r, rad, rad, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(tint(AMBER, 0x70));
            c.drawRoundRect(r, rad, rad, p); p.setStyle(Paint.Style.FILL);
        }
        String label = on ? "Preconditioning" : "Precondition";
        int fg = on ? 0xFF1A1206 : TEXT;
        p.setTextSize(32); p.setTypeface(medium);
        float tw = p.measureText(label), iw = 28, gap = 12;
        float x = (l + rr) / 2 - (tw + iw + gap) / 2, cy = (t + b) / 2;
        heatIcon(x, cy, iw, on ? fg : AMBER);
        text(label, x + iw + gap, cy + 11, 32, fg, medium, Paint.Align.LEFT);
        hit(l, t, rr, b, run);
    }

    /** three short wavy lines rising: heat */
    private void heatIcon(float x, float cy, float w, int color) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(color);
        for (int k = 0; k < 3; k++) {
            float xx = x + 3 + k * (w - 6) / 2f;
            path.reset();
            for (int i = 0; i <= 8; i++) {
                float yy = cy + 10 - 20 * i / 8f;
                float dx = 2.6f * (float) Math.sin(i / 8.0 * 2 * Math.PI);
                if (i == 0) path.moveTo(xx + dx, yy); else path.lineTo(xx + dx, yy);
            }
            c.drawPath(path, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    /** an amber ring of short dashes, turning slowly, breathing */
    private void halo(float cx, float cy, float rad, long now) {
        float turn = (now % 12000) / 12000f * 360f;
        float breathe = 0.55f + 0.45f * (float) Math.sin(now / 900.0);
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(4);
        r.set(cx - rad, cy - rad, cx + rad, cy + rad);
        for (int k = 0; k < 24; k++) {
            int a = (int) (40 + 140 * breathe * (0.5f + 0.5f * (float) Math.sin(k / 24.0 * 2 * Math.PI * 2 + now / 700.0)));
            p.setColor(tint(AMBER, Math.min(255, a)));
            c.drawArc(r, turn + k * 15, 6, false, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    /** the conditioning line under the battery ring; [1] non-null when something is running */
    private static String[] conditioningLine(Snapshot s) {
        String heat = !Float.isNaN(s.heaterW) && s.heaterW >= 100 ? "heating " + Format.num(s.heaterW / 1000f, 1) + " kW" : null;
        String cool = !Float.isNaN(s.coolW) && s.coolW >= 100 ? "cooling " + Format.num(s.coolW / 1000f, 1) + " kW" : null;
        String run = heat != null ? heat : cool;
        if (s.condActive == 1) return new String[] { "Conditioning" + (run == null ? "" : " · " + run), "on" };
        if (run != null) return new String[] { "Battery " + run, "on" };
        if (s.condActive == 0) return new String[] { s.conditioning ? "Conditioning ready" : "Conditioning off", null };
        return new String[] { "", null };
    }

    /** label, big number, unit, two lines, two rows (label, value) */
    private String[] status(Snapshot s) {
        Sessions.Session cur = Monitor.sessions == null ? null : Monitor.sessions.current();
        String added = cur == null ? Format.DASH : Format.num(cur.kwh, 1) + " kWh";
        if (cur != null && !Float.isNaN(cur.range0) && !Float.isNaN(cur.range1) && cur.range1 > cur.range0)
            added += " · +" + Format.dist(s, cur.range1 - cur.range0) + " " + Format.unit(s);   // range added
        switch (s.state) {
            case AC: case DC:
                return new String[] { s.powerEstimated ? "Charging · estimated" : "Charging status",
                    Format.num(s.powerKw, s.powerKw >= 100 ? 0 : 1), "kW",
                    "", s.derated ? "Power held back by the car" : "",   // the limit and the time are under the title
                    "Time remaining", Format.duration(s.minutesLeft), "Energy added", added };
            case V2L:
                return new String[] { "V2L output", Format.num(s.powerKw, 1), "kW", "", "",
                    "Stops at", s.v2lStopSoc > 0 ? s.v2lStopSoc + "%" : Format.DASH, "Time until then", Format.duration(s.v2lMinutesLeft) };
            case IDLE:
                return new String[] { "Using now", Format.num(s.climateW / 1000f, 1), "kW", "Climate", "while parked",
                    "Battery heating", Float.isNaN(s.heaterW) ? Format.DASH : Format.num(s.heaterW, 0) + " W",
                    "Electronics", Float.isNaN(s.electronicsW) ? Format.DASH : Format.num(s.electronicsW, 0) + " W" };
            default: {
                Sessions.Session last = lastSession();
                return new String[] { "Last session", last == null ? Format.DASH : Format.num(last.kwh, 1), "kWh",
                    last == null ? "No session yet" : Format.day(last.end) + ", " + Format.clock(last.end),
                    last == null ? "" : Format.pct(last.soc0) + " → " + Format.pct(last.soc1) + "%",
                    "AC limit", s.targetAc < 0 ? Format.DASH : s.targetAc + "%", "DC limit", s.targetDc < 0 ? Format.DASH : s.targetDc + "%" };
            }
        }
    }

    private static Sessions.Session lastSession() {
        if (Monitor.sessions == null) return null;
        List<Sessions.Session> h = Monitor.sessions.history();
        return h.isEmpty() ? null : h.get(h.size() - 1);
    }


    // ---------------------------------------------------------------- energy: where the power goes (core/Power)

    /** drivetrain, climate, electronics, battery care; told apart also with colour blindness, and always named beside */
    private static final int[] USE = { 0xFF2AA3C7, 0xFFC9851F, 0xFF8B7BEA, 0xFFD9597A };
    private static final float PACK_R = 520, PACK_T = 262, PACK_B = 384, FLOW_X = 852;
    private boolean flowing;                  // something moves on the page: draw at full rate
    private final Path[] ribbon = { new Path(), new Path(), new Path(), new Path() }, middle = { new Path(), new Path(), new Path(), new Path() };
    private final PathMeasure[] along = new PathMeasure[4];
    private final Shader[] ribbonShade = new Shader[4];
    private final boolean[] ribbonBack = new boolean[4];
    // the last ten minutes, made once per reading: the chart's line and fill, and a trend line per reading
    private final Path[] trend = { new Path(), new Path(), new Path(), new Path() };
    private final float[] trendY = new float[4];
    private Path curve = new Path(), under = new Path();
    private Shader curveShade, underShade;
    private float curveAvg, curveX, curveY, peakX, peakY, peakKw, peakAgo;
    private final float[] dot = new float[2];
    private Shader energyGlow;
    private Snapshot flowOf, chartOf;         // the reading the paths were made for
    private float flowE = -1, chartE = -1;
    final float[] dotAt = new float[4], dotSpeed = new float[4];   // the lights on each ribbon: where, and how fast
    private long flowAt;
    private int[] chartScale = { 2, 0 };
    private boolean chartAny;

    private void energy(Snapshot s) {
        float[] w = com.nemesis.kilowatch.core.Power.now(s);
        float shift = E / 2;
        flowing = false;
        if (chartOf != s || chartE != E) { history(s, 216, 1868 + E, 530, 664, FLOW_X + 32 + shift + TREND_X); chartOf = s; chartE = E; }
        flow(s, w, shift);
        driveCard(s, 1320 + shift, 1896 + E);
        powerChart(s, 1896 + E);
    }

    /** the battery in the car and a ribbon to each of the four, as thick as its share; regen runs back in green */
    private void flow(Snapshot s, float[] w, float shift) {
        float all = w == null ? Float.NaN : s.usingW();
        boolean back = all < 0;
        if (energyGlow == null) energyGlow = new RadialGradient(384, 323, 280, sk(0x403DC4E6), sk(0x003DC4E6), Shader.TileMode.CLAMP);
        p.setShader(energyGlow); c.drawRect(104, 43, 664, 603, p); p.setShader(null);
        label(back ? "Going back to the battery" : "Using now", 128, 62);
        float bw = w == null ? 0 : text(Format.num(Math.abs(all) / 1000f, 1), 124, 168, 112, back ? GREEN : TEXT, light, Paint.Align.LEFT);
        if (w != null) text("kW", 124 + bw + 12, 168, 36, back ? GREEN : CYAN, regular, Paint.Align.LEFT);

        // the car, smaller than on the Charging page
        carImage();
        if (carImg != null) { r.set(122, 205, 642, 472.5f); p.setColor(0xFFFFFFFF); p.setFilterBitmap(true); c.drawBitmap(carImg, null, r, p); }
        long now = SystemClock.uptimeMillis();
        boolean charging = s.state == Snapshot.State.AC || s.state == Snapshot.State.DC, v2l = s.state == Snapshot.State.V2L;
        cells(s, 241, PACK_T, 266.5f, 58.8f, 4.1f, charging || v2l ? accent(s) : back ? GREEN : CYAN, now, charging, v2l);

        if (flowOf != s || flowE != E) { ribbons(w, PACK_R - 4, FLOW_X + 32 + shift, 32, (PACK_T + PACK_B) / 2); flowOf = s; flowE = E; }
        float dt = Math.min(100, now - flowAt) / 1000f;
        flowAt = now;
        for (int i = 0; i < 4; i++) {
            boolean on = w != null && Math.abs(w[i]) >= 10;
            float y = rowY(i);
            stream(i, on, w, dt);
            float x = FLOW_X + 32 + shift;
            int color = !on ? GREY : ribbonBack[i] ? GREEN : USE[i];
            p.setColor(0xFF111B24); c.drawCircle(x, y, 32, p);
            p.setColor(tint(color, on ? 0x2C : 0x14)); c.drawCircle(x, y, 32, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(tint(color, on ? 0xFF : 0x66)); c.drawCircle(x, y, 32, p);
            useIcon(i, x, y, on ? TEXT : GREY);
            text(i == 0 && ribbonBack[0] && on ? "Regen" : com.nemesis.kilowatch.core.Power.NAMES[i] + (i == 1 ? climateCost(s) : ""), x + 52, y - 13, 26, DIM, regular, Paint.Align.LEFT);
            // the motors come in whole kW, the rest finer
            float nw = text(w == null ? Format.DASH : Format.num(Math.abs(w[i]) / 1000f, i == 0 || !on ? 0 : 1), x + 51, y + 28, 42, on ? TEXT : GREY, light, Paint.Align.LEFT);
            if (w != null) text("kW", x + 51 + nw + 8, y + 28, 26, DIM, regular, Paint.Align.LEFT);
            if (chartAny) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(7); p.setColor(tint(color, 0x22)); c.drawPath(trend[i], p);
                p.setStrokeWidth(2.2f); p.setColor(tint(color, on ? 0xFF : 0x88)); c.drawPath(trend[i], p);
                p.setStyle(Paint.Style.FILL); end(x + TREND_X + TREND_W, trendY[i], 4, color);
            }
        }
        if (w == null) text("Shows while the car is on", 128, 118, 32, DIM, light, Paint.Align.LEFT);
    }

    /** one ribbon with its lights, or a thin line when nothing runs */
    private void stream(int i, boolean on, float[] w, float dt) {
        if (on) {
            p.setColor(0xFF000000); p.setShader(ribbonShade[i]); c.drawPath(ribbon[i], p); p.setShader(null);
            flowing = true;
            // lights along it: more power, faster; towards the battery on regen
            // they move on from where they are: taken from the clock at the speed of the moment, every
            // new reading made them jump. The speed itself eases, through standstill when it turns round
            float len = along[i].getLength(), kw = Math.abs(w[i]) / 1000f;
            float speed = Math.min(1.5f, 0.1f + 0.32f * (float) Math.sqrt(kw)) * (ribbonBack[i] ? -1 : 1);   // times along it a second
            dotSpeed[i] += (speed - dotSpeed[i]) * Math.min(1, dt * 4);
            dotAt[i] = ((dotAt[i] + dotSpeed[i] * dt) % 1 + 1) % 1;
            int color = ribbonBack[i] ? GREEN : USE[i];
            for (int k = 0; k < 5; k++) {
                float f = (dotAt[i] + k / 5f) % 1f;
                along[i].getPosTan(f * len, dot, null);
                int a = (int) (255 * Math.min(1, Math.min(f, 1 - f) * 7));
                p.setColor(tint(color, a / 3)); c.drawCircle(dot[0], dot[1], 7, p);
                p.setColor(tint(0xFFFFFFFF, a * 9 / 10)); c.drawCircle(dot[0], dot[1], 2.6f, p);
            }
        } else {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(LINE); c.drawPath(middle[i], p); p.setStyle(Paint.Style.FILL);
        }
    }

    /**
     * The Energy page in ccNC's look, in the screen's own pixels: the four once each, with what they use now and this drive beside each other
     * (the page of its own says it in two places), this drive on the right as on the Charging page, the last ten minutes on the wallpaper.
     */
    private void energyCcnc(Snapshot s) {
        float[] w = com.nemesis.kilowatch.core.Power.now(s), wh = s.driveWh;
        float key = E + 10000, l = 44, R = 1876 + E, L = 1420 + E, x1 = 748 + E / 2, top = 520, bottom = 616;
        flowing = false;
        if (chartOf != s || chartE != key) { history(s, l, R - 8, top, bottom, 0); chartOf = s; chartE = key; }
        boolean back = w != null && s.usingW() < 0;

        // left: what it uses now, over the car
        text(w == null ? "Energy" : back ? "Going back in" : "Using now", l, 112, 42, TEXT, medium, Paint.Align.LEFT);
        if (w != null) {
            float bw = text(Format.num(Math.abs(s.usingW()) / 1000f, 1), l - 6, 226, 120, back ? GREEN : TEXT, light, Paint.Align.LEFT);
            text("kW", l + bw + 8, 226, 42, back ? GREEN : DIM, regular, Paint.Align.LEFT);
        } else text("Shows while the car is on", l, 154, 28, DIM, regular, Paint.Align.LEFT);
        final float k = 0.84f, cx = l - 6, cy = 238;   // the car as on the page of its own, moved and smaller
        carImage();
        long now = SystemClock.uptimeMillis();
        boolean charging = s.state == Snapshot.State.AC || s.state == Snapshot.State.DC, v2l = s.state == Snapshot.State.V2L;
        c.save(); c.translate(cx - 122 * k, cy - 205 * k); c.scale(k, k);
        if (carImg != null) { r.set(122, 205, 642, 472.5f); p.setColor(0xFFFFFFFF); p.setFilterBitmap(true); c.drawBitmap(carImg, null, r, p); }
        cells(s, 241, PACK_T, 266.5f, 58.8f, 4.1f, charging || v2l ? unthemed(accent(s)) : back ? GREEN : unthemed(CYAN), now, charging, v2l);
        c.restore();

        // the middle: the four, now and this drive
        if (flowOf != s || flowE != key) { ribbons(w, cx + (PACK_R - 4 - 122) * k, x1 + 28, 28, cy + ((PACK_T + PACK_B) / 2 - 205) * k); flowOf = s; flowE = key; }
        float dt = Math.min(100, now - flowAt) / 1000f, x = x1 + 28, a = x1 + 420, b = x1 + 600;
        flowAt = now;
        text("Now", a, 88, 28, DIM, regular, Paint.Align.RIGHT);
        text("This drive", b, 88, 28, DIM, regular, Paint.Align.RIGHT);
        for (int i = 0; i < 4; i++) {
            boolean on = w != null && Math.abs(w[i]) >= 10;
            float y = rowY(i);
            stream(i, on, w, dt);
            int color = !on ? GREY : ribbonBack[i] ? GREEN : USE[i];
            p.setColor(0xFF111B24); c.drawCircle(x, y, 28, p);
            p.setColor(tint(color, on ? 0x2C : 0x14)); c.drawCircle(x, y, 28, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(tint(color, on ? 0xFF : 0x66)); c.drawCircle(x, y, 28, p);
            useIcon(i, x, y, on ? TEXT : GREY);
            text(i == 0 && ribbonBack[0] && on ? "Regen" : com.nemesis.kilowatch.core.Power.NAMES[i], x + 56, y + 10, 28, TEXT, regular, Paint.Align.LEFT);
            // the motors come in whole kW, the rest finer
            text(w == null ? Format.DASH : Format.num(Math.abs(w[i]) / 1000f, i == 0 || !on ? 0 : 1) + " kW", a, y + 10, 28, on ? ribbonBack[i] ? GREEN : TEXT : GREY, medium, Paint.Align.RIGHT);
            text(wh == null ? Format.DASH : (wh[i] < 0 ? "\u2212" : "") + Format.num(Math.abs(wh[i]) / 1000f, 2) + " kWh", b, y + 10, 28, DIM, regular, Paint.Align.RIGHT);
            if (i < 3) hair(x + 56, b, y + 43);
        }

        // right: this drive, a number over a short list
        float total = wh == null ? Float.NaN : com.nemesis.kilowatch.core.Power.total(wh), km = Monitor.drives == null ? Float.NaN : Monitor.drives.km();
        boolean far = wh != null && !Float.isNaN(km);
        text("This drive" + (far ? " \u00b7 " + Format.num(s.miles ? km / 1.609344f : km, 1) + " " + Format.unit(s) : ""), R, 112, 28, DIM, regular, Paint.Align.RIGHT);
        float uw = wh == null ? 0 : text("kWh", R, 226, 42, DIM, regular, Paint.Align.RIGHT);
        text(wh == null ? "" : (total < -50 ? "\u2212" : "") + Format.num(Math.abs(total) / 1000f, 1), R - uw - 12, 226, 120, TEXT, light, Paint.Align.RIGHT);
        float y = 288, step = 54;
        if (far && km >= 1.6f && total > 100) {   // under a mile says nothing yet
            float[] usual = usualKm();
            int pc = usual == null ? UNKNOWN : Math.round((total / 1000f / km / (usual[1] / usual[0]) - 1) * 100);
            String eff = Format.efficiency(s, km, total / 1000f);
            text("Efficiency", L, y, 28, DIM, regular, Paint.Align.LEFT);
            float ew = text(eff, R, y, 28, tone(pc), medium, Paint.Align.RIGHT);
            if (pc != UNKNOWN && Math.abs(pc) >= 8) markEff(s, R - ew - 28, y - 10, pc);
            hair(L, R, y + 19); y += step;
        }
        float got = wh == null || Monitor.drives == null ? Float.NaN : Monitor.drives.regen();
        if (!Float.isNaN(got)) { line4("Recovered", "+" + Format.num(got / 1000f, 2) + " kWh", L, R, y); y += step; }
        String cost = climateCost(s);
        if (!cost.isEmpty()) { line4("Climate costs", cost.substring(cost.indexOf('~'), cost.indexOf(" of range")), L, R, y); y += step; }
        float left = com.nemesis.kilowatch.core.Energy.kwh(s.soc, capKwh());
        if (!Float.isNaN(left)) line4("In the battery", "\u2248 " + Format.num(left, 1) + " kWh", L, R, y, false);

        // the last ten minutes, on the wallpaper
        text("Last 10 minutes", l, 500, 28, DIM, regular, Paint.Align.LEFT);
        float zero = top + (bottom - top) * chartScale[0] / (chartScale[0] - chartScale[1]);
        if (!chartAny) { text("Fills in while the car is on", (l + R) / 2, 578, 28, DIM, regular, Paint.Align.CENTER); return; }
        hair(l, R - 8, zero);
        text("Average " + Format.num(curveAvg, curveAvg < 10 ? 1 : 0) + " kW" + (peakKw >= 5 ? " \u00b7 peak " + Format.num(peakKw, 0) : ""), R, 500, 28, DIM, regular, Paint.Align.RIGHT);
        c.save(); c.clipRect(l, top - 10, R + 6, bottom + 10);
        p.setColor(0xFF000000); p.setShader(underShade); c.drawPath(under, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        p.setShader(curveShade); p.setStrokeWidth(12); p.setAlpha(0x26); c.drawPath(curve, p);
        p.setStrokeWidth(3.4f); p.setAlpha(0xFF); c.drawPath(curve, p);
        p.setShader(null); p.setStyle(Paint.Style.FILL); c.restore();
        end(curveX, curveY, 6, GLOW[2]);
        if (peakKw >= 5 && peakX < R - 68) end(peakX, peakY, 4, GLOW[1]);
    }

    /** a row of a short list, closer together than item's */
    private void line4(String a, String b, float l, float rr, float y) { line4(a, b, l, rr, y, true); }

    private void line4(String a, String b, float l, float rr, float y, boolean more) {
        text(a, l, y, 28, DIM, regular, Paint.Align.LEFT);
        text(b, rr, y, 28, TEXT, medium, Paint.Align.RIGHT);
        if (more) hair(l, rr, y + 19);
    }

    /** what climate takes from the range left, at this drive's rate (core/Drives) */
    private static String climateCost(Snapshot s) {
        if (!s.carOn || Monitor.drives == null || Float.isNaN(s.soc)) return "";
        float km = com.nemesis.kilowatch.core.Drives.climateKm(s.driveWh, Monitor.drives.km(), s.soc / 100f * capKwh());
        int n = Math.round(s.miles ? km / 1.609344f : km);
        return n < 1 ? "" : " \u00b7 costs ~" + n + " " + Format.unit(s) + " of range";
    }

    private static final float TREND_X = 186, TREND_W = 154;

    /** the end of a line: a ring in its colour round a light middle */
    private void end(float x, float y, float size, int color) {
        p.setColor(tint(color, 0x44)); c.drawCircle(x, y, size * 2.2f, p);
        p.setColor(color); c.drawCircle(x, y, size + 1.5f, p);
        p.setColor(0xFFF2FBFE); c.drawCircle(x, y, size - 1, p);
    }

    /** darker glass than the other pages' cards, with light along the top edge */
    private void glass(float l, float t, float rr, float b) {
        r.set(l, t, rr, b);
        String key = "g" + (int) l + "," + (int) t + "," + (int) rr + "," + (int) b;
        Shader g = cardShaders.get(key), e = cardShaders.get(key + "e");
        if (g == null || e == null) {
            if (cardShaders.size() > 160) cardShaders.clear();
            cardShaders.put(key, g = new LinearGradient(l, t, l, b, sk(0xF20C2027), sk(0xF2070D11), Shader.TileMode.CLAMP));
            cardShaders.put(key + "e", e = new LinearGradient(l, t, l, b, sk(0xFF2B5A62), sk(0xFF16242B), Shader.TileMode.CLAMP));
        }
        p.setStyle(Paint.Style.FILL); p.setShader(g); c.drawRoundRect(r, 18, 18, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setShader(e); c.drawRoundRect(r, 18, 18, p);
        p.setShader(null); p.setStyle(Paint.Style.FILL);
    }

    private float rowY(int i) { return roomy ? 142 + i * 86 : 74 + i * 102; }

    private static String share(float part, float sum) {
        float v = sum <= 0 ? 0 : part / sum * 100;
        return v > 0 && v < 1 ? "<1%" : Math.round(v) + "%";
    }

    /**
     * from the battery (x0, around mid) to the icons (in a column at ix, ir in radius): each ribbon opens out into a collar around
     * its icon and closes behind it (Nick, 2026-12-26: it used to stop flat against it)
     */
    private void ribbons(float[] w, float x0, float ix, float ir, float mid) {
        float sum = 0;
        if (w != null) for (float x : w) sum += Math.abs(x);
        float[] th = new float[4];
        float used = 0;
        for (int i = 0; i < 4; i++) { th[i] = sum <= 0 ? 3 : Math.max(3, 62 * Math.abs(w[i]) / sum); used += th[i]; }
        float ro = ir + 6, x1 = ix - ro * 1.9f, gap = 9, y = mid - (used + 3 * gap) / 2, m = (x0 + x1) / 2 + 20;
        for (int i = 0; i < 4; i++) {
            float a = y, b = y + th[i], cy = rowY(i), half = th[i] / 2;
            y = b + gap;
            // where its edges touch the collar, and which way they run there: a thin one opens out, a thick one runs on over it
            double at = Math.toRadians(48 + 40 * Math.min(1, half / 31));
            float sn = (float) Math.sin(at), cs = (float) Math.cos(at), tx = ix - ro * cs, ty = ro * sn, d = (tx - x1) * 0.55f;
            ribbon[i] = new Path();
            ribbon[i].moveTo(x0, a); ribbon[i].cubicTo(m, a, m, cy - half, x1, cy - half);
            ribbon[i].cubicTo(x1 + d, cy - half, tx - sn * d * 0.6f, cy - ty + cs * d * 0.6f, tx, cy - ty);
            double from = Math.PI + at, step = (2 * Math.PI - 2 * at) / 4, q = 4 / 3.0 * Math.tan(step / 4) * ro;   // round behind the icon
            for (int n = 0; n < 4; n++) {
                double u = from + n * step, v = u + step;
                ribbon[i].cubicTo((float) (ix + ro * Math.cos(u) - q * Math.sin(u)), (float) (cy + ro * Math.sin(u) + q * Math.cos(u)),
                    (float) (ix + ro * Math.cos(v) + q * Math.sin(v)), (float) (cy + ro * Math.sin(v) - q * Math.cos(v)),
                    (float) (ix + ro * Math.cos(v)), (float) (cy + ro * Math.sin(v)));
            }
            ribbon[i].cubicTo(tx - sn * d * 0.6f, cy + ty - cs * d * 0.6f, x1 + d, cy + half, x1, cy + half);
            ribbon[i].cubicTo(m, cy + half, m, b, x0, b); ribbon[i].close();
            middle[i] = new Path();
            middle[i].moveTo(x0, (a + b) / 2); middle[i].cubicTo(m, (a + b) / 2, m, cy, x1, cy); middle[i].lineTo(ix - ir, cy);
            along[i] = new PathMeasure(middle[i], false);
            ribbonBack[i] = w != null && w[i] < 0;
            int color = ribbonBack[i] ? GREEN : USE[i];
            ribbonShade[i] = new LinearGradient(x0, 0, ix, 0, tint(color, 0x58), tint(color, 0xD0), Shader.TileMode.CLAMP);
        }
    }

    /** a wheel, a fan, a chip, a battery with a heart line; within 15 of the middle */
    private void useIcon(int i, float x, float y, int color) {
        if (words != null) { sprite(6 + i, x, y, color); return; }
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f); p.setStrokeCap(Paint.Cap.ROUND);
        if (i == 0) {
            c.drawCircle(x, y, 14, p); c.drawCircle(x, y, 4, p);
            for (int k = 0; k < 5; k++) { double a = Math.PI * 2 / 5 * k - Math.PI / 2; float cs = (float) Math.cos(a), sn = (float) Math.sin(a); c.drawLine(x + cs * 4, y + sn * 4, x + cs * 14, y + sn * 14, p); }
        } else if (i == 1) {
            c.drawCircle(x, y, 2.5f, p);
            for (int k = 0; k < 4; k++) {
                double a = Math.PI / 2 * k; float cs = (float) Math.cos(a), sn = (float) Math.sin(a);
                path.reset(); path.moveTo(x + cs * 3, y + sn * 3);
                path.cubicTo(x + cs * 8 - sn * 10, y + sn * 8 + cs * 10, x + cs * 17 - sn * 6, y + sn * 17 + cs * 6, x + cs * 14 + sn * 2, y + sn * 14 - cs * 2);
                path.cubicTo(x + cs * 10 + sn * 2, y + sn * 10 - cs * 2, x + cs * 6, y + sn * 6, x + cs * 3, y + sn * 3);
                c.drawPath(path, p);
            }
        } else if (i == 2) {
            r.set(x - 9, y - 9, x + 9, y + 9); c.drawRoundRect(r, 3, 3, p);
            for (int k = -1; k <= 1; k++) {
                c.drawLine(x + k * 5, y - 14, x + k * 5, y - 9, p); c.drawLine(x + k * 5, y + 9, x + k * 5, y + 14, p);
                c.drawLine(x - 14, y + k * 5, x - 9, y + k * 5, p); c.drawLine(x + 9, y + k * 5, x + 14, y + k * 5, p);
            }
        } else {
            r.set(x - 15, y - 9, x + 11, y + 9); c.drawRoundRect(r, 4, 4, p);
            c.drawLine(x + 15, y - 3, x + 15, y + 3, p);
            c.drawLine(x - 10, y, x - 6, y, p); c.drawLine(x - 6, y, x - 3, y - 5, p); c.drawLine(x - 3, y - 5, x, y + 5, p); c.drawLine(x, y + 5, x + 2, y, p); c.drawLine(x + 2, y, x + 6, y, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    /** teal to lime, for the chart's line and the efficiency gauge */
    private static final int[] GLOW = { 0xFF2AA3C7, 0xFF3FC9A0, 0xFFC6E84E };

    /** this drive: the car's own totals since it was switched on, split by share, and its efficiency next to the usual */
    private void driveCard(Snapshot s, float l, float rr) {
        glass(l, 24, rr, 452);
        float x = l + 28, end = rr - 28;
        label("This drive", x, 62);
        float[] wh = s.driveWh;
        float total = wh == null ? Float.NaN : com.nemesis.kilowatch.core.Power.total(wh), km = Monitor.drives == null ? Float.NaN : Monitor.drives.km();
        float bw = text(wh == null ? Format.DASH : (total < -50 ? "\u2212" : "") + Format.num(Math.abs(total) / 1000f, 1), x - 2, 126, 60, TEXT, light, Paint.Align.LEFT);
        if (wh != null) text("kWh", x + bw + 8, 126, 30, DIM, regular, Paint.Align.LEFT);
        if (wh != null && !Float.isNaN(km)) {
            float uw = text(Format.unit(s), end, 126, 26, DIM, regular, Paint.Align.RIGHT);
            text(Format.num(s.miles ? km / 1.609344f : km, 1), end - uw - 8, 126, 36, TEXT, light, Paint.Align.RIGHT);
        }
        // the split, as one tall bar
        float got = wh == null || Monitor.drives == null ? Float.NaN : Monitor.drives.regen();
        float sum = 0;
        if (wh != null) for (float v : wh) sum += Math.max(0, v);
        if (sum <= 0) { p.setColor(0xFF12222A); r.set(x, 146, end, 176); c.drawRoundRect(r, 5, 5, p); }
        else {
            int parts = 0;
            for (float v : wh) if (v > 0) parts++;
            float room = end - x - 2 * (parts - 1) - 4 * parts, at = x;   // every part at least 4 wide, 2 between
            for (int i = 0; i < 4; i++) if (wh[i] > 0) {
                float pw = 4 + room * wh[i] / sum;
                r.set(at, 146, at + pw, 176); p.setColor(USE[i]); c.drawRoundRect(r, 5, 5, p);
                at += pw + 2;
            }
        }
        for (int i = 0; i < 4; i++) {
            float y = Float.isNaN(got) ? 212 + i * 37 : 206 + i * 31;
            r.set(x, y - 13, x + 13, y); p.setColor(USE[i]); c.drawRoundRect(r, 4, 4, p);
            text(com.nemesis.kilowatch.core.Power.NAMES[i], x + 26, y, 26, DIM, regular, Paint.Align.LEFT);
            text(wh == null ? Format.DASH : (wh[i] < 0 ? "\u2212" : "") + Format.num(Math.abs(wh[i]) / 1000f, 2) + " kWh", end - 88, y, 26, TEXT, regular, Paint.Align.RIGHT);
            text(wh == null || sum <= 0 ? "" : share(Math.max(0, wh[i]), sum), end, y, 26, DIM, regular, Paint.Align.RIGHT);
        }
        if (!Float.isNaN(got)) {   // of what the motors used
            r.set(x, 317, x + 13, 330); p.setColor(GREEN); c.drawRoundRect(r, 4, 4, p);
            text("Recovered", x + 26, 330, 26, DIM, regular, Paint.Align.LEFT);
            text("+" + Format.num(got / 1000f, 2) + " kWh", end - 88, 330, 26, GREEN, regular, Paint.Align.RIGHT);
            text(wh[0] + got <= 0 ? "" : share(got, wh[0] + got), end, 330, 26, DIM, regular, Paint.Align.RIGHT);
        }
        p.setColor(0xFF1B3038); c.drawRect(x, 344, end, 345, p);

        // efficiency on a gauge, with the usual marked; its colour is how it compares
        boolean known = wh != null && km >= 1.6f && total > 100;   // under a mile says nothing yet
        float[] usual = usualKm();
        int pc = !known || usual == null ? UNKNOWN : Math.round((total / 1000f / km / (usual[1] / usual[0]) - 1) * 100);
        text("Efficiency", x, 380, 26, DIM, regular, Paint.Align.LEFT);
        String eff = known ? Format.efficiency(s, km, total / 1000f) : "after the first " + (s.miles ? "mile" : "2 km");
        float ew = text(eff, end, 380, known ? 28 : 24, known ? tone(pc) : GREY, regular, Paint.Align.RIGHT);
        if (pc != UNKNOWN && Math.abs(pc) >= 8) markEff(s, end - ew - 28, 371, pc);
        effGauge(s, x, end, 396, known ? km / (total / 1000f) : Float.NaN, usual == null ? Float.NaN : usual[0] / usual[1]);
    }

    // ---------------------------------------------------------------- good or bad, against the owner's own usual

    /** much worse than usual; amber is worse, green better, and always with an arrow and in words */
    static final int BAD = 0xFFFFA294;
    private static final int UNKNOWN = Integer.MIN_VALUE;

    /** more (+) or less (-) than usual, in %, of something better small: energy per mile, a price */
    private static int tone(int pc) { return pc == UNKNOWN ? TEXT : pc >= 25 ? BAD : pc >= 8 ? AMBER : pc <= -8 ? GREEN : TEXT; }

    /** up, down, or a dash for about usual; 16 wide from x, its middle at y */
    private void mark(float x, float y, int pc) { mark(x, y, pc, false); }

    /** beside an efficiency: the arrow goes the way that number went (more mi/kWh is less energy; kWh/100 km goes with it) */
    private void markEff(Snapshot s, float x, float y, int pc) { mark(x, y, pc, s.miles); }

    private void mark(float x, float y, int pc, boolean turned) {
        p.setColor(Math.abs(pc) < 8 ? CYAN : tone(pc)); p.setStyle(Paint.Style.FILL);
        if (Math.abs(pc) < 8) { r.set(x + 1, y - 2, x + 15, y + 2); c.drawRoundRect(r, 2, 2, p); return; }
        float d = pc > 0 != turned ? 1 : -1;
        path.reset(); path.moveTo(x, y + 6 * d); path.lineTo(x + 16, y + 6 * d); path.lineTo(x + 8, y - 7 * d); path.close();
        c.drawPath(path, p);
    }

    /** the verdict: an arrow and words in a pill of its colour */
    private void badge(float l, float t, int pc, String say) {
        p.setTextSize(26); p.setTypeface(medium);
        float w = p.measureText(say) + 60;
        int color = Math.abs(pc) < 8 ? CYAN : tone(pc);
        r.set(l, t, l + w, t + 44);
        p.setStyle(Paint.Style.FILL); p.setColor(tint(color, 0x1E)); c.drawRoundRect(r, 22, 22, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(tint(color, 0x77)); c.drawRoundRect(r, 22, 22, p);
        mark(l + 18, t + 22, pc);
        text(say, l + 44, t + 31, 26, color, medium, Paint.Align.LEFT);
    }

    private static String used(int pc) { return Math.abs(pc) < 8 ? "About your usual" : "Used " + Math.abs(pc) + "% " + (pc > 0 ? "more" : "less") + " than usual"; }

    /** what is usual for a drive: its regular trip's other drives, else all driving; null: too few */
    private float[] usualFor(Drives.Drive d) {
        float[] same = Trips.usual(Trips.of(routes(), d), d);
        return same != null ? same : Drives.usual(Monitor.drives.history(), d, 480);
    }

    private static int against(float[] usual, Drives.Drive d) { return usual == null || d.km() < 1.6f ? UNKNOWN : Trips.more(usual, d); }

    private Shader glowAcross(float l, float rr) {
        String key = "a" + (int) l + "," + (int) rr;
        Shader g = cardShaders.get(key);
        if (g == null) cardShaders.put(key, g = new LinearGradient(l, 0, rr, 0, GLOW, null, Shader.TileMode.CLAMP));
        return g;
    }

    /** efficiency from 1 to 6 mi/kWh, right is better in either unit; the usual marked under it (NaN: none) */
    private void effGauge(Snapshot s, float x, float end, float y, float kmPerKwh, float usual) {
        p.setStyle(Paint.Style.FILL); p.setColor(0xFF0F1D24); r.set(x, y, end, y + 22); c.drawRoundRect(r, 5, 5, p);
        if (!Float.isNaN(kmPerKwh)) {
            float at = gauge(x, end, kmPerKwh);
            p.setShader(glowAcross(x, end)); r.set(x, y, Math.max(x + 6, at), y + 22); c.drawRoundRect(r, 5, 5, p); p.setShader(null);
            p.setColor(0x66070D11);
            for (int k = 1; k < 10; k++) { float g = x + (end - x) * k / 10; if (g < at - 3) c.drawRect(g, y, g + 1.5f, y + 22, p); }
            p.setColor(0xFFF2FBFE); r.set(at - 2, y - 5, at + 2, y + 27); c.drawRoundRect(r, 2, 2, p);
        }
        if (Float.isNaN(usual)) return;
        float at = gauge(x, end, usual);
        p.setColor(DIM); c.drawRect(at - 1, y + 22, at + 1, y + 30, p);
        String u = "usual " + Format.efficiency(s, usual, 1).split(" ")[0];
        p.setTextSize(24); p.setTypeface(regular);
        float half = p.measureText(u) / 2;
        text(u, Math.max(x + half, Math.min(end - half, at)), y + 50, 24, DIM, regular, Paint.Align.CENTER);
    }

    /** a big number and its unit; returns where it ends */
    private float hero(String v, String unit, float x, float y) {
        float w = text(v, x - 3, y, 88, TEXT, light, Paint.Align.LEFT);
        return x + w + 10 + text(unit, x + w + 10, y, 32, DIM, regular, Paint.Align.LEFT);
    }

    private static String[] halves(String v) { int i = v.indexOf(' '); return i < 0 ? new String[] { v, "" } : new String[] { v.substring(0, i), v.substring(i + 1) }; }

    /** a slimmer row for the glass cards */
    private void line(String a, String b, float y, int color) {
        text(a, 160, y, 26, DIM, regular, Paint.Align.LEFT);
        text(b, 608, y, 26, color, regular, Paint.Align.RIGHT);
        p.setColor(0xFF16292F); c.drawRect(160, y + 13, 608, y + 14, p);
    }

    /** a fine grid behind a chart */
    private void grid(float l, float t, float rr, float b, int across, int down) {
        p.setStyle(Paint.Style.FILL); p.setColor(0xFF13262E);
        for (int k = 0; k <= across; k++) { float x = l + (rr - l) * k / across; c.drawRect(x, t, x + 1, b, p); }
        for (int k = 0; k <= down; k++) { float y = t + (b - t) * k / down; c.drawRect(l, y, rr, y + 1, p); }
    }

    private int usualN = -1;
    private float[] usualIs;

    /** {km, kWh} over about the last 300 miles: from the drive log, until it has enough from the charges */
    private float[] usualKm() {
        List<Sessions.Session> h = Monitor.sessions == null ? null : Monitor.sessions.history();
        int n = (h == null ? 0 : h.size()) + (Monitor.drives == null ? 0 : Monitor.drives.history().size());
        if (n != usualN) {
            usualN = n;
            float[] d = Monitor.drives == null ? null : com.nemesis.kilowatch.core.Drives.usual(Monitor.drives.history(), null, 480);
            usualIs = d != null ? new float[] { d[0], (d[1] + d[2] + d[3] + d[4]) / 1000f } : h == null ? null : Sessions.recent(h, capKwh(), 480);
        }
        return usualIs;
    }

    private static float gauge(float l, float end, float kmPerKwh) {
        return l + (end - l) * Math.max(0, Math.min(1, (kmPerKwh / 1.609344f - 1) / 5));
    }

    /** the last ten minutes: everything the car used less what came back, with the average and the peak */
    private void powerChart(Snapshot s, float rr) {
        glass(128, 472, rr, 696);
        label("Last 10 minutes", 154, 506);
        float l = 216, end = rr - 28, top = 530, bottom = 664;
        float span = chartScale[0] - chartScale[1], zero = top + (bottom - top) * chartScale[0] / span;
        p.setColor(0xFF13262E);
        for (int k = 0; k <= 10; k++) { float x = l + (end - l) * k / 10; c.drawRect(x, top, x + 1, bottom, p); }
        if (chartAny) for (int k = 0; k <= 4; k++) { float y = top + (bottom - top) * k / 4; c.drawRect(l, y, end, y + 1, p); }
        if (chartAny) {
            c.save(); c.clipRect(l, top - 12, end + 12, bottom + 12);
            p.setShader(underShade); c.drawPath(under, p); p.setShader(null); c.restore();
            float av = zero - curveAvg * (bottom - top) / span;
            p.setColor(0x887FA3AB);
            for (float x = l; x < end; x += 14) c.drawRect(x, av, Math.min(end, x + 7), av + 1.5f, p);
        }
        p.setColor(0xFF35505A); c.drawRect(l, zero, end, zero + 1.5f, p);
        if (chartAny) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
            p.setShader(curveShade);
            c.save(); c.clipRect(l, top - 12, end + 12, bottom + 12);
            p.setStrokeWidth(12); p.setAlpha(0x26); c.drawPath(curve, p);
            p.setStrokeWidth(3.4f); p.setAlpha(0xFF); c.drawPath(curve, p);
            c.restore();
            p.setShader(null); p.setStyle(Paint.Style.FILL);
            end(curveX, curveY, 6, GLOW[2]);
            text("Average " + Format.num(curveAvg, curveAvg < 10 ? 1 : 0) + " kW", end, 506, 24, DIM, regular, Paint.Align.RIGHT);
            if (peakKw >= 5 && peakX < end - 60) {   // the peak, with a small flag beside it
                end(peakX, peakY, 4, GLOW[1]);
                String a = "Peak " + Format.num(peakKw, 0) + " kW", b = Math.max(1, Math.round(peakAgo)) + " min ago";
                p.setTextSize(24); p.setTypeface(medium); float aw = p.measureText(a);
                p.setTextSize(24); p.setTypeface(regular); float fw = aw + p.measureText(b) + 38;
                float fx = peakX + 18 + fw > end ? peakX - 18 - fw : peakX + 18, fy = Math.max(top - 14, peakY - 18);
                r.set(fx, fy, fx + fw, fy + 34); p.setColor(0xFF0A171C); c.drawRoundRect(r, 8, 8, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.2f); p.setColor(tint(GLOW[1], 0x88)); c.drawRoundRect(r, 8, 8, p); p.setStyle(Paint.Style.FILL);
                text(a, fx + 13, fy + 23, 24, TEXT, medium, Paint.Align.LEFT);
                text(b, fx + 25 + aw, fy + 23, 24, DIM, regular, Paint.Align.LEFT);
            }
        } else text("Fills in while the car is on", (l + end) / 2, 604, 26, GREY, regular, Paint.Align.CENTER);
        text(chartScale[0] + " kW", l - 12, top + 6, 24, DIM, regular, Paint.Align.RIGHT);
        if (zero - top > 22) text("0", l - 12, zero + 6, 24, DIM, regular, Paint.Align.RIGHT);
        if (chartScale[1] < 0 && bottom - zero > 20) text("\u2212" + -chartScale[1], l - 12, bottom + 6, 24, DIM, regular, Paint.Align.RIGHT);
        text("10 min ago", l, 686, 24, DIM, regular, Paint.Align.LEFT);
        text("5", (l + end) / 2, 686, 24, DIM, regular, Paint.Align.CENTER);
        text("now", end, 686, 24, DIM, regular, Paint.Align.RIGHT);
    }

    private final float[] trendLo = new float[4], trendHi = new float[4];
    private boolean trendSet;

    /** the paths for the chart and the four trend lines: past points only slide left, they never change */
    private void history(Snapshot s, float l, float end, float top, float bottom, float trendL) {
        List<float[]> q = Monitor.power.points(s.time);
        int n = q.size();
        chartAny = n > 1;
        if (!chartAny) { chartScale = new int[] { 2, 0 }; trendSet = false; return; }
        float up = 0, down = 0, all = 0, ms = com.nemesis.kilowatch.core.Power.WINDOW_MS; int peak = -1, in = 0;
        for (int i = 0; i < n; i++) {
            float[] a = q.get(i);
            if (a[0] > ms) continue;
            up = Math.max(up, a[5]); down = Math.max(down, -a[5]); all += a[5]; in++;
            if (i < n - 1 && (peak < 0 || a[5] > q.get(peak)[5])) peak = i;   // not the one still being averaged
        }
        chartScale = Monitor.power.steady(up, down, s.time);
        curveAvg = in == 0 ? 0 : all / in;
        float k = (bottom - top) / (chartScale[0] - chartScale[1]), zero = top + chartScale[0] * k;
        float[] xs = new float[n], ys = new float[n];
        for (int i = 0; i < n; i++) { xs[i] = end - (end - l) * q.get(i)[0] / ms; ys[i] = zero - q.get(i)[5] * k; }
        curve = smooth(new Path(), xs, ys);
        under = smooth(new Path(), xs, ys);
        under.lineTo(xs[n - 1], zero); under.lineTo(xs[0], zero); under.close();
        curveX = xs[n - 1]; curveY = ys[n - 1];
        peakKw = peak < 0 ? 0 : q.get(peak)[5];
        if (peak >= 0) { peakX = xs[peak]; peakY = ys[peak]; peakAgo = q.get(peak)[0] / 60000f; }
        curveShade = new LinearGradient(l, 0, end, 0, new int[] { sk(GLOW[0]), sk(GLOW[1]), sk(GLOW[2]) }, null, Shader.TileMode.CLAMP);
        float z = Math.max(0.02f, Math.min(0.98f, (zero - top) / (bottom - top)));   // fading towards the line from both sides
        underShade = new LinearGradient(0, top, 0, bottom, new int[] { 0x903FC9A0, 0x103FC9A0, 0x704CC38A }, new float[] { 0, z, 1 }, Shader.TileMode.CLAMP);
        // each reading on its own scale (at least half a kW high, so a steady one stays a calm line), which closes in slowly
        for (int o = 0; o < 4; o++) {
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            for (float[] a : q) { lo = Math.min(lo, a[o + 1]); hi = Math.max(hi, a[o + 1]); }
            trendLo[o] = !trendSet || lo < trendLo[o] ? lo : trendLo[o] + (lo - trendLo[o]) * 0.1f;
            trendHi[o] = !trendSet || hi > trendHi[o] ? hi : trendHi[o] + (hi - trendHi[o]) * 0.1f;
            float room = Math.max(0.5f, trendHi[o] - trendLo[o]), mid = (trendLo[o] + trendHi[o]) / 2, y = rowY(o) + 15;
            float[] tx = new float[n], t = new float[n];
            for (int i = 0; i < n; i++) { tx[i] = trendL + TREND_W * (1 - Math.min(1, q.get(i)[0] / ms)); t[i] = y - (q.get(i)[o + 1] - mid) / room * 34; }
            trend[o] = smooth(new Path(), tx, t);
            trendY[o] = t[n - 1];
        }
        trendSet = true;
    }

    /** a line through every point that never swings past them (level at each turn), whatever their spacing */
    private static Path smooth(Path to, float[] x, float[] y) {
        int n = y.length;
        float[] d = new float[n], m = new float[n];   // slope to the next point, slope at each
        for (int i = 0; i < n - 1; i++) d[i] = x[i + 1] - x[i] < 0.01f ? 0 : (y[i + 1] - y[i]) / (x[i + 1] - x[i]);
        for (int i = 1; i < n - 1; i++) m[i] = d[i - 1] * d[i] <= 0 ? 0 : 2 * d[i - 1] * d[i] / (d[i - 1] + d[i]);
        to.moveTo(x[0], y[0]);
        for (int i = 1; i < n; i++) {
            float h = (x[i] - x[i - 1]) / 3;
            to.cubicTo(x[i - 1] + h, y[i - 1] + m[i - 1] * h, x[i] - h, y[i] - m[i] * h, x[i], y[i]);
        }
        return to;
    }

    // ---------------------------------------------------------------- plan: what the car has, presets, places

    int page;   // 0 charging, 1 plan, 2 history, 3 settings, 4 energy
    boolean editing;            // the places editor (page 1)
    Sessions.Session session;   // a history row opened (page 2)
    boolean sessionFromCharging; // opened from the Charging page's last session card: Back goes there
    // a change is sent straight away; a short popup says what the car took (read back)
    String popupTitle;                 // null: no popup (package-visible for the preview)
    private List<String> popupLines;
    private boolean popupBusy;
    private long popupUntil, popupAt;
    private int placeIdx;
    private int deleteArmed = -1;   // a place's Delete tapped once
    int placeSheet;                 // the place's off-peak (1) or departures (2) sheet is open (places editor)
    int touIdx;                     // the time window shown there
    boolean costEdit;               // the place's cost sheet is open (places editor)
    int presetIdx = -1;             // a quick preset's edit sheet is open (Plan page)
    ChargePlan presetEdit;
    boolean tonightOpen;            // tonight's Smart charging plan (Charging page, Settings)
    boolean planEdit;               // Plan page edit mode: a preset or place opens to change instead of sending
    ChargePlan edit;

    private static String pct(int v) { return v > 0 ? v + "%" : Format.DASH; }

    private static String cur(int v) { return v >= 0 && v < 3 ? ChargePlan.CURRENT[v] : Format.DASH; }

    private void plan(Snapshot s) {
        final ChargePlan car = ChargePlan.fromCar(s);
        card(128, 24, 900, 696);
        text("Charge plan", 160, 84, 36, TEXT, light, Paint.Align.LEFT);
        boolean dash = car.acLimit <= 0 || car.dcLimit <= 0 || car.current < 0 || !car.hasOffPeak() || !car.hasDepartures() || car.conditioning < 0;
        text("In the car now" + (dash ? " · a dash: not reported yet" : ""), 160, 120, 26, DIM, regular, Paint.Align.LEFT);
        button("V2L and Utility Mode", 568, 40, 868, 104, false, true, new Runnable() { public void run() { powerOpen = true; v2lTo = 0; utilityArmed = 0; } });
        row("Charge limits", "AC " + pct(car.acLimit) + "  ·  DC " + pct(car.dcLimit), 160, 868, 176, TEXT, null);
        row("AC charging current", cur(car.current), 160, 868, 232, TEXT, null);
        boolean same = car.weekday != null && java.util.Arrays.equals(car.weekday, car.weekend);
        row2("Off-peak hours", car.offPeakMode < 0 ? "" : ChargePlan.modeName(car.offPeakMode),
            Changes.window(car.weekday) + (car.weekday == null ? "" : same ? " every day" : " weekdays"),
            same || car.weekend == null ? "" : Changes.window(car.weekend) + " weekends", 288);
        row2("Departures", "", car.hasDepartures() ? Changes.dep(car.deps[0]) : Format.DASH, !car.hasDepartures() ? "" : car.deps[1].on ? Changes.dep(car.deps[1]) : "Second one off", 372);
        // the one setting here that can be changed straight from the row (a tap sends it)
        text("Battery conditioning", 160, 460, 26, DIM, regular, Paint.Align.LEFT);
        if (car.conditioning < 0) text(Format.DASH, 868, 460, 26, TEXT, regular, Paint.Align.RIGHT);
        else toggle(812, 438, car.conditioning == 1, new Runnable() { public void run() {
                ChargePlan w = new ChargePlan();
                w.name = car.conditioning == 1 ? "Battery conditioning off" : "Battery conditioning on";
                w.conditioning = car.conditioning == 1 ? 0 : 1;
                open(car, w);
            } });

        // full charges: once now, or once a month (FullCharge; the owner's manual recommends 100 % once a month, on AC)
        final Context ctx = getContext();
        final FullCharge fc = FullChargeControl.get(ctx);
        final boolean ok = CarWriter.allowed(ctx);
        p.setColor(0xFF1E2731); c.drawRect(160, 492, 868, 493, p);
        boolean full = fc.active() || fc.once;
        String back = fc.active() ? FullCharge.limits(fc.back()) : "";
        text("Charge to 100% once", 160, 546, 28, TEXT, regular, Paint.Align.LEFT);
        text(!full ? "Then your own limits go back." : (fc.kind == FullCharge.MONTHLY ? "Monthly full charge" : "On")
            + (back.isEmpty() ? ": waiting for the car's limits" : ": back to " + back + " when full"), 160, 576, 24, full ? CYAN : GREY, regular, Paint.Align.LEFT);
        button(full ? "Cancel" : "Start", 708, 514, 868, 578, false, full || ok, full
            ? new Runnable() { public void run() {
                new Thread(new Runnable() { public void run() { FullChargeControl.cancel(ctx); postInvalidate(); } }, "kilowatch-fullcharge-cancel").start();
            } } : new Runnable() { public void run() {
                new Thread(new Runnable() { public void run() { FullChargeControl.once(ctx); postInvalidate(); } }, "kilowatch-fullcharge").start();
            } });
        text("Full charge once a month", 160, 636, 28, TEXT, regular, Paint.Align.LEFT);
        String ml = monthlyLine(fc, ok);
        text(fitW(ml, 630, 24), 160, 664, 24, fc.monthly ? (ml.startsWith("Needs") ? AMBER : CYAN) : GREY, regular, Paint.Align.LEFT);
        toggle(812, 622, fc.monthly, new Runnable() { public void run() { FullChargeControl.setMonthly(ctx, !FullChargeControl.get(ctx).monthly); } });

        card(924, 24, 1896 + E, 696);
        label("Quick presets", 956, 70);
        // edit mode: a tap on a preset or place opens it to change, instead of sending it
        button(planEdit ? "Done" : "Edit", 1724 + E, 28, 1864 + E, 84, planEdit, true, new Runnable() { public void run() { planEdit = !planEdit; } });
        for (int i = 0; i < Plans.PRESETS; i++) {
            final ChargePlan pr = Plans.preset(getContext(), i);
            float pw = 444 + E / 2, l = 956 + (i % 2) * (pw + 20), t = 102 + (i / 2) * 150;
            r.set(l, t, l + pw, t + 138);
            p.setColor(0xFF1D2733); c.drawRoundRect(r, 16, 16, p);
            text(pr.name, l + 24, t + 48, 32, TEXT, regular, Paint.Align.LEFT);
            text(fit(Plans.presetWhat(i, pr), 30), l + 24, t + 80, 24, DIM, regular, Paint.Align.LEFT);
            text(cur(pr.current) + " current", l + 24, t + 114, 24, GREY, regular, Paint.Align.LEFT);
            text(pr.acLimit + "%", l + pw - 24, t + 66, 44, CYAN, light, Paint.Align.RIGHT);
            final int k = i;
            if (planEdit) {
                editable(l, t, l + pw, t + 138);
                pencil(l + pw - 40, t + 110, CYAN);
            }
            hit(l, t, l + pw, t + 138, new Runnable() { public void run() {
                if (planEdit) { presetIdx = k; presetEdit = Plans.preset(getContext(), k).copy(); }
                else open(car, pr);
            } });
        }
        label("Places", 956, 438);
        final ChargePlan[] all = Plans.all(getContext());
        int n = all.length;
        // up to three: one row of cards; more: two rows of four, smaller
        int cols = n <= 3 ? 3 : 4;
        float cw = (n <= 3 ? 290 : 215) + E / cols, chh = n <= 3 ? 104 : 74, gap = n <= 3 ? 16 : 16;
        for (int i = 0; i < n; i++) {
            final ChargePlan pl = all[i];
            boolean other = i == n - 1;
            boolean auto = other ? com.nemesis.kilowatch.core.Geofence.awayArmed(all) : com.nemesis.kilowatch.core.Geofence.hasSpot(pl);
            float l = 956 + (i % cols) * (cw + gap), t = 456 + (i / cols) * (chh + 8);
            if (n > 3) t = 452 + (i / cols) * (chh + 8);
            r.set(l, t, l + cw, t + chh);
            p.setColor(0xFF1D2733); c.drawRoundRect(r, 16, 16, p);
            // with cheaper hours, those say more than the usual rate
            String sub = "AC " + pct(pl.acLimit) + (pl.tou.on ? touTag(pl) : Float.isNaN(pl.rate) ? "" : " · " + rateText(pl.rate)) + (auto ? " · auto" : "");
            if (n <= 3) {
                text(pl.name, l + 22, t + 40, 28, TEXT, regular, Paint.Align.LEFT);
                text(fitW(pl.tou.on || !Float.isNaN(pl.rate) ? sub : "AC " + pct(pl.acLimit) + " · " + cur(pl.current) + (auto ? " · auto" : ""), cw - 40, 24),
                    l + 22, t + 76, 24, DIM, regular, Paint.Align.LEFT);
            } else {
                text(fitW(pl.name, cw - 32, 26), l + 18, t + 32, 26, TEXT, regular, Paint.Align.LEFT);
                text(fitW(sub, cw - 32, 24), l + 18, t + 59, 24, DIM, regular, Paint.Align.LEFT);
            }
            final int k = i;
            if (planEdit) {
                editable(l, t, l + cw, t + chh);
                pencil(l + cw - 28, t + chh / 2, CYAN);
            }
            hit(l, t, l + cw, t + chh, new Runnable() { public void run() {
                if (planEdit) { editPlace(k); editing = true; }
                else open(car, pl);
            } });
        }
        if (planEdit) {
            button("+ Add place", 956, 624, 1200, 688, false, Plans.own(ctx) < Plans.MAX_OWN, new Runnable() { public void run() {
                int k = Plans.add(ctx);
                if (k >= 0) { editPlace(k); editing = true; }
            } });
            text("Tap a preset or place to change it.", 1864 + E, 662, 24, CYAN, regular, Paint.Align.RIGHT);
        } else if (CarWriter.stopped(getContext())) {
            text(CarWriter.limited(getContext()) ? "Charge stopped: your limits are lowered until you unplug." : "Charge stopped.", 956, 662, 24, AMBER, regular, Paint.Align.LEFT);
            button(undo(getContext()), 1580 + E, 624, 1864 + E, 688, true, ok, new Runnable() { public void run() { resumeNow(); } });
        } else {
            text(ok ? "Tap a preset or place to send it to the car." : "Sending is off: switch it on in Settings.",
                956, 662, 24, ok ? DIM : AMBER, regular, Paint.Align.LEFT);
        }
    }

    /** a row with a note under its name and up to two values under each other */
    private void row2(String a, String note, String b1, String b2, float y) {
        text(a, 160, y, 26, DIM, regular, Paint.Align.LEFT);
        text(note, 160, y + 28, 24, GREY, regular, Paint.Align.LEFT);
        text(fitW(b1, 500, 26), 868, y, 26, TEXT, regular, Paint.Align.RIGHT);
        text(fitW(b2, 500, 26), 868, y + 28, 26, TEXT, regular, Paint.Align.RIGHT);
        p.setColor(0xFF1E2731); c.drawRect(160, y + 46, 868, y + 47, p);
    }

    /** a cost per kWh in words: "free" or "$0.17/kWh" */
    /** a rate for a text box, always with a decimal point ("0.14") */
    private static String num(float r) {
        return String.format(java.util.Locale.US, Math.round(r * 1000) % 10 == 0 ? "%.2f" : "%.3f", r);
    }

    static String rateText(float r) {
        return TimeOfUse.rateText(r);
    }

    /** a name cut to n characters with an ellipsis */
    private static String fit(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }

    /** the monthly full charge's line under its switch */
    private static String monthlyLine(FullCharge fc, boolean allowed) {
        if (!fc.monthly) return "The owner's manual recommends it, on AC.";
        if (fc.kind == FullCharge.MONTHLY) return "Now: AC limit 100% until full, then back to " + FullCharge.limits(fc.back()) + ".";
        if (!allowed) return "Needs “Let Kilowatch change charge settings” on.";
        long n = fc.nextDue();
        if (n <= System.currentTimeMillis())
            return fc.monthlyWindow(System.currentTimeMillis()) ? "Due: the AC limit goes to 100% until the battery is full."
                : "Due: waits for a place's free hours, then 100% on AC.";
        return "Next " + FullCharge.day(n) + ": AC limit to 100% until full, then back.";
    }

    private void resumeNow() {
        final Context ctx = getContext();
        run(CarWriter.limited(ctx) ? "Putting your limits back" : "Starting the charge", new Task() { public List<String> run() {
            return one(CarWriter.resume(ctx, "the car's screen"));
        } });
    }

    /** a small right arrow (not a font glyph: not every head unit font has one) */
    private void arrow(float x, float y, int color) {
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(x, y, x + 24, y, p); c.drawLine(x + 24, y, x + 17, y - 6, p); c.drawLine(x + 24, y, x + 17, y + 6, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** stopped by the car's own request, and still plugged in: Resume comes before anything else there */
    private boolean held(Snapshot s) { return s.plugged && !s.charging && CarWriter.cancelled(getContext()); }

    /** what undoes a stop: a start, or the limits it lowered back */
    private static String undo(Context ctx) { return CarWriter.limited(ctx) ? "Put limits back" : "Resume charging"; }

    /** Stop charging, straight away (CarWriter.stop) */
    private void stopNow() {
        final Context ctx = getContext();
        run("Stopping the charge", new Task() { public List<String> run() {
            List<String> l = one(CarWriter.stop(ctx, "the car's screen", true));
            if (l.get(0).startsWith("Limit lowered")) l.add("Your limits go back when you unplug, or with “Put limits back”.");
            return l;
        } });
    }

    /** a charging inlet seen head-on: round with a flat top, two large pins above, a small one below */
    private void socket(float x, float y, int color) {
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f);
        // the inlet's outline: round, with the flat top a J1772/CCS inlet has
        r.set(x - 11, y - 11, x + 11, y + 11);
        path.reset();
        path.arcTo(r, -50, 280, true);
        path.close();
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(x - 4.2f, y - 2.6f, 2.4f, p);
        c.drawCircle(x + 4.2f, y - 2.6f, 2.4f, p);
        c.drawCircle(x, y + 4.6f, 1.9f, p);
    }

    private void portDoor(final boolean close) {
        final Context ctx = getContext();
        run("Charge port", new Task() { public List<String> run() { return one(close ? ChargePort.close(ctx) : ChargePort.open(ctx)); } });
    }

    /** sends a plan (preset, place, a setting) straight away; the popup shows what the car took */
    private void open(ChargePlan car, ChargePlan want) {
        final Changes ch = Changes.between(car, want);
        final String name = ch.result.name == null || ch.result.name.isEmpty() ? "Settings" : ch.result.name;
        final Context ctx = getContext();
        if (!CarWriter.allowed(ctx)) {
            show(name, one("Not sent: switch on “Let Kilowatch change charge settings” in Settings."), 6000);
            return;
        }
        if (ch.none()) {
            List<String> l = one("The car already has these settings.");
            for (String sk : ch.skipped) l.add("Left out: " + sk + ".");
            show(name, l, 4000);
            return;
        }
        run(name, new Task() { public List<String> run() {
            List<String> res = CarWriter.send(ctx, new HevSource(), ch);
            for (String sk : ch.skipped) res.add("Left out: " + sk + ".");
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("lastPlan", ch.result.name).apply();
            if (Monitor.sessions != null) Monitor.sessions.place = ch.result.name;
            return res;
        } });
    }

    private interface Task { List<String> run(); }

    private static List<String> one(String line) {
        List<String> l = new ArrayList<String>();
        l.add(line);
        return l;
    }

    /** "Sending…" until the task is done, then its lines for a few seconds */
    private void run(final String title, final Task t) {
        if (popupBusy) return;   // one at a time: a second tap while sending does nothing
        if (popupTitle == null) popupAt = SystemClock.uptimeMillis();
        popupTitle = title;
        popupLines = null;
        popupBusy = true;
        new Thread(new Runnable() {
            public void run() {
                List<String> r;
                try { r = t.run(); } catch (Throwable e) { r = one("Couldn't send: " + HevSource.root(e)); }
                show(title, r, 5000 + 1500 * Math.max(0, r.size() - 1));
            }
        }, "kilowatch-send").start();
    }

    void show(String title, List<String> lines, long ms) {
        if (popupTitle == null) popupAt = SystemClock.uptimeMillis();
        popupTitle = title;
        popupLines = lines;
        popupBusy = false;
        popupUntil = System.currentTimeMillis() + ms;
        postInvalidate();
        postInvalidateDelayed(ms + 50);
    }

    /** the popup: top centre, over the page, gone after a few seconds or on a tap */
    private void popup() {
        if (!popupBusy && System.currentTimeMillis() > popupUntil) { popupTitle = null; return; }
        List<String> lines = popupLines == null ? new ArrayList<String>() : popupLines;
        float h = 76 + (popupBusy ? 34 : 0);
        p.setTextSize(26); p.setTypeface(regular);
        for (String l : lines) h += wrapHeight(l, 740, 26) + 4;
        float k = animations ? Math.min(1, (SystemClock.uptimeMillis() - popupAt) / 180f) : 1;
        if (k < 1) postInvalidateDelayed(16);
        c.save();
        c.translate(0, -18 * (1 - k) * (1 - k));
        cover(560, 24, 1360, 24 + h);
        r.set(560, 24, 1360, 24 + h);
        p.setColor(0x66000000); r.offset(0, 6); c.drawRoundRect(r, 18, 18, p); r.offset(0, -6);   // shadow
        p.setColor(0xFF131D27); c.drawRoundRect(r, 18, 18, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(popupBusy ? 0xFF2A4A57 : tint(CYAN, 0x90));
        c.drawRoundRect(r, 18, 18, p); p.setStyle(Paint.Style.FILL);
        text(popupBusy ? popupTitle + "…" : popupTitle, 592, 66, 30, TEXT, regular, Paint.Align.LEFT);
        float y = 104;
        if (popupBusy) text("Sending, then reading back what the car took", 592, y, 24, DIM, regular, Paint.Align.LEFT);
        for (String l : lines) y = wrap(l, 592, y, 740, 26, CYAN) + 4;
        c.restore();
        if (!popupBusy) hit(560, 24, 1360, 24 + h, new Runnable() { public void run() { popupTitle = null; } });
    }

    // ---------------------------------------------------------------- places editor

    private void editPlace(int i) {
        if (i != placeIdx) deleteArmed = -1;
        placeIdx = i;
        edit = Plans.place(getContext(), i);
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** one step of a departure's climate temperature; from the app's default when the car's isn't a coded one */
    static int stepTemp(int t, int d) {
        return ChargePlan.tempOk(t) ? clamp(t + d, ChargePlan.TEMP_MIN, ChargePlan.TEMP_MAX) : ChargePlan.TEMP_DEFAULT;
    }

    private static int addMin(int m, int d) { return ((m + d) % 1440 + 1440) % 1440; }

    private static final int PLACE_ROWS = 6;
    private int placesFrom, placeSeen = -1;

    private void places(Snapshot s) {
        final ChargePlan car = ChargePlan.fromCar(s);
        card(128, 24, 560, 696);
        text("Places", 160, 84, 34, TEXT, light, Paint.Align.LEFT);
        final Context ctx = getContext();
        button("+ Add", 404, 42, 536, 102, false, Plans.own(ctx) < Plans.MAX_OWN, new Runnable() { public void run() {
            int k = Plans.add(ctx);
            if (k >= 0) editPlace(k);
        } });
        final int n = Plans.count(ctx);
        // six rows; with more places the last row turns to the next ones
        final boolean more = n > PLACE_ROWS;
        final int each = more ? PLACE_ROWS - 1 : PLACE_ROWS;
        if (placeIdx != placeSeen) { placeSeen = placeIdx; placesFrom = more ? placeIdx / each * each : 0; }   // the chosen one shows
        if (placesFrom >= n) placesFrom = 0;
        if (more) button("More places", 152, 116 + each * 62, 536, 116 + each * 62 + 56, false, true, new Runnable() { public void run() {
            placesFrom = placesFrom + each < n ? placesFrom + each : 0;
        } });
        for (int i = placesFrom; i < Math.min(n, placesFrom + each); i++) {
            final int k = i;
            ChargePlan pl = i == placeIdx ? edit : Plans.place(ctx, i);
            float t = 116 + (i - placesFrom) * 62;
            r.set(152, t, 536, t + 56);
            boolean on = i == placeIdx;
            p.setColor(on ? 0xFF18303A : 0xFF1D2733); c.drawRoundRect(r, 12, 12, p);
            if (on) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(CYAN); c.drawRoundRect(r, 12, 12, p); p.setStyle(Paint.Style.FILL); }
            text(fit(pl.name, 20), 172, t + 37, 26, TEXT, regular, Paint.Align.LEFT);
            p.setTextSize(26); p.setTypeface(regular);
            float left = 324 - p.measureText(fit(pl.name, 20));   // no room for both: the limit alone
            String cost = (pl.tou.on ? (pl.tou.more.isEmpty() && pl.tou.rate <= 0 ? "free hrs · " : pl.tou.more.size() + 2 + " rates · ") : Float.isNaN(pl.rate) ? "" : rateText(pl.rate) + " · ") + pct(pl.acLimit);
            p.setTextSize(24);
            text(p.measureText(cost) > left ? pct(pl.acLimit) : cost, 516, t + 37, 24, on ? CYAN : DIM, regular, Paint.Align.RIGHT);
            hit(152, t, 536, t + 56, new Runnable() { public void run() { editPlace(k); } });
        }
        spot();

        final ChargePlan e = edit;
        card(584, 24, 1896 + E, 696);
        text(e.name, 616, 84, 34, TEXT, light, Paint.Align.LEFT);
        button("Rename", 1724 + E, 42, 1864 + E, 102, false, true, new Runnable() { public void run() {
            ask("Name", e.name, InputType.TYPE_CLASS_TEXT, new Answer() { public void got(String v) { if (!v.isEmpty()) e.name = v; } });
        } });
        final boolean other = Plans.isElse(ctx, placeIdx);
        if (!other) {
            final boolean armed = deleteArmed == placeIdx;
            button(armed ? "Tap to delete" : "Delete", armed ? 1488 + E : 1568 + E, 42, 1708 + E, 102, false, true, new Runnable() { public void run() {
                if (deleteArmed != placeIdx) { deleteArmed = placeIdx; return; }
                deleteArmed = -1;
                Plans.delete(ctx, placeIdx);
                editPlace(0);
            } });
        }

        label("Charge limits · 1% steps", 616, 142);
        text("AC", 616, 196, 28, DIM, regular, Paint.Align.LEFT);
        stepper(770, 188, e.acLimit + "%", 80, new Runnable() { public void run() { e.acLimit = clamp(e.acLimit - 1, 50, 100); } },
            new Runnable() { public void run() { e.acLimit = clamp(e.acLimit + 1, 50, 100); } });
        text("DC", 900, 196, 28, DIM, regular, Paint.Align.LEFT);
        stepper(1064, 188, e.dcLimit + "%", 80, new Runnable() { public void run() { e.dcLimit = clamp(e.dcLimit - 1, 50, 100); } },
            new Runnable() { public void run() { e.dcLimit = clamp(e.dcLimit + 1, 50, 100); } });
        label("AC charging current", 1250 + E, 142);
        for (int i = 0; i < 3; i++) {
            final int k = i;
            chip(ChargePlan.CURRENT[i], 1250 + E + i * 208, 158, 1250 + E + i * 208 + 196, 220, e.current == i, new Runnable() { public void run() { e.current = k; } });
        }

        // the rest as one line each; a tap opens its sheet
        openRow(616, 1864 + E, 246, "Off-peak hours", offPeakLine(e, car), "", e.weekday != null, new Runnable() { public void run() { placeSheet = 1; } });
        openRow(616, 1864 + E, 366, "Departures", departuresLine(e, car), "", e.deps[0].set, new Runnable() { public void run() { placeSheet = 2; } });
        // this place's charging cost (sessions logged while the car is at its spot)
        openRow(616, 1864 + E, 486, "Cost", other ? "Your AC and DC rates (Settings)" : costSummary(e), "", !other && (e.tou.on || !Float.isNaN(e.rate)),
            other ? null : new Runnable() { public void run() { costEdit = true; touIdx = 0; } });

        button("Back", 616, 622, 776, 686, false, true, new Runnable() { public void run() { editing = false; deleteArmed = -1; costEdit = false; placeSheet = 0; } });
        final boolean changed = !e.encode().equals(Plans.place(ctx, placeIdx).encode());
        if (changed) text("Not saved yet", 1416 + E, 663, 26, AMBER, regular, Paint.Align.RIGHT);
        button("Save", 1440 + E, 622, 1640 + E, 686, false, changed, new Runnable() { public void run() { Plans.savePlace(getContext(), placeIdx, e); } });
        button("Send to car", 1660 + E, 622, 1864 + E, 686, true, true, new Runnable() { public void run() { Plans.savePlace(getContext(), placeIdx, e); open(car, e); } });
    }

    /** a place's off-peak hours in a line: "11:00 PM – 7:00 AM every day · Off-peak only" */
    private static String offPeakLine(ChargePlan e, ChargePlan car) {
        if (e.weekday == null) return "Left as the car has them" + (car.weekday == null ? "" : ": " + windows(car).replace("Weekdays", "weekdays"));
        return windows(e) + (ChargePlan.modeOn(e.offPeakMode) ? " · " + ChargePlan.modeName(e.offPeakMode) : "");
    }

    private static String windows(ChargePlan x) {
        return java.util.Arrays.equals(x.weekday, x.weekend) ? Changes.window(x.weekday) + " every day"
            : "Weekdays " + Changes.window(x.weekday) + ", weekends " + Changes.window(x.weekend);
    }

    private static String departuresLine(ChargePlan e, ChargePlan car) {
        if (!e.deps[0].set) return "Left as the car has them" + (car.hasDepartures() ? ": " + departures(car) : "");
        return departures(e);
    }

    private static String departures(ChargePlan x) {
        ChargePlan.Departure a = x.deps[0], b = x.deps[1];
        return !a.on && !b.on ? "none on" : a.on && b.on ? Changes.dep(a) + ", and " + Changes.dep(b) : Changes.dep(a.on ? a : b);
    }

    /** a sheet over the page: the page dimmed and not tappable, the sheet's card on top */
    /** the shade over everything behind a sheet: past the page's edges too, between ccNC's bars */
    private void dim(int color) { p.setColor(color); c.drawRect(-E / 2 - 200, -200, lw - E / 2 + 200, H + 200, p); }

    private void sheet(float l, float t, float rr, float b) {
        dim(0xB8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, null);
        r.set(l, t, rr, b); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(l, t, rr, b);
    }

    /** a place's off-peak hours or departures: whether it sets them, and which; kept with Save, like the rest */
    private void placeSheet(final ChargePlan car, final boolean f) {
        final ChargePlan e = edit;
        Runnable done = new Runnable() { public void run() { placeSheet = 0; } };
        if (placeSheet == 1) {
            sheet(420, 90, 1500, 630);
            text("Off-peak hours at " + fit(e.name, 24), 460, 154, 32, TEXT, light, Paint.Align.LEFT);
            text("Set them here", 460, 222, 28, TEXT, regular, Paint.Align.LEFT);
            toggle(1404, 198, e.weekday != null, new Runnable() { public void run() {
                if (e.weekday != null) { e.weekday = null; e.weekend = null; e.offPeakMode = -1; }
                else {
                    e.weekday = car.weekday != null ? car.weekday.clone() : new int[] { 23 * 60, 7 * 60 };
                    e.weekend = car.weekend != null ? car.weekend.clone() : new int[] { 23 * 60, 7 * 60 };
                }
            } });
            p.setColor(0xFF1E2731); c.drawRect(460, 252, 1460, 253, p);
            if (e.weekday == null) {
                wrap("Off: " + offPeakLine(e, car).replace("Left as the car has them", "the car keeps its own hours") + ".", 460, 310, 960, 26, DIM);
            } else {
                for (int k = 0; k < 2; k++) {
                    final int[] w = k == 0 ? e.weekday : e.weekend;
                    float y = 308 + k * 72;
                    text(k == 0 ? "Weekdays" : "Weekends", 460, y + 8, 28, DIM, regular, Paint.Align.LEFT);
                    stepper(760, y, ChargePlan.clock(w[0]), 130, new Runnable() { public void run() { w[0] = addMin(w[0], -30); } },
                        new Runnable() { public void run() { w[0] = addMin(w[0], 30); } });
                    text("to", 930, y + 8, 26, DIM, regular, Paint.Align.CENTER);
                    stepper(1100, y, ChargePlan.clock(w[1]), 130, new Runnable() { public void run() { w[1] = addMin(w[1], -30); } },
                        new Runnable() { public void run() { w[1] = addMin(w[1], 30); } });
                }
                // the option, only between the two values the car's own app uses while off-peak is on
                if (ChargePlan.modeOn(car.offPeakMode)) {
                    final int now = ChargePlan.modeOn(e.offPeakMode) ? e.offPeakMode : car.offPeakMode;
                    text("Option", 460, 472, 28, DIM, regular, Paint.Align.LEFT);
                    chip("Prioritize off-peak", 675, 434, 915, 494, now == ChargePlan.MODE_PRIORITY, new Runnable() { public void run() { e.offPeakMode = ChargePlan.MODE_PRIORITY; } });
                    chip("Off-peak only", 930, 434, 1170, 494, now == ChargePlan.MODE_ONLY, new Runnable() { public void run() { e.offPeakMode = ChargePlan.MODE_ONLY; } });
                } else if (car.offPeakMode >= 0) {
                    text("Off-peak charging is off in the car, so it won't use these hours until you switch it on there.", 460, 472, 26, AMBER, regular, Paint.Align.LEFT);
                }
                text("The car's own screen sets weekdays only.", 460, 586, 24, GREY, regular, Paint.Align.LEFT);
            }
            button("Done", 1300, 546, 1460, 610, true, true, done);
            return;
        }
        sheet(420, 50, 1500, 670);
        text("Departures at " + fit(e.name, 24), 460, 114, 32, TEXT, light, Paint.Align.LEFT);
        text("Set them here", 460, 180, 28, TEXT, regular, Paint.Align.LEFT);
        final boolean depSet = e.deps[0].set;
        toggle(1404, 156, depSet, new Runnable() { public void run() {
            for (int k = 0; k < 2; k++) {
                if (depSet) { e.deps[k] = new ChargePlan.Departure(); }
                else {
                    e.deps[k] = car.hasDepartures() ? copyDep(car.deps[k]) : new ChargePlan.Departure();
                    if (e.deps[k].minutes < 0) e.deps[k].minutes = 7 * 60 + 30;
                    e.deps[k].set = true;
                }
            }
        } });
        p.setColor(0xFF1E2731); c.drawRect(460, 210, 1460, 211, p);
        if (!depSet) {
            wrap("Off: " + departuresLine(e, car).replace("Left as the car has them", "the car keeps its own departures") + ".", 460, 268, 960, 26, DIM);
        } else {
            for (int k = 0; k < 2; k++) {
                final ChargePlan.Departure d = e.deps[k];
                float y = 262 + k * 180;
                toggle(484, y - 16, d.on, new Runnable() { public void run() { d.on = !d.on; } });
                if (!d.on) {   // its choices only while it's on
                    text("Departure " + (k + 1) + " off", 548, y + 7, 28, DIM, regular, Paint.Align.LEFT);
                    continue;
                }
                stepper(680, y, ChargePlan.clock(d.minutes), 120, new Runnable() { public void run() { d.minutes = addMin(d.minutes, -10); } },
                    new Runnable() { public void run() { d.minutes = addMin(d.minutes, 10); } });
                for (int i = 0; i < 7; i++) {
                    final int day = i;
                    chip(ChargePlan.DAYS[i].substring(0, 2), 860 + i * 86, y - 30, 860 + i * 86 + 78, y + 30, d.days[i], new Runnable() { public void run() { d.days[day] = !d.days[day]; } });
                }
                float y2 = y + 76;
                chip("Climate", 548, y2 - 30, 698, y2 + 30, d.climate, new Runnable() { public void run() { d.climate = !d.climate; } });
                chip("Defrost", 712, y2 - 30, 862, y2 + 30, d.defrost, new Runnable() { public void run() { d.defrost = !d.defrost; } });
                // the climate temperature, while climate is on (the car's own when never set)
                if (d.climate) stepper(1010, y2, ChargePlan.temp(d.temp, f), 90, new Runnable() { public void run() { d.temp = stepTemp(d.temp, -1); } },
                    new Runnable() { public void run() { d.temp = stepTemp(d.temp, 1); } });
                if (k == 0) { p.setColor(0xFF1E2731); c.drawRect(460, y + 124, 1460, y + 125, p); }
            }
        }
        button("Done", 1290, 588, 1460, 652, true, true, done);
    }

    /** the cost button's text: "Your AC/DC rates", "$0.14/kWh", "$0.14/kWh · free 9 AM–5 PM" */
    /** short time-of-use mark for a place's card */
    private static String touTag(ChargePlan pl) {
        return !pl.tou.on ? "" : !pl.tou.more.isEmpty() ? " · " + (pl.tou.more.size() + 2) + " rates" : pl.tou.rate <= 0 ? " · free hrs" : " · " + rateText(pl.tou.rate) + " hrs";
    }

    private static String costSummary(ChargePlan e) {
        String base = Float.isNaN(e.rate) ? "Your AC/DC rates" : e.rate <= 0 ? "Free" : rateText(e.rate);
        return e.tou.on ? (Float.isNaN(e.rate) ? "Usual rates" : base) + " · " + (e.tou.more.isEmpty() ? e.tou.text() : e.tou.more.size() + 1 + " times with other rates") : base;
    }

    /**
     * A place's cost: its rate, and optionally hours on chosen days with another rate (time of
     * use: free from solar during the day, a cheaper night rate). Saved with Save, like the rest.
     */
    private void costSheet() {
        final ChargePlan e = edit;
        final TimeOfUse all = e.tou;
        touIdx = Math.max(0, Math.min(touIdx, all.more.size()));
        final TimeOfUse t = all.windows().get(touIdx);
        dim(0xB8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, null);
        r.set(420, 24, 1500, 696); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(420, 24, 1500, 696);
        text("Cost at " + e.name, 460, 92, 32, TEXT, light, Paint.Align.LEFT);

        label("Rate", 460, 160);
        text("Per kWh, most of the time", 460, 200, 26, DIM, regular, Paint.Align.LEFT);
        String base = Float.isNaN(e.rate) ? "Your AC/DC rates" : e.rate <= 0 ? "Free" : rateText(e.rate);
        button(base, 1140, 166, 1460, 228, false, true, new Runnable() { public void run() {
            // never an empty box: the head unit's number keys only had a decimal point with one already there (#54)
            final String was = Float.isNaN(e.rate) ? num(prefs().getFloat("homeRate", 0.17f)) : num(e.rate);
            ask("Rate, $ per kWh (0.14, or 14 for 14 cents; 0 = free; empty = your AC/DC rates)", was,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, new Answer() { public void got(String v) {
                    v = v.trim();
                    if (v.isEmpty()) { e.rate = Float.NaN; return; }
                    if (Float.isNaN(e.rate) && v.equals(was)) return;   // OK without a change: still your AC/DC rates
                    float r2 = TimeOfUse.typedRate(v);
                    if (!Float.isNaN(r2)) e.rate = r2;
                } });
        } });

        p.setColor(0xFF1E2731); c.drawRect(460, 244, 1460, 245, p);
        label("Other rates at certain hours", 460, 288);
        if (!all.on) text("e.g. free while solar covers it, a cheaper night rate, or your plan's peak hours", 460, 322, 24, GREY, regular, Paint.Align.LEFT);
        toggle(1404, 262, all.on, new Runnable() { public void run() { all.on = !all.on; } });
        if (all.on) {
            // one chip per window, by its hours; the chosen one's settings below
            int n = all.more.size() + 1, cw = n > 3 ? 144 : 238;   // four or more: by their start
            for (int i = 0; i < n; i++) {
                final int k = i;
                TimeOfUse w = all.windows().get(i);
                chip(n > 3 ? ChargePlan.clock(w.start) : w.hours(), 460 + i * cw, 310, 460 + i * cw + cw - 8, 366, n > 1 && i == touIdx, new Runnable() { public void run() { touIdx = k; } });
            }
            if (n < TimeOfUse.MAX) chip("+ Add", 460 + n * cw, 310, 460 + n * cw + 96, 366, false, new Runnable() { public void run() {
                if (all.add() != null) touIdx = all.more.size();
            } });
            text("From", 460, 416, 26, DIM, regular, Paint.Align.LEFT);
            stepper(660, 408, ChargePlan.clock(t.start), 130, new Runnable() { public void run() { t.start = addMin(t.start, -30); } },
                new Runnable() { public void run() { t.start = addMin(t.start, 30); } });
            text("to", 830, 416, 26, DIM, regular, Paint.Align.CENTER);
            stepper(1000, 408, ChargePlan.clock(t.end), 130, new Runnable() { public void run() { t.end = addMin(t.end, -30); } },
                new Runnable() { public void run() { t.end = addMin(t.end, 30); } });
            for (int i = 0; i < 7; i++) {
                final int d = i;
                chip(ChargePlan.DAYS[i].substring(0, 2), 460 + i * 86, 450, 460 + i * 86 + 78, 508, t.days[i], new Runnable() { public void run() { t.days[d] = !t.days[d]; } });
            }
            text("Rate in these hours", 460, 558, 26, DIM, regular, Paint.Align.LEFT);
            chip("Free", 900, 520, 1020, 580, t.rate <= 0, new Runnable() { public void run() { t.rate = 0; } });
            button(t.rate <= 0 ? "Other rate…" : rateText(t.rate), 1036, 520, 1300, 580, false, true, new Runnable() { public void run() {
                ask("Rate in these hours, $ per kWh (0.14, or 14 for 14 cents; 0 = free)", t.rate <= 0 ? "0.00" : num(t.rate),
                    InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, new Answer() { public void got(String v) {
                        float r2 = TimeOfUse.typedRate(v);
                        if (!Float.isNaN(r2)) t.rate = r2;
                    } });
            } });
            if (n > 1) button("Remove", 1316, 520, 1460, 580, false, true, new Runnable() { public void run() { all.remove(touIdx); touIdx = Math.max(0, touIdx - 1); } });
            text("Same times: all day", 1460, 416, 24, GREY, regular, Paint.Align.RIGHT);
        } else {
            text("Off: every session here uses the rate above.", 460, 400, 26, GREY, regular, Paint.Align.LEFT);
        }
        boolean spot = com.nemesis.kilowatch.core.Geofence.hasSpot(e);
        wrap(spot ? "Sessions here are priced by when the energy went in, so a charge that runs into other hours is split."
                + (all.on && !all.more.isEmpty() ? " Where two of these overlap, the first counts." : "")
                : "Used once this place has a spot: that's how Kilowatch knows the car is here.",
            460, 622, 800, 24, spot ? GREY : AMBER);
        button("Done", 1290, 598, 1460, 662, true, true, new Runnable() { public void run() { costEdit = false; } });
    }

    /** a quick preset's sheet: its name, limits and current; saved here, sent from the card */
    private void presetSheet() {
        final ChargePlan e = presetEdit;
        final int i = presetIdx;
        final Context ctx = getContext();
        dim(0xB8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, null);
        r.set(460, 90, 1460, 630); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(460, 90, 1460, 630);
        text(fit(e.name, 28), 500, 154, 32, TEXT, light, Paint.Align.LEFT);
        button("Rename", 1270, 112, 1420, 172, false, true, new Runnable() { public void run() {
            ask("Preset name", e.name, InputType.TYPE_CLASS_TEXT, new Answer() { public void got(String v) { if (!v.isEmpty()) e.name = v; } });
        } });

        label("Charge limits · 1% steps", 500, 222);
        text("AC", 500, 276, 28, DIM, regular, Paint.Align.LEFT);
        stepper(660, 268, e.acLimit + "%", 80, new Runnable() { public void run() { e.acLimit = clamp(e.acLimit - 1, 50, 100); } },
            new Runnable() { public void run() { e.acLimit = clamp(e.acLimit + 1, 50, 100); } });
        text("DC", 820, 276, 28, DIM, regular, Paint.Align.LEFT);
        stepper(980, 268, e.dcLimit + "%", 80, new Runnable() { public void run() { e.dcLimit = clamp(e.dcLimit - 1, 50, 100); } },
            new Runnable() { public void run() { e.dcLimit = clamp(e.dcLimit + 1, 50, 100); } });

        label("AC charging current", 500, 352);
        for (int k = 0; k < 3; k++) {
            final int v = k;
            chip(ChargePlan.CURRENT[k], 500 + k * 208, 368, 500 + k * 208 + 196, 430, e.current == v, new Runnable() { public void run() { e.current = v; } });
        }
        text("A preset only sets these; off-peak hours and departures stay as the car has them.", 500, 480, 24, GREY, regular, Paint.Align.LEFT);

        ChargePlan d = Plans.defaultPreset(i);
        final boolean asCame = d.name.equals(e.name) && d.acLimit == e.acLimit && d.dcLimit == e.dcLimit && d.current == e.current;
        button("Reset", 500, 542, 670, 606, false, !asCame, new Runnable() { public void run() {
            ChargePlan d2 = Plans.defaultPreset(i);
            e.name = d2.name; e.acLimit = d2.acLimit; e.dcLimit = d2.dcLimit; e.current = d2.current;
        } });
        button("Cancel", 1056, 542, 1232, 606, false, true, new Runnable() { public void run() { presetIdx = -1; } });
        button("Save", 1248, 542, 1420, 606, true, true, new Runnable() { public void run() {
            if (asCame) Plans.resetPreset(ctx, i); else Plans.savePreset(ctx, i, e);
            presetIdx = -1;
        } });
    }

    /**
     * Tonight's Smart charging plan: the battery level through the night as two charts on one
     * clock, what the car would do on its own (charge from plug-in or its own off-peak start, then
     * sit at your limit) above what Smart charging set (wait, charge to tomorrow's limit, ready
     * shortly before you leave, warm up), with the night shaded and the differences as figures.
     */
    private void tonightSheet(Snapshot snap) {
        final com.nemesis.kilowatch.core.Tonight t = SmartCharge.tonight(getContext());
        dim(0xC8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, null);
        r.set(300, 40, 1620, 680);
        glowRect(r, 18, 18, 0x40000000);
        p.clearShadowLayer();
        p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(300, 40, 1620, 680);
        button("Done", 1410, 598, 1580, 662, true, true, new Runnable() { public void run() { tonightOpen = false; } });
        if (t == null) {
            text("Tonight", 340, 100, 32, TEXT, light, Paint.Align.LEFT);
            wrap("Nothing planned: the car charges as usual. " + SmartCharge.status, 340, 160, 1200, 26, DIM);
            return;
        }
        final boolean f = snap != null && snap.fahrenheit;
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        long[] full = t.waitingFull();

        // heading, then the differences as figures on the right
        smartMark(370, 108, 64, true);
        text("Tonight" + (t.where.isEmpty() ? "" : " at " + t.where), 418, 100, 32, TEXT, light, Paint.Align.LEFT);
        text((t.departure > 0 ? "You usually leave at " + Format.clock(t.departure) : t.kwGuess ? "Charging speed not learned yet" : String.format(java.util.Locale.US, "Charges at about %.1f kW", t.kw)),
            418, 132, 24, DIM, regular, Paint.Align.LEFT);
        float tr = 1580;
        if (t.warm && t.departure > 0)
            tr = tile(tr, ChargePlan.tempOk(t.warmTemp) ? ChargePlan.temp(t.warmTemp, f) : "On", t.defrost ? "warm-up, defrost" : "warm-up", AMBER);
        tr = tile(tr, t.start < 0 ? "None" : t.target + "%", t.start < 0 ? "charge tonight" : t.target < t.limit ? "tonight's limit (" + t.limit + "%)" : "your limit", GREEN);
        if (t.departure > 0 && full[0] - full[1] >= 10 * 60000L)
            tile(tr, com.nemesis.kilowatch.core.Tonight.span(full[0] - full[1]), "less waiting", CYAN);

        // the clock: from plug-in (or the car's own start) to an hour after leaving
        long t0 = Math.min(t.at, t.usualStart > 0 ? t.usualStart : t.at);
        long last = Math.max(t.departure > 0 ? t.departure : 0, Math.max(t.usualEnd, t.end));
        long t1 = Math.max(t0 + 2 * 3600000L, last + 3600000L);
        final float L = 560, R = 1580, top1 = 186, top2 = 330, LH = 118;
        // lanes, the night shaded across both, the hours
        for (float tp : new float[] { top1, top2 }) {
            r.set(L, tp, R, tp + LH); p.setColor(0xFF131C25); c.drawRoundRect(r, 12, 12, p);
        }
        int save = c.save();
        c.clipRect(L, top1, R, top2 + LH);
        java.util.Calendar k = java.util.Calendar.getInstance(tz);
        k.setTimeInMillis(t0); k.set(java.util.Calendar.HOUR_OF_DAY, 21); k.set(java.util.Calendar.MINUTE, 0); k.set(java.util.Calendar.SECOND, 0);
        k.add(java.util.Calendar.DAY_OF_MONTH, -1);
        float[] nights = { -1, -1, -1 };
        for (int n = 0; n < 3; n++, k.add(java.util.Calendar.DAY_OF_MONTH, 1)) {
            long ns = k.getTimeInMillis(), ne = ns + 9 * 3600000L;   // 9 PM to 6 AM
            if (ne <= t0 || ns >= t1) continue;
            float a = tx(ns, t0, t1, L, R), b2 = tx(ne, t0, t1, L, R);
            p.setColor(0x5A050A10); c.drawRect(a, top1, b2, top2 + LH, p);
            nights[n] = b2 - a > 60 ? (a + b2) / 2 : -1;
        }
        c.restoreToCount(save);
        for (float mx : nights) if (mx > 0) { moon(mx, top1 - 16); text("night", mx + 14, top1 - 11, 24, GREY, regular, Paint.Align.LEFT); }
        int step = t1 - t0 > 12 * 3600000L ? 3 : t1 - t0 > 6 * 3600000L ? 2 : 1;
        float leaveX = t.departure > 0 ? tx(t.departure, t0, t1, L, R) : -999;
        for (long h = com.nemesis.kilowatch.core.Tonight.firstHour(t0, tz); h <= t1; h += 3600000L) {
            k.setTimeInMillis(h);
            int hr = k.get(java.util.Calendar.HOUR_OF_DAY);
            if (hr % step != 0) continue;
            float x = tx(h, t0, t1, L, R);
            p.setColor(0x14FFFFFF);
            c.drawRect(x, top1 + 4, x + 1, top1 + LH - 4, p);
            c.drawRect(x, top2 + 4, x + 1, top2 + LH - 4, p);
            if (Math.abs(x - leaveX) > 140) text((hr % 12 == 0 ? 12 : hr % 12) + (hr < 12 ? " AM" : " PM"), x, top2 + LH + 28, 24, GREY, regular, Paint.Align.CENTER);
        }

        // the two charts
        float lo = Math.max(0, (float) Math.floor((t.soc - 15) / 10f) * 10);
        text("On its own", 340, top1 + 50, 28, TEXT, regular, Paint.Align.LEFT);
        text(t.usualStart > t.at + 60000 ? "waits for off-peak" : "charges at plug-in", 340, top1 + 76, 24, GREY, regular, Paint.Align.LEFT);
        levelChart(t0, t1, L, R, top1, LH, lo, t.at, t.usualStart, t.usualEnd, t.departure, t.soc, t.limit, AMBER,
            "sits at " + t.limit + "%" + (full[0] > 0 ? " \u00b7 " + com.nemesis.kilowatch.core.Tonight.span(full[0]) : ""));
        text("Smart charging", 340, top2 + 50, 28, CYAN, regular, Paint.Align.LEFT);
        text(t.start < 0 ? "no charge tonight" : t.jit ? "charges just in time" : "charges for tomorrow",
            340, top2 + 76, 24, GREY, regular, Paint.Align.LEFT);
        if (t.start < 0) {
            levelChart(t0, t1, L, R, top2, LH, lo, t.at, -1, -1, t.departure, t.soc, Math.round(t.soc), BLUE,
                "no charge needed \u00b7 " + Math.round(t.soc) + "% covers tomorrow");
        } else {
            levelChart(t0, t1, L, R, top2, LH, lo, t.at, t.start, t.end, t.departure, t.soc, t.target, GREEN,
                "ready at " + t.target + "%" + (full[1] > 0 ? " \u00b7 " + com.nemesis.kilowatch.core.Tonight.span(full[1]) : ""));
        }
        // warming before leaving: a warm glow over the last half hour, with its temperature
        if (t.warm && t.departure > 0) {
            float a = tx(t.departure - 30 * 60000L, t0, t1, L, R), b2 = tx(t.departure, t0, t1, L, R);
            p.setShader(cachedV(top2, top2 + LH, tint(AMBER, 0x70), tint(AMBER, 0x08)));
            r.set(a, top2, b2, top2 + LH); c.drawRect(r, p);
            p.setShader(null);
            heatIcon(a - 34, top2 + 24, 22, AMBER);
            if (ChargePlan.tempOk(t.warmTemp)) text(ChargePlan.temp(t.warmTemp, f), a - 40, top2 + 30, 24, AMBER, medium, Paint.Align.RIGHT);
        }
        // leaving, and now
        if (t.departure > 0) {
            p.setColor(0xCCE8EEF2); c.drawRect(leaveX - 1, top1 - 6, leaveX + 1, top2 + LH + 6, p);
            pill("Leave " + Format.clock(t.departure), leaveX, top2 + LH + 28, 0xFFE8EEF2, 0xFF0B1218);
        }
        long now = System.currentTimeMillis();
        if (now > t0 && now < t1) {
            float x = tx(now, t0, t1, L, R);
            p.setColor(tint(CYAN, 0xAA));
            for (float y = top1; y < top2 + LH; y += 10) c.drawRect(x - 1, y, x + 1, y + 5, p);
            p.setColor(CYAN); c.drawCircle(x, top1 - 6, 4, p);
            text("now", x, top1 - 16, 24, CYAN, medium, Paint.Align.CENTER);
        }

        // in words
        float y = 552;
        if (t.departure > 0) {
            text("On its own the battery waits " + com.nemesis.kilowatch.core.Tonight.span(full[0]) + " at " + t.limit + "% before you leave; "
                + (t.start < 0 ? "tonight it doesn't charge at all." : "with Smart charging, " + com.nemesis.kilowatch.core.Tonight.span(full[1]) + " at " + t.target + "%."),
                340, y, 24, TEXT, regular, Paint.Align.LEFT);
            y += 30;
        }
        StringBuilder b = new StringBuilder();
        if (t.jit && t.start > 0) b.append("Charging about ").append(Format.clock(t.start)).append("\u2013").append(Format.clock(t.end)).append(". ");
        b.append("Your own settings go back when you unplug.");
        if (t.kwGuess) b.append(String.format(java.util.Locale.US, " Times assume %.1f kW until %s's speed is learned.", t.kw, t.where));
        text(b.toString(), 340, y, 24, DIM, regular, Paint.Align.LEFT);
    }

    private final java.util.HashMap<String, Shader> sheetShaders = new java.util.HashMap<String, Shader>();

    /**
     * Smart charging's mark (docs/assets/smart-charging-icon.svg): a crescent moon holding the
     * bolt, a small sparkle for what it learns; on the app icon's dark tile when tile is set.
     * Drawn from the SVG's own geometry (512 units, centred at cx, cy, size wide).
     */
    void smartMark(float cx, float cy, float size, boolean tile) {
        float k = size / 512f, ox = cx - 256 * k, oy = cy - 256 * k;
        plain = com.nemesis.kilowatch.core.Skin.light();   // its light moon needs the dark tile
        if (tile || plain) {
            r.set(ox, oy, ox + 512 * k, oy + 512 * k);
            p.setShader(cachedDiag("tile" + (int) ox + "," + (int) oy + "," + (int) size, r.left, r.top, r.right, r.bottom, 0xFF1F2E3B, 0xFF0A1118));
            c.drawRoundRect(r, 112 * k, 112 * k, p);
            p.setShader(null);
            p.setColor(0x1A3DC4E6); c.drawCircle(cx, cy, 170 * k, p);
        }
        // the crescent: the long way round the moon's circle, back along the circle cut out of it
        path.reset();
        RectF o = new RectF(ox + (256 - 160) * k, oy + (270 - 160) * k, ox + (256 + 160) * k, oy + (270 + 160) * k);
        RectF in = new RectF(ox + (346 - 146) * k, oy + (190 - 146) * k, ox + (346 + 146) * k, oy + (190 + 146) * k);
        path.arcTo(o, -102.46f, -238.35f, true);
        path.arcTo(in, 65.26f, 146.22f, false);
        path.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(cachedDiag("moon" + (int) ox + "," + (int) oy + "," + (int) size, o.left, o.top, o.left + o.width() * 0.4f, o.bottom, 0xFF5FD6F2, 0xFF2A9FC4));
        c.drawPath(path, p);
        p.setShader(null);
        // the bolt
        float[] b = { 350, 122, 280, 216, 330, 216, 320, 286, 398, 191, 348, 191 };
        path.reset();
        for (int i = 0; i < b.length; i += 2) {
            float x = ox + b[i] * k, y = oy + b[i + 1] * k;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
        p.setColor(0xFFF2FBFE); c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(10 * k); p.setStrokeJoin(Paint.Join.ROUND); c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        // the sparkle
        float[] st = { 140, 112, 148, 132, 168, 140, 148, 148, 140, 168, 132, 148, 112, 140, 132, 132 };
        path.reset();
        for (int i = 0; i < st.length; i += 2) {
            float x = ox + st[i] * k, y = oy + st[i + 1] * k;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.close();
        p.setColor(GREEN); c.drawPath(path, p);
        plain = false;
    }

    /** a kept diagonal gradient, by name */
    private Shader cachedDiag(String key, float x0, float y0, float x1, float y1, int c0, int c1) {
        Shader g = sheetShaders.get(key);
        if (g == null) {
            if (sheetShaders.size() > 60) sheetShaders.clear();
            sheetShaders.put(key, g = new LinearGradient(x0, y0, x1, y1, c0, c1, Shader.TileMode.CLAMP));
        }
        return g;
    }

    /** a kept vertical gradient (Android 4.4's GPU renderer makes a texture per shader object) */
    private Shader cachedV(float y0, float y1, int c0, int c1) {
        String key = (int) y0 + "," + (int) y1 + "," + c0 + "," + c1;
        Shader g = sheetShaders.get(key);
        if (g == null) {
            if (sheetShaders.size() > 60) sheetShaders.clear();
            sheetShaders.put(key, g = new LinearGradient(0, y0, 0, y1, sk(c0), sk(c1), Shader.TileMode.CLAMP));
        }
        return g;
    }

    /** a figure tile right-aligned at rr: the value large, what it is small; returns where the next one ends */
    private float tile(float rr, String value, String what, int color) {
        p.setTextSize(24); p.setTypeface(regular);
        float w = Math.max(150, p.measureText(what) + 36);
        p.setTextSize(32); p.setTypeface(medium);
        w = Math.max(w, p.measureText(value) + 36);
        float l = rr - w;
        r.set(l, 60, rr, 144);
        p.setColor(tint(color, 0x14)); c.drawRoundRect(r, 14, 14, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(tint(color, 0x55)); c.drawRoundRect(r, 14, 14, p);
        p.setStyle(Paint.Style.FILL);
        text(value, l + 18, 102, 32, color, medium, Paint.Align.LEFT);
        text(what, l + 18, 128, 24, GREY, regular, Paint.Align.LEFT);
        return l - 12;
    }

    /** a card that opens to edit (Plan page edit mode): a cyan outline */
    private void editable(float l, float t, float rr, float b) {
        r.set(l, t, rr, b);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(tint(CYAN, 0xAA));
        c.drawRoundRect(r, 16, 16, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(tint(CYAN, 0x10)); c.drawRoundRect(r, 16, 16, p);
    }

    /** a pencil in a ring, centred at x, y */
    private void pencil(float x, float y, int color) {
        p.setColor(0xFF0F171F); c.drawCircle(x, y, 17, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(tint(color, 0x99)); c.drawCircle(x, y, 17, p);
        p.setStyle(Paint.Style.FILL);
        // the pencil, tip down-left at 45°
        path.reset();
        path.moveTo(x - 7, y + 7);
        path.lineTo(x - 5, y + 1);
        path.lineTo(x + 3, y - 7);
        path.lineTo(x + 7, y - 3);
        path.lineTo(x - 1, y + 5);
        path.close();
        p.setColor(color); c.drawPath(path, p);
    }

    /** centred text on a dark plate, for over the glow */
    private void plate(String s, float cx, float y, float size, int color) {
        p.setTextSize(size); p.setTypeface(medium);
        float w = p.measureText(s) / 2 + 18;
        r.set(cx - w, y - size - 2, cx + w, y + size * 0.45f);
        p.setStyle(Paint.Style.FILL); p.setColor(0xD9080D12); c.drawRoundRect(r, 14, 14, p);
        text(s, cx, y, size, color, medium, Paint.Align.CENTER);
    }

    /** a small pill with centred text */
    private void pill(String s, float cx, float cy, int bg, int fg) {
        p.setTextSize(24); p.setTypeface(medium);
        float w = p.measureText(s) + 22;
        r.set(cx - w / 2, cy - 20, cx + w / 2, cy + 14);
        inked = true; p.setColor(bg); inked = false; c.drawRoundRect(r, 17, 17, p);
        text(s, cx, cy + 6, 24, fg, medium, Paint.Align.CENTER);
    }

    /** a crescent moon over the night's band */
    private void moon(float x, float y) {
        p.setColor(0xFF8FA3B5); c.drawCircle(x, y, 7, p);
        p.setColor(0xFF0F171F); c.drawCircle(x + 4, y - 3, 6, p);
    }

    /**
     * One night as the battery level: flat at the plug-in level while waiting, rising while
     * charging (easing off near the end, as a charge does), then flat at the end level until
     * leaving; each part filled in its colour, the line on top lit, the levels marked.
     */
    private void levelChart(long t0, long t1, float l, float rr, float top, float h, float lo,
                            long at, long start, long end, long dep, float soc, int to, int endColor, String endText) {
        float yb = top + h - 6, yt = top + 30;
        float ys = yb - (soc - lo) / (100 - lo) * (yb - yt), ye = yb - (to - lo) / (100 - lo) * (yb - yt);
        float xa = tx(at, t0, t1, l, rr), xd = tx(dep > 0 ? Math.max(dep, Math.max(end, at)) : t1, t0, t1, l, rr);
        boolean charge = start >= 0;
        float xs = charge ? tx(start, t0, t1, l, rr) : xd, xe = charge ? Math.max(tx(end, t0, t1, l, rr), xs + 3) : xd;
        int save = c.save();
        r.set(l, top, rr, top + h);
        c.clipRect(l, top, rr, top + h);
        // waiting
        if (xs - xa > 1) area(xa, xs, ys, ys, yb, 0xFF6F8496, false);
        // charging: an eased rise
        if (charge) area(xs, xe, ys, ye, yb, CYAN, true);
        // at the end level until leaving
        if (xd - xe > 1) area(xe, xd, charge ? ye : ys, charge ? ye : ys, yb, endColor, false);
        c.restoreToCount(save);
        // marks: the plug-in level, the end level, a bolt where charging starts
        if (charge && xs - xa < 30) text(Math.round(soc) + "%", xa - 16, ys + (squeeze < 1 ? 20 : 5), 24, DIM, regular, Paint.Align.RIGHT);   // charging from plug-in
        else text(Math.round(soc) + "%", xa + 8, ys - 12, 24, DIM, regular, Paint.Align.LEFT);
        if (charge) {
            p.setColor(0xFF0F171F); c.drawCircle(xs, ys, 11, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(CYAN); c.drawCircle(xs, ys, 11, p); p.setStyle(Paint.Style.FILL);
            bolt(xs, ys, 0.75f, CYAN);
            pill(to + "%", Math.min(xe + 26, rr - 30), ye - 14, endColor, 0xFF0B1218);
        }
        // captions in each part, above its line where the line runs near the bottom
        float yw = ys > yb - 34 ? ys - 10 : yb - 12, yend = (charge ? ye : ys) > yb - 34 ? (charge ? ye : ys) - 10 : yb - 12;
        float mid = (Math.max(xe, xa) + xd) / 2;
        p.setTextSize(24);
        if (xd - xe > p.measureText(endText) + 20) text(endText, mid, yend, 24, TEXT, medium, Paint.Align.CENTER);
        else if (!charge) text(endText, (xa + xd) / 2, yend, 24, TEXT, medium, Paint.Align.CENTER);
        if (charge && xe - xs > 120) text("charging", (xs + xe) / 2 + 14, yb - 12, 24, TEXT, regular, Paint.Align.CENTER);
        if (charge && xs - xa > 110) text("waiting", (xa + xs) / 2, yw, 24, TEXT, regular, Paint.Align.CENTER);
    }

    /** a filled stretch under a level line, lit along the top; eased: a charge's curve */
    private void area(float x0, float x1, float y0, float y1, float yb, int color, boolean eased) {
        path.reset();
        path.moveTo(x0, yb);
        path.lineTo(x0, y0);
        if (eased) path.cubicTo(x0 + (x1 - x0) * 0.55f, y1 + (y0 - y1) * 0.05f, x1 - (x1 - x0) * 0.2f, y1, x1, y1);
        else path.lineTo(x1, y1);
        path.lineTo(x1, yb);
        path.close();
        p.setShader(cachedV(Math.min(y0, y1), yb, tint(color, 0x80), tint(color, 0x06)));
        c.drawPath(path, p);
        p.setShader(null);
        // the line on top, with a soft glow under it
        path.reset();
        path.moveTo(x0, y0);
        if (eased) path.cubicTo(x0 + (x1 - x0) * 0.55f, y1 + (y0 - y1) * 0.05f, x1 - (x1 - x0) * 0.2f, y1, x1, y1);
        else path.lineTo(x1, y1);
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(8); p.setColor(tint(color, 0x30)); c.drawPath(path, p);
        p.setStrokeWidth(2.5f); p.setColor(color); c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** a time on the sheet's clock */
    private static float tx(long t, long t0, long t1, float l, float rr) {
        return l + Math.max(0, Math.min(1, (t - t0) / (float) (t1 - t0))) * (rr - l);
    }

    /** the selected place's spot (geofence): saved from the car's position, with a radius */
    private void spot() {
        final ChargePlan e = edit;
        label("Spot", 160, 518);
        if (Plans.isElse(getContext(), placeIdx)) {
            wrap("Sent automatically when you plug in away from your other places.", 160, 552, 370, 24, GREY);
            return;
        }
        boolean has = com.nemesis.kilowatch.core.Geofence.hasSpot(e);
        // a spot is saved while parked: a position up to 10 min old is still where the car is
        long age = Monitor.fixAge();
        final boolean fix = age < 600000;
        String why = "ok".equals(Monitor.gps) || Monitor.gps.startsWith("waiting") ? "no GPS position yet" : Monitor.gps;
        String line = has ? "Saved: sent when you arrive"
            : fix ? age > 60000 ? "Not set · position " + age / 60000 + " min old" : "Not set: park here and save it"
            : "Not set (" + why + ")";
        text(fitW(line, 372, 24), 160, 548, 24, has ? CYAN : fix ? GREY : AMBER, regular, Paint.Align.LEFT);
        text("Radius", 160, 594, 24, DIM, regular, Paint.Align.LEFT);
        stepper(390, 586, e.radius + " m", 90, new Runnable() { public void run() { e.radius = clamp(e.radius - 50, 50, 1000); } },
            new Runnable() { public void run() { e.radius = clamp(e.radius + 50, 50, 1000); } });
        button("Save this spot", 152, 626, 400, 686, false, fix, new Runnable() { public void run() {
            e.lat = Monitor.lat; e.lon = Monitor.lon;
            Plans.savePlace(getContext(), placeIdx, e);
        } });
        button("Clear", 412, 626, 536, 686, false, has, new Runnable() { public void run() {
            e.lat = Double.NaN; e.lon = Double.NaN;
            Plans.savePlace(getContext(), placeIdx, e);
        } });
    }

    private static ChargePlan.Departure copyDep(ChargePlan.Departure d) {
        ChargePlan.Departure x = new ChargePlan.Departure();
        x.minutes = d.minutes; x.days = d.days.clone(); x.on = d.on; x.climate = d.climate; x.defrost = d.defrost; x.temp = d.temp;
        return x;
    }

    // ---------------------------------------------------------------- history and one session

    /** History's six-month chart: 0 energy charged, 1 driving efficiency, 2 battery care */
    static int chart;
    private float[][] careMonths;   // Care.monthly for the chart, refreshed every 30 s
    private long careAt;

    /** the pack size for the efficiency figures: the car's, else the default */
    private static float capKwh() {
        Snapshot s = Monitor.latest;
        return s == null || Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
    }

    /** History's battery care: hours plugged in at 90 % or more per month, the average level under each */
    private void careChart(List<Sessions.Session> h, String[] names, int lastMonth) {
        long now = System.currentTimeMillis();
        final int high = prefs().getInt("careHigh", com.nemesis.kilowatch.core.Care.HIGH);
        // the level it counts from: a tap goes to the next one
        chip("> " + high + "%", 488, 630, 608, 688, true, new Runnable() { public void run() {
            prefs().edit().putInt("careHigh", com.nemesis.kilowatch.core.Care.next(high)).apply(); careMonths = null;
        } });
        if (careMonths == null || now - careAt > 30000) {
            careMonths = com.nemesis.kilowatch.core.Care.monthly(SmartCharge.events(getContext()), h, lastMonth - 5, 6, java.util.TimeZone.getDefault(), high);
            careAt = now;
        }
        float[][] m = careMonths;
        float max = 1;
        boolean any = false;
        for (float[] x : m) { max = Math.max(max, x[0]); any |= x[1] > 0; }
        for (int i = 0; i < 6; i++) {
            float x = 170 + i * 74, top = 566 - 84 * m[i][0] / max;
            if (m[i][1] > 0) {
                if (m[i][0] >= 0.5f) { r.set(x, top, x + 46, 566); p.setColor(i == 5 ? CYAN : 0xFF2A4A57); c.drawRoundRect(r, 6, 6, p); }
                text(Math.round(m[i][0]) + (least > 0 ? "" : " h"), x + 23, Math.min(top, 562) - (least > 0 ? 5 : 8), 24, TEXT, regular, Paint.Align.CENTER);
                text(Math.round(com.nemesis.kilowatch.core.Care.average(m[i])) + "%", x + 23, least > 0 ? 621 : 618, 24, DIM, regular, Paint.Align.CENTER);
            }
            text(names[i], x + 23, least > 0 ? 590 : 592, 24, DIM, regular, Paint.Align.CENTER);
        }
        if (!any) {
            wrap("Fills in from now on: Kilowatch notes each plug-in and unplug, and counts the hours the battery sits above " + high + "%.", 160, 470, 448, 24, GREY);
            return;
        }
        float[] t = m[5];
        text(Math.round(t[0]) + " of " + Math.round(t[1]) + " h above " + high + "%", 160, 652, 26, TEXT, regular, Paint.Align.LEFT);
        text("plugged in, this month", 160, 680, 24, GREY, regular, Paint.Align.LEFT);
    }

    private void history() {
        List<Sessions.Session> h = Monitor.sessions == null ? null : Monitor.sessions.history();
        glass(128, 24, 640, 696);
        Calendar cal = Calendar.getInstance();
        int month = cal.get(Calendar.MONTH), year = cal.get(Calendar.YEAR);
        float kwh = 0, cost = 0, home = 0, free = 0, wall = 0;
        if (h != null) for (Sessions.Session x : h) {
            cal.setTimeInMillis(x.end);
            if (cal.get(Calendar.MONTH) == month && cal.get(Calendar.YEAR) == year) {
                kwh += x.kwh; cost += x.cost; wall += Float.isNaN(x.wallKwh) ? x.kwh : x.wallKwh; if (!"dc".equals(x.kind)) home += x.kwh;
                free += x.freeKwh;
            }
        }
        Calendar today = Calendar.getInstance();   // the calendar month so far
        int dom = today.get(Calendar.DAY_OF_MONTH);
        label("This month \u00b7 " + new java.text.SimpleDateFormat("MMM", java.util.Locale.US).format(today.getTime()) + " 1" + (dom > 1 ? "\u2013" + dom : ""), 160, 70);
        float w = text(Format.num(kwh, 1), 160, 170, 72, TEXT, light, Paint.Align.LEFT);
        text("kWh", 160 + w + 8, 170, 32, DIM, regular, Paint.Align.LEFT);
        if (wall - kwh >= 0.05f) text("About " + Format.num(wall, 1) + " kWh from the wall", 160, least > 0 ? 205 : 198, 24, GREY, regular, Paint.Align.LEFT);
        text(Format.money(cost), 160, 268, 56, TEXT, light, Paint.Align.LEFT);
        if (kwh > 0) {
            float f = home / kwh;
            r.set(160, 300, 608, 316); p.setColor(AMBER); c.drawRoundRect(r, 8, 8, p);
            r.set(160, 300, 160 + 448 * f, 316); p.setColor(CYAN); c.drawRoundRect(r, 8, 8, p);
            text("AC " + Math.round(f * 100) + "%", 160, 346, 24, CYAN, regular, Paint.Align.LEFT);
            text("DC " + Math.round((1 - f) * 100) + "%", 608, 346, 24, AMBER, regular, Paint.Align.RIGHT);
            if (free >= 0.05f) text(Format.num(free, 1) + " kWh in free hours", 160, 378, 24, CYAN, regular, Paint.Align.LEFT);
        }
        // last six months: energy charged, or driving efficiency with the outside temperature
        if (h != null && !h.isEmpty()) {
            Snapshot ls = Monitor.latest;
            boolean eff = chart == 1 && ls != null, care = chart == 2;
            String[] names = new String[6];
            Calendar k = Calendar.getInstance();
            int lastMonth = k.get(Calendar.YEAR) * 12 + k.get(Calendar.MONTH);
            float[] m = new float[6];
            for (int i = 5; i >= 0; i--) {
                names[i] = new java.text.SimpleDateFormat("MMM", java.util.Locale.US).format(k.getTime());
                int mm = k.get(Calendar.MONTH), yy = k.get(Calendar.YEAR);
                for (Sessions.Session x : h) { cal.setTimeInMillis(x.end); if (cal.get(Calendar.MONTH) == mm && cal.get(Calendar.YEAR) == yy) m[i] += x.kwh; }
                k.add(Calendar.MONTH, -1);
            }
            float[][] e = eff ? Sessions.monthly(h, capKwh(), lastMonth - 5, 6, java.util.TimeZone.getDefault()) : null;
            label("6 months", 160, 428);
            chip("kWh", 292, 394, 368, 450, !eff && !care, new Runnable() { public void run() { chart = 0; } });
            if (ls != null) chip(ls.miles ? "mi/kWh" : "kWh/100", 376, 394, 508, 450, eff, new Runnable() { public void run() { chart = 1; } });
            chip("Care", 516, 394, 608, 450, care, new Runnable() { public void run() { chart = 2; } });
            if (care) careChart(h, names, lastMonth);
            else {
            float[] v = new float[6];
            float max = 0;
            for (int i = 0; i < 6; i++) {
                if (eff) v[i] = e[i][1] > 0 ? (ls.miles ? e[i][0] / 1.609344f / e[i][1] : e[i][1] / e[i][0] * 100) : 0;
                else v[i] = m[i];
                max = Math.max(max, v[i]);
            }
            if (max <= 0) max = 1;
            // efficiency bars start from 70 % of the lowest month, so a winter drop shows
            float lo = 0;
            if (eff) { lo = max; for (float q : v) if (q > 0) lo = Math.min(lo, q); lo *= 0.7f; }
            // efficiency: each month in the colour of how it compares with all six
            float ek = 0, ew = 0;
            if (eff) for (float[] q : e) { ek += q[0]; ew += q[1]; }
            float avg = ew <= 0 || ek <= 0 ? 0 : ls.miles ? ek / 1.609344f / ew : ew / ek * 100;
            boolean any = false;
            for (int i = 0; i < 6; i++) {
                float x = 170 + i * 74, top = 566 - (eff ? 16 + 68 * (v[i] - lo) / Math.max(0.01f, max - lo) : 100 * v[i] / max);
                if (v[i] > 0) {
                    any = true;
                    r.set(x, top, x + 46, 566); p.setColor(eff && avg > 0 ? tint(Math.abs(monthTone(ls, v[i], avg)) < 8 ? CYAN : tone(monthTone(ls, v[i], avg)), i == 5 ? 0xFF : 0x99) : i == 5 ? CYAN : 0xFF2A4A57); c.drawRoundRect(r, 6, 6, p);
                    if (eff) text(Format.num(v[i], 1), x + 23, top - 8, 24, TEXT, regular, Paint.Align.CENTER);
                }
                text(names[i], x + 23, least > 0 ? 590 : 592, 24, DIM, regular, Paint.Align.CENTER);
                if (eff && !Float.isNaN(e[i][2]))
                    text(Math.round(ls.fahrenheit ? e[i][2] * 1.8f + 32 : e[i][2]) + "°", x + 23, least > 0 ? 621 : 618, 24, GREY, regular, Paint.Align.CENTER);
            }
            if (eff && !any) wrap("Fills in from the next charges: it needs the odometer at each one.", 160, 490, 448, 24, GREY);
            // driving between charges, over about the last 300 miles (500 km)
            float[] d = Sessions.recent(h, capKwh(), 480);
            if (d != null && ls != null)
                text(Format.efficiency(ls, d[0], d[1]) + " over the last " + Format.dist(ls, d[0]) + " " + Format.unit(ls),
                    160, least > 0 ? 668 : 652, 26, TEXT, regular, Paint.Align.LEFT);
            }
        }
        if (least == 0 && (chart != 2 || h == null || h.isEmpty())) text("From the battery level × size", 160, 682, 24, GREY, regular, Paint.Align.LEFT);

        glass(664, 24, 1896 + E, 696);
        chip("Charges", 700, 40, 846, 102, !showDrives, new Runnable() { public void run() { showDrives = false; } });
        chip("Drives", 858, 40, 994, 102, showDrives && !showTrips, new Runnable() { public void run() { showDrives = true; showTrips = false; drivesFrom = 0; } });
        chip("Trips", 1006, 40, 1130, 102, showDrives && showTrips, new Runnable() { public void run() { showDrives = showTrips = true; } });
        if (showDrives) { if (showTrips) trips(); else drives(); return; }
        if (h == null || h.isEmpty()) {
            text("None yet: sessions show here once the car has charged.", 700, 150, 26, DIM, regular, Paint.Align.LEFT);
            return;
        }
        final int all = h.size();
        if (all > LIST_ROWS) {
            button("Newer", 1572 + E, 40, 1706 + E, 102, false, chargesFrom > 0, new Runnable() { public void run() { chargesFrom = Math.max(0, chargesFrom - LIST_ROWS); } });
            button("Older", 1722 + E, 40, 1856 + E, 102, false, chargesFrom + LIST_ROWS < all, new Runnable() { public void run() { if (chargesFrom + LIST_ROWS < all) chargesFrom += LIST_ROWS; } });
        } else text("Tap one for its details", 1856 + E, 84, 24, GREY, regular, Paint.Align.RIGHT);
        float y = 150;
        for (int i = h.size() - 1 - chargesFrom, n = 0; i >= 0 && n < LIST_ROWS; i--, n++, y += 68) {
            final Sessions.Session x = h.get(i);
            int A = "dc".equals(x.kind) ? AMBER : CYAN;
            text(Format.day(x.end), 700, y, 26, TEXT, regular, Paint.Align.LEFT);
            text(kind(x), 800, y, 26, A, regular, Paint.Align.LEFT);
            text(fitW(x.where.isEmpty() ? x.place : x.where, 190 + E / 4, 26), 926, y, 26, DIM, regular, Paint.Align.LEFT);
            // the part of the battery it filled
            float bl = 1140 + E / 3, bw = 130;
            p.setColor(0xFF12222A); r.set(bl, y - 16, bl + bw, y - 1); c.drawRoundRect(r, 4, 4, p);
            p.setColor(A); r.set(bl + bw * x.soc0 / 100, y - 16, bl + Math.max(bw * x.soc0 / 100 + 4, bw * x.soc1 / 100), y - 1); c.drawRoundRect(r, 4, 4, p);
            text(Format.pct(x.soc0) + " \u2192 " + Format.pct(x.soc1) + "%", 1290 + E / 3, y, 26, TEXT, regular, Paint.Align.LEFT);
            text(Format.num(x.kwh, 1) + " kWh", 1560 + E / 2, y, 26, TEXT, regular, Paint.Align.RIGHT);
            int pc = priced(x);
            String each = x.kwh > 0.05f ? perKwh(x) : "";
            float ew = text(each, 1730 + E * 3 / 4, y, 26, tone(pc), regular, Paint.Align.RIGHT);
            if (pc != UNKNOWN && Math.abs(pc) >= 8) mark(1730 + E * 3 / 4 - ew - 22, y - 9, pc);
            text(Format.money(x.cost), 1856 + E, y, 26, TEXT, regular, Paint.Align.RIGHT);
            p.setColor(0xFF1E2731); c.drawRect(700, y + 25, 1856 + E, y + 26, p);
            hit(700, y - 42, 1856 + E, y + 25, new Runnable() { public void run() { session = x; } });
        }
    }

    // ------------------------------------------------------------ the drive log (core/Drives)

    /** a month's efficiency against the average, as more or less energy used */
    private static int monthTone(Snapshot s, float v, float avg) { return Math.round((s.miles ? avg / v : v / avg) * 100 - 100); }

    boolean showDrives;                                  // History lists drives, not charges
    boolean showTrips;                                   // ... or the regular trips among them (core/Trips)
    String trip;                                         // one opened: "from\nto"
    private List<Trips.Route> routesAre;
    private int routesN = -1;
    private long routesAt;

    private List<Trips.Route> routes() {
        List<com.nemesis.kilowatch.core.Drives.Drive> l = Monitor.drives == null ? new ArrayList<com.nemesis.kilowatch.core.Drives.Drive>() : Monitor.drives.history();
        long now = System.currentTimeMillis();
        if (routesAre == null || routesN != l.size() || Math.abs(now - routesAt) > 3600000) {
            routesAre = Trips.routes(l, now);
            routesN = l.size(); routesAt = now;
        }
        return routesAre;
    }

    private Trips.Route tripRoute() {
        for (Trips.Route r : routes()) if ((r.from + "\n" + r.to).equals(trip)) return r;
        return null;
    }

    private static String over(int pc) { return Math.abs(pc) < 8 ? "about usual" : Math.abs(pc) + "% " + (pc > 0 ? "more" : "less"); }

    /** History > Trips: the regular ones, with what they usually take and how the last one went */
    private void trips() {
        Snapshot s = Monitor.latest;
        List<Trips.Route> l = routes();
        if (l.isEmpty() || s == null) {
            wrap(prefs().getBoolean("driveLog", true) ? "None yet. A trip shows here after " + Trips.MIN + " drives between the same two of your places, each with its spot saved."
                : "The drive log is off (Settings > Help and privacy).", 700, 150, 1100 + E, 26, DIM);
            return;
        }
        text("What each one usually takes", 1856 + E, 84, 24, GREY, regular, Paint.Align.RIGHT);
        float y = 156;
        for (int i = 0; i < l.size() && i < 6; i++, y += 90) {
            final Trips.Route t = l.get(i);
            com.nemesis.kilowatch.core.Drives.Drive d = t.last();
            float[] u = Trips.usual(t, d);
            text(fitW(t.from + " \u2192 " + t.to, 420 + E / 3, 30), 700, y, 30, TEXT, regular, Paint.Align.LEFT);
            text(t.runs.size() + " drives \u00b7 " + Format.num(s.miles ? t.km / 1.609344f : t.km, 1) + " " + Format.unit(s), 700, y + 32, 24, DIM, regular, Paint.Align.LEFT);
            text(Format.num(t.kwh(), 1) + " kWh", 1290 + E / 3, y, 30, TEXT, regular, Paint.Align.RIGHT);
            text(Format.efficiency(s, t.usual[0], t.usual[0] * t.kwh() / t.km), 1290 + E / 3, y + 32, 24, DIM, regular, Paint.Align.RIGHT);
            splitBar(new float[] { t.usual[1], t.usual[2], t.usual[3], t.usual[4] }, 1340 + E / 2, 1540 + E / 2, y - 12, y + 4);
            if (u != null) {
                int pc = Trips.more(u, d);
                float lw = text("Last: " + over(pc), 1856 + E, y, 26, tone(pc), regular, Paint.Align.RIGHT);
                if (Math.abs(pc) >= 8) mark(1856 + E - lw - 28, y - 9, pc);
                text(Format.day(d.start), 1856 + E, y + 32, 24, DIM, regular, Paint.Align.RIGHT);
            }
            p.setColor(0xFF1E2731); c.drawRect(700, y + 47, 1856 + E, y + 48, p);
            hit(700, y - 42, 1856 + E, y + 47, new Runnable() { public void run() { trip = t.from + "\n" + t.to; } });
        }
    }

    /** one regular trip: what it usually takes, and its last drives side by side */
    private void trip(Trips.Route t) {
        Snapshot s = Monitor.latest;
        if (s == null) { waiting(); return; }
        float u = s.miles ? 1.609344f : 1;
        final Drives.Drive last = t.last();
        float[] us = Trips.usual(t, last);
        int pc = us == null ? UNKNOWN : Trips.more(us, last);
        glass(128, 24, 640, 696);
        label(t.runs.size() + " drives" + (t.detours > 0 ? ", " + t.detours + " more another way" : ""), 160, 66);
        text(fitW(t.from + " \u2192 " + t.to, 448, 30), 160, 104, 30, CYAN, regular, Paint.Align.LEFT);
        hero(Format.num(t.kwh(), 1), "kWh usually", 160, 200);
        if (pc != UNKNOWN) badge(160, 222, pc, Math.abs(pc) < 8 ? "Last time: about usual" : "Last time: " + Math.abs(pc) + "% " + (pc > 0 ? "more" : "less"));
        effGauge(s, 160, 608, 290, t.km / t.kwh(), Float.NaN);
        float y = 382;
        line("Efficiency", Format.efficiency(s, t.km, t.kwh()), y, TEXT); y += 43;
        line("Distance", Format.num(t.km / u, 1) + " " + Format.unit(s), y, TEXT); y += 43;
        line("Time", Math.max(1, Math.round(t.ms / 60000f)) + " min", y, TEXT); y += 43;
        if (!Float.isNaN(t.rate)) { line("Cost", "about " + Format.money(Math.max(0, t.kwh()) * t.rate), y, TEXT); y += 43; }
        Drives.Drive best = null;
        for (Drives.Drive d : t.runs) if (d.kwh() > 0 && (best == null || d.kwh() / d.km() < best.kwh() / best.km())) best = d;
        if (best != null) line("Best", Format.num(best.kwh(), 1) + " kWh, " + Format.day(best.start), y, GREEN);
        button("Back", 160, 622, 320, 686, false, true, new Runnable() { public void run() { trip = null; showDrives = showTrips = true; } });

        glass(664, 24, 1896 + E, 696);
        float end = 1868 + E, l = 752, top = 176, bottom = 526;
        text("Its last drives", 692, 76, 32, TEXT, regular, Paint.Align.LEFT);
        text(us == null ? "" : fitW("Last time: " + tripWhy(us, last), 1150 + E, 26), 692, 114, 26, DIM, regular, Paint.Align.LEFT);
        int n = Math.min(12, t.runs.size()), from = t.runs.size() - n;
        float max = t.kwh();
        for (int i = from; i < t.runs.size(); i++) { float q = 0; for (float v : t.runs.get(i).wh) q += Math.max(0, v); max = Math.max(max, q / 1000); }
        max = max <= 4 ? (float) Math.ceil(max * 2) / 2 : max <= 20 ? (float) Math.ceil(max) : (float) Math.ceil(max / 5) * 5;   // a round number on top
        float step = (end - l) / 12f, wide = Math.min(56, step - 22);
        grid(l, top, end, bottom, 12, 4);
        text(Format.num(max, max < 4 ? 1 : 0), l - 12, top + 8, 24, DIM, regular, Paint.Align.RIGHT);
        text("0", l - 12, bottom + 8, 24, DIM, regular, Paint.Align.RIGHT);
        text("kWh", 692, bottom + 34, 24, DIM, regular, Paint.Align.LEFT);
        for (int i = 0; i < n; i++) {
            final Drives.Drive d = t.runs.get(from + i);
            float x = l + step * (i + 0.5f), b = bottom;
            float[] w = Trips.usual(t, d);
            int q = w == null ? UNKNOWN : Trips.more(w, d);
            for (int k = 0; k < 4; k++) {
                if (d.wh[k] <= 0) continue;
                float h = (bottom - top) * d.wh[k] / 1000 / max;
                p.setStyle(Paint.Style.FILL); p.setColor(USE[k]);
                r.set(x - wide / 2, b - h + (h > 4 ? 2 : 0), x + wide / 2, b); c.drawRoundRect(r, 3, 3, p);
                b -= h;
            }
            // how it did: its energy in the colour of the verdict, an arrow beside it when it isn't about usual
            boolean odd = q != UNKNOWN && Math.abs(q) >= 8;
            String kw = Format.num(d.kwh(), 1);
            p.setTextSize(24); p.setTypeface(medium);
            float tw = p.measureText(kw), tx = x - (tw + (odd ? 20 : 0)) / 2;
            if (odd) mark(tx, bottom + 25, q);
            text(kw, tx + (odd ? 20 : 0), bottom + 34, 24, odd ? tone(q) : TEXT, medium, Paint.Align.LEFT);
            text(Format.day(d.start), x, bottom + 66, 24, DIM, regular, Paint.Align.CENTER);
            if (!Float.isNaN(d.outC)) text(Format.temp(s, Math.round(d.outC)), x, bottom + 96, 24, GREY, regular, Paint.Align.CENTER);
            hit(l + step * i, top, l + step * (i + 1), bottom + 104, new Runnable() { public void run() { drive = d; } });
        }
        float ly = bottom - (bottom - top) * t.kwh() / max;
        p.setColor(0xFFF2FBFE);
        for (float x = l; x < end; x += 18) c.drawRect(x, ly - 1.5f, Math.min(end, x + 10), ly + 1.5f, p);
        float kx = 692;
        for (int k = 0; k < 4; k++) {
            r.set(kx, 656, kx + 16, 672); p.setColor(USE[k]); c.drawRoundRect(r, 4, 4, p);
            kx += 26 + text(Power.NAMES[k], kx + 26, 672, 24, DIM, regular, Paint.Align.LEFT) + 28;
        }
        text((com.nemesis.kilowatch.core.Skin.light() ? "Dashed line: usual" : "White line: usual"), end, 672, 24, DIM, regular, Paint.Align.RIGHT);
    }

    /** "8.1 kWh, usually 6.9: 17% more than usual, mostly climate." */
    private static String tripWhy(float[] us, com.nemesis.kilowatch.core.Drives.Drive d) {
        String w = com.nemesis.kilowatch.core.Drives.why(d, us);
        return Format.num(d.kwh(), 1) + " kWh, usually " + Format.num(Trips.usualKwh(us, d), 1) + (w.isEmpty() || w.startsWith("About") ? "." : ": " + w);
    }

    private Trips.Next nextIs;
    private String nextKey;

    /** parked at one of the owner's places: the usual next outing from here, or null */
    private Trips.Next nextTrip(Snapshot s) {
        if (Monitor.drives == null || Monitor.place.isEmpty() || Float.isNaN(s.soc) || !(s.park || !s.carOn)) return null;
        String k = Monitor.place + "/" + Monitor.drives.history().size() + "/" + s.time / 600000;
        if (!k.equals(nextKey)) {
            nextKey = k;
            nextIs = Trips.next(Monitor.drives.history(), Monitor.place, s.time, java.util.TimeZone.getDefault());
        }
        return nextIs;
    }
    com.nemesis.kilowatch.core.Drives.Drive drive;       // one opened
    private int chargesFrom;
    private int drivesFrom;                              // how many newer ones are paged past
    private static final int LIST_ROWS = 8;

    private static String route(com.nemesis.kilowatch.core.Drives.Drive d) {
        if (d.from.isEmpty() && d.to.isEmpty()) return "";
        if (d.from.equals(d.to)) return "Round trip from " + d.from;
        return d.from.isEmpty() ? "To " + d.to : d.to.isEmpty() ? "From " + d.from : d.from + " \u2192 " + d.to;
    }

    private void drives() {
        final List<com.nemesis.kilowatch.core.Drives.Drive> l = Monitor.drives == null ? new ArrayList<com.nemesis.kilowatch.core.Drives.Drive>() : Monitor.drives.history();
        Snapshot s = Monitor.latest;
        if (l.isEmpty() || s == null) {
            text(prefs().getBoolean("driveLog", true) ? "None yet: each drive shows here once the car is switched off." : "The drive log is off (Settings > Help and privacy).", 700, 150, 26, DIM, regular, Paint.Align.LEFT);
            return;
        }
        if (l.size() > LIST_ROWS) {
            button("Newer", 1572 + E, 40, 1706 + E, 102, false, drivesFrom > 0, new Runnable() { public void run() { drivesFrom = Math.max(0, drivesFrom - LIST_ROWS); } });
            button("Older", 1722 + E, 40, 1856 + E, 102, false, drivesFrom + LIST_ROWS < l.size(), new Runnable() { public void run() { if (drivesFrom + LIST_ROWS < l.size()) drivesFrom += LIST_ROWS; } });
        }
        float y = 150;
        for (int i = l.size() - 1 - drivesFrom, n = 0; i >= 0 && n < LIST_ROWS; i--, n++, y += 68) {
            final com.nemesis.kilowatch.core.Drives.Drive d = l.get(i);
            text(Format.day(d.start), 700, y, 26, TEXT, regular, Paint.Align.LEFT);
            text(Format.clock(d.start), 790 + Math.min(24, E / 8), y, 24, DIM, regular, Paint.Align.LEFT);
            text(fitW(route(d), 250 + E / 4, 26), 910 + Math.min(60, E / 4), y, 26, DIM, regular, Paint.Align.LEFT);
            text(Format.num(s.miles ? d.km() / 1.609344f : d.km(), 1) + " " + Format.unit(s), 1290 + E / 3, y, 26, TEXT, regular, Paint.Align.RIGHT);
            text(Format.num(d.kwh(), 1) + " kWh", 1420 + E / 2, y, 26, TEXT, regular, Paint.Align.RIGHT);
            splitBar(d.wh, 1440 + E / 2, 1560 + E / 2, y - 15, y - 1);
            int pc = against(usualFor(d), d);   // its efficiency in the colour of how it compares
            float ew = text(Format.efficiency(s, d.km(), d.kwh()), 1740 + E * 3 / 4, y, 26, tone(pc), regular, Paint.Align.RIGHT);
            if (pc != UNKNOWN && Math.abs(pc) >= 8) markEff(s, 1740 + E * 3 / 4 - ew - 22, y - 9, pc);
            text(Float.isNaN(d.rate) ? "" : Format.money(d.cost()), 1856 + E, y, 26, TEXT, regular, Paint.Align.RIGHT);
            p.setColor(0xFF1E2731); c.drawRect(700, y + 25, 1856 + E, y + 26, p);
            hit(700, y - 42, 1856 + E, y + 25, new Runnable() { public void run() { drive = d; } });
        }
    }

    /** the four shares as one bar */
    private void splitBar(float[] wh, float l, float rr, float t, float b) {
        float sum = 0; int parts = 0;
        for (float v : wh) if (v > 0) { sum += v; parts++; }
        if (sum <= 0) return;
        float room = rr - l - 2 * (parts - 1) - 3 * parts, at = l;
        for (int i = 0; i < 4; i++) if (wh[i] > 0) {
            float w = 3 + room * wh[i] / sum;
            r.set(at, t, at + w, b); p.setColor(USE[i]); c.drawRoundRect(r, 3, 3, p);
            at += w + 2;
        }
    }

    private void drive(Drives.Drive d) {
        Snapshot s = Monitor.latest;
        if (s == null) { waiting(); return; }
        float hours = (d.end - d.start) / 3600000f, u = s.miles ? 1.609344f : 1;
        float[] same = Trips.usual(Trips.of(routes(), d), d), us = usualFor(d);
        int pc = against(us, d);
        glass(128, 24, 640, 696);
        label(Format.day(d.start) + " \u00b7 " + Format.clock(d.start) + " \u2013 " + Format.clock(d.end), 160, 66);
        text(fitW(route(d).isEmpty() ? "Drive" : route(d), 448, 30), 160, 104, 30, CYAN, regular, Paint.Align.LEFT);
        String[] e = halves(Format.efficiency(s, d.km(), d.kwh()));
        hero(e[0], e[1], 160, 200);
        if (pc != UNKNOWN) badge(160, 222, pc, used(pc));
        else text(us == null ? "No usual yet to compare with" : "Too short to compare", 160, 252, 26, DIM, regular, Paint.Align.LEFT);
        effGauge(s, 160, 608, 290, d.kwh() > 0 ? d.km() / d.kwh() : Float.NaN, us == null ? Float.NaN : 1000 * us[0] / (us[1] + us[2] + us[3] + us[4]));
        float y = 382;
        line("Distance", Format.num(d.km() / u, 1) + " " + Format.unit(s), y, TEXT); y += 43;
        line("Energy", Format.num(d.kwh(), 1) + " kWh", y, TEXT); y += 43;
        if (!Float.isNaN(d.soc0) && !Float.isNaN(d.soc1)) { line("Battery", Format.pct(d.soc0) + "% \u2192 " + Format.pct(d.soc1) + "%", y, TEXT); y += 43; }
        if (!Float.isNaN(d.rate)) { line("Cost", "about " + Format.money(d.cost()), y, TEXT); y += 43; }
        if (hours > 0.02f) { line("Average speed", Math.round(d.km() / u / hours) + (s.miles ? " mph" : " km/h"), y, TEXT); y += 43; }
        if (!Float.isNaN(d.outC)) line("Outside", Format.temp(s, Math.round(d.outC)), y, TEXT);
        button("Back", 160, 622, 320, 686, false, true, new Runnable() { public void run() { drive = null; } });

        glass(664, 24, 1896 + E, 696);
        float end = 1868 + E;
        chip("Energy", end - 300, 40, end - 156, 98, !driveStyle, new Runnable() { public void run() { driveStyle = false; } });
        chip("Driving", end - 144, 40, end, 98, driveStyle, new Runnable() { public void run() { driveStyle = true; } });
        if (driveStyle) { driving(s, d, end); return; }
        text("Where the energy went", 692, 76, 32, TEXT, regular, Paint.Align.LEFT);
        String why = same != null ? tripWhy(same, d) : Drives.why(d, us);
        text(fitW(why.isEmpty() ? (us == null ? "Compared with your usual once there are more drives." : "") : why, end - 692, 26), 692, 130, 26, DIM, regular, Paint.Align.LEFT);
        splitBar(d.wh, 692, end, 152, 186);
        // per distance, this drive over the usual; a part that made a real difference is in its colour
        float max = 1, sum = 0, was = 0;
        for (int i = 0; i < 4; i++) {
            max = Math.max(max, Math.max(d.wh[i] / d.km(), us == null ? 0 : us[i + 1] / us[0]));
            sum += Math.max(0, d.wh[i]);
            if (us != null) was += us[i + 1] / us[0];
        }
        float bl = 1010, br = end - 250;
        String per = " Wh/" + Format.unit(s);
        for (int i = 0; i < 4; i++) {
            float yy = 238 + i * (Float.isNaN(d.regen) ? 104 : 82), a = Math.max(0, d.wh[i] / d.km()), b = us == null ? 0 : Math.max(0, us[i + 1] / us[0]);
            int part = pc == UNKNOWN || was <= 0 ? UNKNOWN : Math.round((a - b) / was * 100);
            boolean moved = part != UNKNOWN && Math.abs(part) >= 8;
            p.setStyle(Paint.Style.FILL); p.setColor(tint(USE[i], 0x2C)); c.drawCircle(724, yy, 32, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(USE[i]); c.drawCircle(724, yy, 32, p); p.setStyle(Paint.Style.FILL);
            useIcon(i, 724, yy, TEXT);
            text(Power.NAMES[i], 776, yy - 4, 28, TEXT, regular, Paint.Align.LEFT);
            text(Format.num(d.wh[i] / 1000f, 2) + " kWh \u00b7 " + share(Math.max(0, d.wh[i]), sum), 776, yy + 28, 24, DIM, regular, Paint.Align.LEFT);
            p.setColor(0xFF0F1D24); r.set(bl, yy - 13, br, yy + 13); c.drawRoundRect(r, 6, 6, p);
            if (a > 0) {
                String key = "u" + i + "," + (int) bl + "," + (int) br;
                Shader g = cardShaders.get(key);
                if (g == null) cardShaders.put(key, g = new LinearGradient(bl, 0, br, 0, tint(USE[i], 0x99), USE[i], Shader.TileMode.CLAMP));
                p.setColor(0xFFFFFFFF); p.setShader(g); r.set(bl, yy - 13, bl + Math.max(6, (br - bl) * a / max), yy + 13); c.drawRoundRect(r, 6, 6, p); p.setShader(null);
            }
            float vw = text(Math.round(d.wh[i] / d.km() * u) + per, end, yy - 2, 28, moved ? tone(part) : TEXT, regular, Paint.Align.RIGHT);
            if (moved) mark(end - vw - 28, yy - 12, part);
            if (us != null) {
                float x = bl + (br - bl) * b / max;
                p.setColor(0xFFF2FBFE); r.set(x - 1.5f, yy - 20, x + 1.5f, yy + 20); c.drawRoundRect(r, 1.5f, 1.5f, p);
                text("usual " + Math.round(us[i + 1] / us[0] * u), end, yy + 28, 24, DIM, regular, Paint.Align.RIGHT);
            }
        }
        if (!Float.isNaN(d.regen)) recovered(d, bl, br, end);
        String marks = com.nemesis.kilowatch.core.Skin.light() ? "Dark marks" : "White marks";
        text(us == null ? "" : same != null ? marks + ": your usual from " + d.from + " to " + d.to : marks + ": your usual, over the last " + Format.dist(s, us[0]) + " " + Format.unit(s), 692, 670, 24, GREY, regular, Paint.Align.LEFT);
    }

    private boolean driveStyle;   // a drive's page shows how it was driven

    /** what the motors used, and the part braking gave back */
    private void recovered(Drives.Drive d, float bl, float br, float end) {
        float used = d.wh[0] + d.regen, share = Style.back(d), usual = Style.usualBack(Trips.of(routes(), d), Monitor.drives.history(), d), yy = 588;
        if (Float.isNaN(share)) return;
        p.setStyle(Paint.Style.FILL); p.setColor(0xFF1B3038); c.drawRect(692, 530, end, 531, p);
        p.setColor(tint(GREEN, 0x2C)); c.drawCircle(724, yy, 32, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(GREEN); c.drawCircle(724, yy, 32, p);
        p.setColor(TEXT); p.setStrokeWidth(2.6f); r.set(711, yy - 13, 737, yy + 13); c.drawArc(r, -40, 285, false, p);   // round and back
        p.setStyle(Paint.Style.FILL);
        path.reset(); path.moveTo(725, yy - 19); path.lineTo(725, yy - 5); path.lineTo(715, yy - 12); path.close(); c.drawPath(path, p);
        text("Recovered", 776, yy - 4, 28, TEXT, regular, Paint.Align.LEFT);
        text("by slowing down", 776, yy + 28, 24, DIM, regular, Paint.Align.LEFT);
        // the whole bar is what the motors used; the green end came back
        float at = br - (br - bl) * Math.min(1, share);
        p.setColor(tint(USE[0], 0x77)); r.set(bl, yy - 20, br, yy + 20); c.drawRoundRect(r, 6, 6, p);
        p.setColor(GREEN); r.set(at, yy - 20, br, yy + 20); c.drawRoundRect(r, 6, 6, p);
        p.setColor(0x66070D11);
        for (float x = at + 14; x < br - 4; x += 14) { path.reset(); path.moveTo(x, yy - 6); path.lineTo(x - 6, yy); path.lineTo(x, yy + 6); path.lineTo(x + 3, yy + 6); path.lineTo(x - 3, yy); path.lineTo(x + 3, yy - 6); path.close(); c.drawPath(path, p); }
        text("Motors used " + Format.num(used / 1000f, 2) + " kWh", bl, yy + 50, 24, DIM, regular, Paint.Align.LEFT);
        if (!Float.isNaN(usual)) { float x = br - (br - bl) * Math.min(1, usual); p.setColor(0xFFF2FBFE); r.set(x - 1.5f, yy - 27, x + 1.5f, yy + 27); c.drawRoundRect(r, 1.5f, 1.5f, p); }
        text("+" + Format.num(d.regen / 1000f, 2) + " kWh", end, yy - 2, 28, GREEN, regular, Paint.Align.RIGHT);
        text(Math.round(share * 100) + "%" + (Float.isNaN(usual) ? " came back" : ", usual " + Math.round(usual * 100) + "%"), end, yy + 28, 24, DIM, regular, Paint.Align.RIGHT);
    }

    private static final String[] STEPS = { "Your usual", "Speed", "Starts and stops", "Climate", "Everything else", "This drive" };

    /** from the usual to this drive, a step for each thing that changed it: up used more, down less */
    private void steps(float[] v, boolean same, float end) {
        float l = 692, top = 214, bottom = 408, col = (end - l) / 6, wide = Math.min(132, col - 36);
        // the scale shows the steps: the two totals are cut off below, and fade out to say so
        float lo = Math.min(v[0], v[5]), hi = Math.max(v[0], v[5]), at = v[0];
        for (int i = 1; i < 5; i++) { at += v[i]; lo = Math.min(lo, at); hi = Math.max(hi, at); }
        float least = Math.max(0.05f, Math.abs(v[0]) * 0.12f);
        if (hi - lo < least) { float m = (hi + lo) / 2; lo = m - least / 2; hi = m + least / 2; }
        float px = (bottom - top - 56) / (hi - lo);
        // the two that are down to the driver, together
        r.set(l + col + 4, 154, l + 3 * col - 4, 450); p.setStyle(Paint.Style.FILL); p.setColor(0x1A5CD3F2); c.drawRoundRect(r, 12, 12, p);
        text(same ? "How you drove" : "Speed and roads", l + 2 * col, 184, 24, CYAN, regular, Paint.Align.CENTER);
        at = v[0];
        for (int i = 0; i < 6; i++) {
            float x = l + col * (i + 0.5f), was = at;
            boolean whole = i == 0 || i == 5;
            if (whole) at = v[i]; else at += v[i];
            float y = top + (hi - at) * px, y0 = whole ? bottom : top + (hi - was) * px;
            boolean some = !whole && Math.abs(v[i]) >= Math.max(0.02f, Math.abs(v[0]) * 0.02f);
            int color = whole ? TEXT : !some ? TEXT : v[i] > 0 ? AMBER : GREEN;
            if (i > 0) {   // on from the one before
                float y1 = top + (hi - (i == 5 ? at : was)) * px;
                p.setColor(0xFF4A6570);
                for (float q = x - col + wide / 2 + 3; q < x - wide / 2 - 2; q += 9) c.drawRect(q, y1 - 1, Math.min(q + 5, x - wide / 2 - 2), y1 + 1, p);
            }
            r.set(x - wide / 2, Math.min(y, y0) - (whole ? 0 : 2), x + wide / 2, Math.max(y, y0) + (whole ? 0 : 2));
            if (whole) {
                int cc = i == 0 ? 0xFF5E7E8C : 0xFF2AA3C7;
                p.setColor(0xFFFFFFFF); p.setShader(new LinearGradient(0, y, 0, bottom, cc, tint(cc, 0x10), Shader.TileMode.CLAMP));
                c.drawRoundRect(r, 6, 6, p); p.setShader(null);
                p.setColor(0xFF0A151A);   // a break: the bar goes on further down than drawn
                for (int k = 0; k < 2; k++) {
                    float b = bottom - 30 + k * 12;
                    path.reset(); path.moveTo(x - wide / 2 - 2, b + 5); path.lineTo(x + wide / 2 + 2, b - 5); path.lineTo(x + wide / 2 + 2, b); path.lineTo(x - wide / 2 - 2, b + 10); path.close();
                    c.drawPath(path, p);
                }
            } else { p.setColor(some ? color : 0xFF7F98A3); c.drawRoundRect(r, 4, 4, p); }
            String say = whole ? Format.num(v[i], 1) + " kWh" : (v[i] >= 0.005f ? "+" : v[i] <= -0.005f ? "\u2212" : "") + Format.num(Math.abs(v[i]), 2);
            text(say, x, whole || v[i] >= 0 ? r.top - 10 : r.bottom + 28, 26, color, medium, Paint.Align.CENTER);
            text(STEPS[i], x, 438, 24, whole || i <= 2 ? TEXT : DIM, regular, Paint.Align.CENTER);
        }
    }

    /** how it was driven, and whether that helped (core/Style) */
    private void driving(Snapshot s, Drives.Drive d, float end) {
        text("Your driving", 692, 76, 32, TEXT, regular, Paint.Align.LEFT);
        if (!Style.known(d)) {
            wrap(d.style.km <= 0 ? "Nothing here for this drive. Kilowatch started following how you drive in 0.2.0, and needs the car's speed for it."
                    + (ChargePort.speedError == null ? "" : " Speed: " + ChargePort.speedError)
                : d.km() < 1.6f ? "Too short to say anything about."
                : "The car's speed was only seen for part of this drive, or didn't agree with the odometer, so nothing is worked out from it. By speed: "
                    + Format.num((float) d.style.km / (s.miles ? 1.609344f : 1), 1) + " " + Format.unit(s) + " of " + Format.num(d.km() / (s.miles ? 1.609344f : 1), 1) + ".", 692, 150, end - 692, 28, DIM);
            return;
        }
        float u = s.miles ? 1.609344f : 1;
        Trips.Route route = Trips.of(routes(), d);
        Style.Usual us = Style.usual(route, Monitor.drives.history(), d);
        Style y = d.style;
        if (us == null) text("Compared with your usual once there are more drives.", 692, 130, 26, DIM, regular, Paint.Align.LEFT);
        else {
            boolean same = Style.sameTrip(route, d);
            int[] v = Style.parts(d, us);
            int by = v[Style.SPEED] + v[Style.STOPS];
            text(Style.verdict(v, same), 692, 130, 26, Math.abs(by) < 4 ? TEXT : by > 0 ? AMBER : GREEN, regular, Paint.Align.LEFT);
            steps(Style.steps(d, us), same, end);
        }
        float top = us == null ? 176 : 466, w = (end - 692 - 3 * 14) / 4;
        Style o = us == null ? null : us.style;
        tile(692, top, w, "Speed on the move", String.valueOf(Math.round(y.speed() / u)), s.miles ? "mph" : "km/h", o == null ? "without stops" : "usual " + Math.round(o.speed() / u));
        tile(692 + (w + 14), top, w, "Hard starts", String.valueOf(y.go), "", o == null ? "" : often(o.go / o.km * y.km));
        tile(692 + 2 * (w + 14), top, w, "Hard braking", String.valueOf(y.brake), "", o == null ? "" : often(o.brake / o.km * y.km));
        tile(692 + 3 * (w + 14), top, w, "Stops", String.valueOf(y.stops), Math.round(y.stopped / 60) + " min", o == null ? "" : often(o.stops / o.km * y.km));
        // the distance by how fast the road was
        float by = top + 138, room = end - 692 - 4, at = 692;
        double fast = Math.max(0, y.km - y.town - y.road);
        double[] part = { y.town, y.road, fast };
        int[] shade = { 0xFF2AA3C7, 0xFF3FC9A0, 0xFFC6E84E };
        String[] name = s.miles ? new String[] { "under 30 mph", "30 to 55", "over 55" } : new String[] { "under 50 km/h", "50 to 90", "over 90" };
        float kx = 692;
        if (o != null) {   // the usual under it, thinner
            double[] op = { o.town, o.road, Math.max(0, o.km - o.town - o.road) };
            float ox = 692;
            for (int i = 0; i < 3; i++) {
                float pw = (float) (room * op[i] / o.km);
                p.setStyle(Paint.Style.FILL); p.setColor(tint(shade[i], 0x77));
                if (pw >= 1) { r.set(ox, by + 20, ox + pw, by + 26); c.drawRoundRect(r, 3, 3, p); ox += pw + 2; }
            }
        }
        for (int i = 0; i < 3; i++) {
            float pw = (float) (room * part[i] / y.km);
            p.setStyle(Paint.Style.FILL); p.setColor(shade[i]);
            if (pw >= 1) { r.set(at, by, at + pw, by + 16); c.drawRoundRect(r, 4, 4, p); at += pw + 2; }
            r.set(kx, by + 40, kx + 16, by + 56); c.drawRoundRect(r, 4, 4, p);
            kx += 26 + text(name[i] + ": " + Math.round(part[i] / y.km * 100) + "%", kx + 26, by + 56, 24, DIM, regular, Paint.Align.LEFT) + 28;
        }
        text(us == null ? "" : "Estimated. Thin bar: your usual", end, by + 56, 24, GREY, regular, Paint.Align.RIGHT);
    }

    /** the usual count over this drive's distance */
    private static String often(double n) { return n > 0 && n < 0.5 ? "usual under 1" : "usual " + Math.round(n); }

    private void tile(float l, float t, float w, String name, String v, String unit, String under) {
        p.setStyle(Paint.Style.FILL); p.setColor(0xFF0F1D24); r.set(l, t, l + w, t + 122); c.drawRoundRect(r, 12, 12, p);
        text(name, l + 18, t + 32, 24, DIM, regular, Paint.Align.LEFT);
        float x = text(v, l + 18, t + 76, 40, TEXT, light, Paint.Align.LEFT);
        text(unit, l + 26 + x, t + 76, 24, DIM, regular, Paint.Align.LEFT);
        text(under, l + 18, t + 108, 24, GREY, regular, Paint.Align.LEFT);
    }

    private static String kind(Sessions.Session x) {
        return "dc".equals(x.kind) ? "DC" : "away".equals(x.kind) ? "While off" : "AC";
    }

    private static boolean power(List<float[]> sm) {
        for (float[] v : sm) if (!Float.isNaN(v[2]) && v[2] > 0) return true;
        return false;
    }

    private void session(Sessions.Session x) {
        List<float[]> sm = Monitor.sessions == null ? new ArrayList<float[]>() : Monitor.sessions.samples(x);
        boolean dc = "dc".equals(x.kind);
        int A = dc ? AMBER : CYAN;
        Snapshot ls = Monitor.latest;
        float hours = (x.end - x.start) / 3600000f;
        glass(128, 24, 640, 696);
        label(Format.day(x.end) + " \u00b7 " + Format.clock(x.start) + " \u2013 " + Format.clock(x.end), 160, 66);
        String at = x.where.isEmpty() ? x.place : x.where;
        text(fitW(kind(x) + (at.isEmpty() ? "" : " \u00b7 " + at), 448, 30), 160, 104, 30, A, regular, Paint.Align.LEFT);
        hero((x.estimated ? "\u2248" : "") + Format.num(x.kwh, 1), "kWh", 160, 200);
        text(Format.money(x.cost), 608, 200, 48, TEXT, light, Paint.Align.RIGHT);
        int pc = priced(x);
        if (pc != UNKNOWN) badge(160, 222, pc, perKwh(x) + " per kWh" + (Math.abs(pc) < 8 ? ", as usual" : x.cost < 0.005f ? "" : ", " + Math.abs(pc) + "% " + (pc > 0 ? "more" : "less")));
        else if (x.kwh > 0.05f) text(perKwh(x) + " per kWh", 160, 252, 26, DIM, regular, Paint.Align.LEFT);
        // the part of the battery it filled
        p.setStyle(Paint.Style.FILL); p.setColor(0xFF0F1D24); r.set(160, 290, 608, 312); c.drawRoundRect(r, 5, 5, p);
        float b0 = 160 + 448 * x.soc0 / 100, b1 = Math.max(b0 + 6, 160 + 448 * x.soc1 / 100);
        if (dc) p.setColor(AMBER); else { p.setColor(0xFFFFFFFF); p.setShader(glowAcross(160, 608)); }
        r.set(b0, 290, b1, 312); c.drawRoundRect(r, 5, 5, p); p.setShader(null);
        p.setColor(0x66070D11);
        for (int k = 1; k < 10; k++) { float g = 160 + 448 * k / 10f; if (g > b0 + 3 && g < b1 - 3) c.drawRect(g, 290, g + 1.5f, 312, p); }
        String from = Format.pct(x.soc0) + "%", to = Format.pct(x.soc1) + "%";
        text(from + " \u2192 " + to, 160, 340, 26, TEXT, regular, Paint.Align.LEFT);
        text("+" + Math.round(x.soc1 - x.soc0) + "%", 608, 340, 26, DIM, regular, Paint.Align.RIGHT);
        // rows only for what is known
        float y = 394;
        if (x.wallKwh > x.kwh) {   // what the cost is for
            line("From the wall", "about " + Format.num(x.wallKwh, 1) + " kWh", y, TEXT); y += 43;
        }
        if (!Float.isNaN(x.touRate) && x.touKwh >= 0.05f) {
            line(x.touRate <= 0 ? "Free hours" : "Time-of-use", Format.num(x.touKwh, 1) + " kWh" + (x.touRate <= 0 ? "" : (x.touMixed ? ", avg " + rateText(Math.round(x.touRate * 100) / 100f) : " at " + rateText(x.touRate))), y, x.touRate <= 0 ? GREEN : TEXT); y += 43;
        }
        if (!Float.isNaN(x.peakKw)) { line("Peak power", Format.num(x.peakKw, 1) + " kW", y, TEXT); y += 43; }
        if (hours > 0.05f && !x.estimated) { line("Average power", Format.num(x.kwh / hours, 1) + " kW", y, TEXT); y += 43; }
        float[] d = null;
        List<Sessions.Session> all = Monitor.sessions == null ? null : Monitor.sessions.history();
        if (all != null) for (int i = 1; i < all.size(); i++) if (all.get(i).start == x.start) { d = Sessions.between(all.get(i - 1), x, capKwh()); break; }
        if (d != null && ls != null) {
            // against the same reckoning (the battery level between charges), and not for a short hop: a level step says little there
            float[] us = Sessions.recent(all, capKwh(), 480);
            int q = us == null || !(d[1] > 0) || d[0] < 30 ? UNKNOWN : Math.round((d[1] / d[0] / (us[1] / us[0]) - 1) * 100);
            String say = Format.dist(ls, d[0]) + " " + Format.unit(ls) + " at " + Format.efficiency(ls, d[0], d[1]);
            line(least > 0 ? "Before it" : "Driven before", say, y, tone(q));
            if (q != UNKNOWN && Math.abs(q) >= 8) { p.setTextSize(26); p.setTypeface(regular); markEff(ls, 608 - p.measureText(say) - 24, y - 9, q); }
        }
        // back to where it was opened from: the Charging page's last session card, or History
        button("Back", 160, 622, 320, 686, false, true, new Runnable() { public void run() {
            session = null;
            if (sessionFromCharging) { page = 0; sessionFromCharging = false; }
        } });

        glass(664, 24, 1896 + E, 696);
        if (sm.size() < 2) {
            text("Battery level", 692, 76, 32, TEXT, regular, Paint.Align.LEFT);
            text(x.estimated ? "Charged while the car was off: worked out from the battery level, no samples."
                : "No samples kept for this session.", 692, 122, 26, DIM, regular, Paint.Align.LEFT);
            return;
        }
        // power above, the battery under it, over the same time: each on its own scale
        float gl = 772, gr = 1868 + E, tmax = Math.max(1, sm.get(sm.size() - 1)[0]), kmax = 1;
        boolean power = power(sm);
        for (float[] v : sm) if (!Float.isNaN(v[2])) kmax = Math.max(kmax, v[2]);
        kmax = (float) Math.ceil(kmax / (kmax > 20 ? 50 : 2)) * (kmax > 20 ? 50 : 2);
        if (power) graph(sm, 2, "Power", kmax, " kW", gl, gr, 70, 118, 350, tmax, dc);
        graph(sm, 1, "Battery level", 100, "%", gl, gr, power ? 410 : 70, power ? 456 : 118, 632, tmax, dc);
        int step = tmax > 240 ? 60 : tmax > 60 ? 30 : 10;
        for (int t = 0; t <= tmax; t += step) {
            float xx = gl + (gr - gl) * t / tmax;
            String say = t == 0 ? "Start" : t >= 60 ? (t / 60) + " h" + (t % 60 == 0 ? "" : " " + t % 60) : t + " min";
            text(say, xx, 668, 24, DIM, regular, t == 0 ? Paint.Align.LEFT : xx > gr - 30 ? Paint.Align.RIGHT : Paint.Align.CENTER);
        }
    }

    /** one line of a charge over its time, glowing, with light under it and its end marked */
    private void graph(List<float[]> sm, int k, String name, float max, String unit, float l, float rr, float ty, float t, float b, float tmax, boolean dc) {
        text(name, 692, ty, 28, TEXT, regular, Paint.Align.LEFT);
        grid(l, t, rr, b, 12, 4);
        text(Format.num(max, 0) + unit, l - 12, t + 8, 24, DIM, regular, Paint.Align.RIGHT);
        text("0", l - 12, b + 8, 24, DIM, regular, Paint.Align.RIGHT);
        path.reset(); shape.reset();
        float x = l, y = b, x0 = l;
        boolean on = false;
        for (float[] v : sm) {
            if (Float.isNaN(v[k])) continue;
            x = l + (rr - l) * v[0] / tmax; y = b - (b - t) * Math.min(1, v[k] / max);
            if (!on) { path.moveTo(x, y); shape.moveTo(x, b); shape.lineTo(x, y); x0 = x; on = true; } else { path.lineTo(x, y); shape.lineTo(x, y); }
        }
        if (!on) return;
        shape.lineTo(x, b); shape.close();
        int top = dc ? AMBER : k == 2 ? GLOW[1] : GLOW[0];
        String key = "s" + k + dc + (int) t + "," + (int) b;
        Shader g = cardShaders.get(key);
        if (g == null) cardShaders.put(key, g = new LinearGradient(0, t, 0, b, tint(top, 0x50), tint(top, 0x04), Shader.TileMode.CLAMP));
        p.setStyle(Paint.Style.FILL); p.setColor(0xFFFFFFFF); p.setShader(g); c.drawPath(shape, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        if (dc) p.setColor(AMBER); else p.setShader(glowAcross(l, rr));
        p.setStrokeWidth(12); p.setAlpha(0x26); c.drawPath(path, p);
        p.setStrokeWidth(3.4f); p.setAlpha(0xFF); c.drawPath(path, p);
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        end(x, y, 6, dc ? AMBER : GLOW[2]);
    }

    private final Path shape = new Path();
    private int pricedN = -1;
    private float priceAc, priceDc;   // the average; NaN under three charges

    private float price(List<Sessions.Session> h, boolean dc) {
        List<Sessions.Session> l = new ArrayList<Sessions.Session>();
        for (Sessions.Session x : h) if ("dc".equals(x.kind) == dc) l.add(x);
        return l.size() < 3 ? Float.NaN : Drives.rate(l, 10 * capKwh());
    }

    /** a charge's price per kWh over (+) or under (-) what this kind of charging (fast, or not) lately costs, in % */
    private int priced(Sessions.Session x) {
        List<Sessions.Session> h = Monitor.sessions == null ? null : Monitor.sessions.history();
        if (h == null || !(x.kwh > 0.05f)) return UNKNOWN;
        if (h.size() != pricedN) { pricedN = h.size(); priceAc = price(h, false); priceDc = price(h, true); }
        float priceIs = "dc".equals(x.kind) ? priceDc : priceAc;
        return priceIs > 0 ? Math.round((x.cost / x.kwh / priceIs - 1) * 100) : UNKNOWN;
    }

    private static String perKwh(Sessions.Session x) { return x.cost < 0.005f ? "Free" : Format.money(x.cost / x.kwh); }

    // ---------------------------------------------------------------- remote viewing, Home Assistant, settings

    private String qrFor;
    private boolean[][] qr;

    // ---------------------------------------------------------------- settings

    /** the settings sections, in the list on the left */
    private static final String[] SECTIONS = { "Changing settings", "Smart charging", "Keys and pop-ups", "Rates and battery", "Remote access", "Backup", "Help and privacy" };
    int section;   // package-visible for the preview
    int remotePage;   // Remote access: 0 its three choices, 1 phone page, 2 Home Assistant, 3 your server

    private void settings(Snapshot s) {
        final SharedPreferences sp = prefs();
        final Context ctx = getContext();
        boolean allow = sp.getBoolean("allowChanges", true);

        // the list: each section with one line on how it's set
        card(128, 24, 600, 696);
        boolean tall = least > 0;   // ccNC's bar has the title: more room for the list
        if (!tall) text("Settings", 160, 84, 32, TEXT, regular, Paint.Align.LEFT);
        int ways = (sp.getBoolean("remote", false) ? 1 : 0) + (sp.getBoolean("mqtt", false) ? 1 : 0) + (Cloud.linked(ctx) ? 1 : 0);
        String[] sub = {
            allow ? "On" : "Off: only reads",
            smartSub(ctx),
            "Star keys and reminders",
            String.format(java.util.Locale.US, "AC $%.2f · DC $%.2f per kWh", sp.getFloat("homeRate", 0.17f), sp.getFloat("publicRate", 0.48f)),
            ways == 0 ? "Off" : ways + " of 3 on",
            Cloud.linked(ctx) && Cloud.backsUp(ctx) ? "USB, and your server daily" : "USB or your server",
            "Version " + Cloud.version(ctx) + " · logs to USB",
        };
        for (int i = 0; i < SECTIONS.length; i++) {
            final int k = i;
            float y = tall ? 40 + i * 92 : 106 + i * 82, high = tall ? 88 : 74;
            boolean on = i == section;
            if (on) {
                r.set(144, y, 584, y + high);
                p.setColor(0xFF15303B); c.drawRoundRect(r, 14, 14, p);
            }
            text(SECTIONS[i], 164, y + (tall ? 38 : 33), 30, on ? CYAN : TEXT, regular, Paint.Align.LEFT);
            text(fitW(sub[i], 400, 24), 164, y + (tall ? 72 : 61), 24, DIM, regular, Paint.Align.LEFT);
            hit(144, y, 584, y + high, new Runnable() { public void run() { section = k; remotePage = 0; } });
        }

        // the section itself
        card(624, 24, 1896 + E, 696);
        if (section == 1) { smartMark(686, 74, 46, false); text(SECTIONS[section], 720, 84, 32, TEXT, regular, Paint.Align.LEFT); }
        else text(section == 4 && remotePage > 0 ? REMOTE[remotePage - 1] : SECTIONS[section], 664, 84, 32, TEXT, regular, Paint.Align.LEFT);
        switch (section) {
            case 0: secChanges(sp, ctx, allow); break;
            case 1: secSmart(sp, ctx, s); break;
            case 2: secKeysPopups(sp, ctx); break;
            case 3: secRates(sp); break;
            case 4:
                if (remotePage == 0) { secRemoteAccess(sp, ctx); break; }
                button("Back", 1686 + E, 38, 1856 + E, 98, false, true, new Runnable() { public void run() { remotePage = 0; } });
                if (remotePage == 1) secRemote(sp, ctx, allow);
                else if (remotePage == 2) secHomeAssistant(sp, ctx);
                else secServer(ctx);
                break;
            case 5: secBackup(sp, ctx); break;
            default: secHelp(ctx, s); break;
        }
    }

    private static final String[] REMOTE = { "Page for your phone", "Home Assistant", "Your server" };

    /** the three ways to see the car from elsewhere, each with how it's set; a tap opens its page */
    private void secRemoteAccess(SharedPreferences sp, Context ctx) {
        String[] what = { "See the charge on a phone on the same Wi-Fi as the car", "Every reading as a sensor, over MQTT",
            "See the charge from anywhere, through a server you run" };
        String[] now = {
            sp.getBoolean("remote", false) ? "On" + (sp.getBoolean("remoteStop", false) ? ", can stop a charge" : "") : "Off",
            sp.getBoolean("mqtt", false) ? ("off".equals(HomeAssistant.state) ? "On" : "On: " + HomeAssistant.state) : "Off",
            Cloud.linked(ctx) ? "Linked: " + Cloud.state : "Not linked",
        };
        for (int i = 0; i < REMOTE.length; i++) {
            final int k = i;
            openRow(664, 1856 + E, 126 + i * 124, REMOTE[i], what[i], now[i], !now[i].startsWith("Off") && !now[i].startsWith("Not"),
                new Runnable() { public void run() { remotePage = k + 1; } });
        }
    }

    /** a card that opens something: its name, a line under it, how it's set now on the right with an arrow */
    private void openRow(float l, float rr, float t, String name, String line, String now, boolean on, Runnable run) {
        r.set(l, t, rr, t + 108);
        p.setColor(0xFF1D2733); c.drawRoundRect(r, 16, 16, p);
        text(name, l + 24, t + 44, 30, TEXT, regular, Paint.Align.LEFT);
        float nw = 0;
        if (run != null) text("\u203a", rr - 24, t + 64, 32, DIM, regular, Paint.Align.RIGHT);
        if (!now.isEmpty()) nw = text(fitW(now, 420, 26), rr - 56, t + 61, 26, on ? CYAN : DIM, regular, Paint.Align.RIGHT);
        text(fitW(line, rr - l - 110 - nw, 26), l + 24, t + 78, 26, now.isEmpty() && on ? CYAN : DIM, regular, Paint.Align.LEFT);
        if (run != null) hit(l, t, rr, t + 108, run);
    }

    /** a text cut with an ellipsis to fit a width */
    private String fitW(String s, float width, float size) {
        p.setTextSize(size); p.setTypeface(regular);
        if (p.measureText(s) <= width) return s;
        while (s.length() > 4 && p.measureText(s + "\u2026") > width) s = s.substring(0, s.length() - 1).trim();
        return s + "\u2026";
    }

    /** one setting with a switch: name, a line under it, the switch on the right */
    private void switchRow(String name, String line, int lineColor, boolean on, float y, Runnable run) {
        text(name, 664, y, 30, TEXT, regular, Paint.Align.LEFT);
        if (line != null) wrap(line, 664, y + 32, 1000 + E, 26, lineColor);
        hit(664, y - 30, 1856 + E, y + 58, run);   // the whole row switches it
        toggle(1800 + E, y - 24, on, null);
        p.setColor(0xFF1E2731); c.drawRect(664, y + 66, 1856 + E, y + 67, p);
    }

    private void secChanges(final SharedPreferences sp, final Context ctx, boolean allow) {
        boolean offing = allow && SmartCharge.offPending(ctx);
        switchRow("Let Kilowatch change charge settings",
            offing ? "Putting Smart charging's changes back first, then off." :
            allow ? "On: each change is sent when you tap it, logged, and read back from the car." : "Off: Kilowatch only reads.",
            allow ? CYAN : GREY, allow, 160, new Runnable() { public void run() {
                boolean on = sp.getBoolean("allowChanges", true);
                // Smart charging's changes go back first: with changes off they couldn't, and the car
                // would keep, say, "charge only 3-10 AM" at every charger
                if (on && SmartCharge.putBackThenOff(ctx)) return;
                sp.edit().remove("smartOffAfter").putBoolean("allowChanges", !on).apply();
                CarWriter.log(ctx, "changes " + (!on ? "allowed" : "off"));
            } });
        wrap("This covers everything Kilowatch can send to the car: charge limits, AC current, off-peak hours and departures "
            + "(presets and places on the Plan page, and places on arrival), full charges, Stop charging, and preconditioning. "
            + "The car keeps what it's sent and goes on using it after it's switched off.", 664, 280, 1190 + E, 26, DIM);
        if (!CcncLook.installed(ctx)) return;
        final boolean match = CcncLook.wanted(ctx);
        p.setColor(0xFF1E2731); c.drawRect(664, 450, 1856 + E, 451, p);
        text("With ccNC", 664, 502, 32, TEXT, regular, Paint.Align.LEFT);
        switchRow("Look like ccNC", match ? "Full screen, with its bars, theme and font." : "Off: Kilowatch's own look.", match ? DIM : GREY, match, 556,
            new Runnable() { public void run() { CcncLook.want(ctx, !match); look(); if (lookChanged != null) lookChanged.run(); } });
        wrap("If you change off-peak hours in ccNC, Smart charging leaves them alone until you next plug in.", 664, 656, 1190 + E, 26, DIM);
    }

    private void secKeysPopups(final SharedPreferences sp, final Context ctx) {
        final int head = StarKey.headUnit(), wheel = StarKey.wheel();
        final boolean hmg = StarKey.hmgApi();
        keyRow("Head unit star key", head, StarKey.headPending, StarKey.STUCK_MS, StarKey.headSaid, StarKey.headSaidAt, null, 150,
            new Choice() { public void pick(int k) { StarKey.change(ctx, false, k); } });
        // with HMG-API the wheel's key can't be set from here (no root service): the car's button settings offer Kilowatch
        keyRow("Steering wheel star key", wheel, StarKey.wheelPending, StarKey.WHEEL_STUCK_MS, StarKey.wheelSaid, StarKey.wheelSaidAt,
            hmg ? "With HMG-API: set it in the car's button settings." : null, 272,
            hmg ? null : new Choice() { public void pick(int k) { StarKey.change(ctx, true, k); } });
        popups(sp);
    }

    interface Choice { void pick(int k); }

    /**
     * A star key: its name, what it does now (or the change on its way, or how the last one ended),
     * and Off / Precondition / Charge port on the right; ch null: shown but not changeable here.
     */
    private void keyRow(String name, int now, StarKey.Pending pending, long stuckMs, String said, long saidAt, String fixed,
                        float y, final Choice ch) {
        text(name, 664, y, 30, TEXT, regular, Paint.Align.LEFT);
        String line = now == StarKey.PRECONDITION ? "Starts or cancels preconditioning."
            : now == StarKey.OPEN ? "Opens Kilowatch's screen." : now == StarKey.PORT ? "Opens the charge port, or closes it while it's open (in Park)." : "Does what the car's own button settings say.";
        int lineColor = now != StarKey.OFF ? CYAN : GREY;
        long t = System.currentTimeMillis();
        if (pending != null) {   // the choice on its way shows at once; the line says how it's going
            now = pending.what;
            boolean stuck = t - pending.since > stuckMs;
            line = stuck ? "This change isn't going through. If it stays like this, restart the head unit."
                : "Changing to " + StarKey.NAMES[pending.what] + "\u2026";
            lineColor = stuck ? AMBER : DIM;
            postInvalidateDelayed(500);
        } else if (said != null && t - saidAt < 15000) {
            line = said;
            lineColor = AMBER;
            postInvalidateDelayed(1000);
        } else if (fixed != null) {
            line = fixed;
            lineColor = GREY;
        }
        float[] w = { 90, 188, 176, 128 };
        if (least > 0) for (int i = 0; i < w.length; i++) w[i] *= 1.25f;
        float x = 1856 + E;
        float right = x - w[0] - w[1] - w[2] - w[3] - 24;   // the line wraps before the buttons
        wrap(line, 664, y + 34, right - 664, 26, lineColor);
        for (int i = w.length - 1; i >= 0; i--) {
            final int k = i;
            x -= w[i];
            button(i == StarKey.OPEN ? "Open" : StarKey.NAMES[i], x, y - 40, x + w[i] - 10, y + 20, i == now, ch != null,
                ch == null ? null : new Runnable() { public void run() { ch.pick(k); } });
        }
        p.setColor(0xFF1E2731); c.drawRect(664, y + 76, 1856 + E, y + 77, p);
    }

    /** what Smart charging has learned, worked out at most every 30 s (it reads trips.csv and the sessions) */
    String[] learned;   // package-visible: the preview clears it
    private long learnedAt;
    /** Home's usual departure is known */
    private static boolean learnedHome;

    private void secSmart(final SharedPreferences sp, final Context ctx, Snapshot s) {
        boolean on = SmartCharge.on(ctx), enough = SmartCharge.enough(ctx), warm = SmartCharge.warm(ctx);
        final int buf = SmartCharge.buffer(ctx), extra = SmartCharge.extra(ctx), below = SmartCharge.warmBelow(ctx);
        boolean f = s != null && s.fahrenheit;
        // three parts: a switch and a line on what it does; its choices only while it's on. Only safe
        // choices are offered: nothing here can plan a tighter night than the defaults
        final int floor = SmartCharge.floor(ctx);
        smartRow("Ready just in time", "At " + SmartCharge.home(ctx) + ", the car waits and finishes charging " + buf + " min before you usually leave."
            + (on ? " Plugged in below " + floor + "%, it isn't held back." : ""), on, 150, "smartOn");
        if (on) {
            stepper(1508 + E, 146, floor + "%", 80, new Runnable() { public void run() { sp.edit().putInt("smartFloor", Math.max(SmartCharge.FLOOR_MIN, floor - 5)).apply(); } },
                new Runnable() { public void run() { sp.edit().putInt("smartFloor", Math.min(SmartCharge.FLOOR_MAX, floor + 5)).apply(); } });
            text("Don't hold back below", 1400 + E, 204, 24, GREY, regular, Paint.Align.LEFT);
        }
        smartRow("Just enough for tomorrow", "Charges to what that day usually uses" + (enough ? " plus " + extra + "% spare" : " plus some spare") + ", never above your limit.",
            enough, 268, "smartEnough");
        if (enough) {
            for (int i = 0; i < SmartCharge.EXTRAS.length; i++) {
                final int x2 = SmartCharge.EXTRAS[i];
                float x = 1400 + E + i * 122;
                button("+" + x2 + "%", x, 226, x + 114, 284, x2 == extra, true, new Runnable() { public void run() { sp.edit().putInt("smartExtra", x2).apply(); } });
            }
            text("Spare on top of a usual day", 1400 + E, 314, 24, GREY, regular, Paint.Align.LEFT);
        }
        smartRow("Warm the car before I leave", "On cold days the cabin is warm at your usual time, with defrost below freezing.", warm, 386, "smartWarm");
        if (warm) {
            int[] belows = { 10, 0, SmartCharge.WARM_ALWAYS };
            for (int i = 0; i < belows.length; i++) {
                final int b = belows[i];
                float x = 1400 + E + i * 122;
                String t = b == SmartCharge.WARM_ALWAYS ? "Always" : "< " + SmartCharge.temp(b, f);
                button(t, x, 344, x + 114, 402, b == below, true, new Runnable() { public void run() { sp.edit().putInt("smartWarmBelow", b).apply(); } });
            }
            // the temperature it warms to: the car's own for that departure, or the owner's
            final int wt = SmartCharge.warmTemp(ctx);
            text("Warm to", 1400 + E, 448, 24, DIM, regular, Paint.Align.LEFT);
            stepper(1640 + E, 440, ChargePlan.tempOk(wt) ? ChargePlan.temp(wt, f) : "car's", 64, new Runnable() { public void run() {
                    sp.edit().putInt("smartWarmTemp", ChargePlan.tempOk(wt) && wt == ChargePlan.TEMP_MIN ? -1 : stepTemp(wt, -1)).apply();
                } }, new Runnable() { public void run() { sp.edit().putInt("smartWarmTemp", stepTemp(wt, 1)).apply(); } });
        }
        p.setColor(0xFF1E2731); c.drawRect(664, 476, 1856 + E, 477, p);

        long now = System.currentTimeMillis();
        if (learned == null || now - learnedAt > 30000) { learned = learn(ctx, s, now); learnedAt = now; }
        text("What Kilowatch has learned", 664, 514, 26, TEXT, regular, Paint.Align.LEFT);
        if (on) {
            final float own = SmartCharge.ownKw(ctx);
            button(Float.isNaN(own) ? "Set charger speed" : "Charger: " + Format.num(own, 1) + " kW", (least > 0 ? 1546 : 1586) + E, 482, 1856 + E, 540, false, true, new Runnable() { public void run() {
                ask(SmartCharge.home(ctx) + "'s charger, kW as shown while charging (0 or empty: learn it)", Float.isNaN(own) ? "0.0" : Format.num(own, 1),
                    InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, new Answer() { public void got(String v) {
                        float kw = com.nemesis.kilowatch.core.Habits.typedKw(v);
                        if (Float.isNaN(kw)) sp.edit().remove("smartKw").apply(); else sp.edit().putFloat("smartKw", kw).apply();
                        learned = null;
                    } });
            } });
        }
        float y = 550;
        for (String l : learned) { if (y > 650) break; y = wrap(l, 664, y, 1180 + E, 24, DIM) + 2; }
        // one line for what's stopping it, with the button that fixes it; else what it's doing now
        java.util.List<String> pausedAt = SmartCharge.pausedPlaces(ctx);
        String stop = null, fix = null;
        Runnable go = null;
        if (on || enough || warm) {
            if (!CarWriter.allowed(ctx)) {
                stop = "Not working: \u201cLet Kilowatch change charge settings\u201d is off.";
                fix = "Open setting"; go = new Runnable() { public void run() { section = 0; } };
            } else if (on ? !SmartCharge.homeSpot(ctx) : !SmartCharge.anySpot(ctx)) {
                stop = "Not working yet: save " + SmartCharge.home(ctx) + "'s spot, so Kilowatch knows when the car is there.";
                fix = "Open " + SmartCharge.home(ctx); go = new Runnable() { public void run() { page = 1; editPlace(0); editing = true; } };
            } else if (on && !pausedAt.isEmpty()) {
                final String pl = pausedAt.get(0);
                stop = "Ready just in time " + SmartCharge.paused(ctx, pl) + ". Check the charger, then resume.";
                fix = "Resume"; go = new Runnable() { public void run() { SmartCharge.resume(ctx, pl); } };
            }
        }
        if (stop != null) {
            wrap(stop, 664, Math.min(y + 6, 672), 960 + E, 24, AMBER);
            button(fix, 1640 + E, Math.min(y - 26, 632), 1856 + E, Math.min(y + 32, 690), false, true, go);
            return;
        }
        String st = SmartCharge.active != null
            ? "Now: starts " + com.nemesis.kilowatch.core.Habits.clock(SmartCharge.active.startMin) + ", ready by " + Format.clock(SmartCharge.active.ready)
                + " (you usually leave at " + Format.clock(SmartCharge.active.departure) + ")"
            : SmartCharge.status;
        if ((st == null || st.isEmpty()) && (on || enough || warm) && !learnedHome) st = "Still learning: the car charges as usual until then.";
        boolean pic = SmartCharge.tonight(ctx) != null;
        if (st != null && !st.isEmpty()) wrap(st, 664, Math.min(y + 6, 672), (pic ? 960 : 1180) + E, 24, on || enough || warm ? CYAN : GREY);
        if (pic) button("Tonight's plan", 1640 + E, Math.min(y - 26, 632), 1856 + E, Math.min(y + 32, 690), false, true,
            new Runnable() { public void run() { tonightOpen = true; } });
    }

    /** Settings list line: the plan now, else which parts are on */
    private static String smartSub(Context ctx) {
        if (SmartCharge.active != null) return "On: starts " + com.nemesis.kilowatch.core.Habits.clock(SmartCharge.active.startMin);
        StringBuilder b = new StringBuilder();
        if (SmartCharge.on(ctx)) b.append("just in time");
        if (SmartCharge.enough(ctx)) b.append(b.length() > 0 ? " · " : "").append("just enough");
        if (SmartCharge.warm(ctx)) b.append(b.length() > 0 ? " · " : "").append("warm");
        return b.length() == 0 ? "Off" : "On: " + b;
    }

    /** a Smart charging part: title, its switch on the right, one or two lines under */
    private void smartRow(String title, String sub, boolean on, float y, final String key) {
        final SharedPreferences sp = prefs();
        text(title, 664, y, 28, TEXT, regular, Paint.Align.LEFT);
        wrap(sub, 664, y + 30, 710 + E, 24, on ? CYAN : GREY);
        Runnable run = new Runnable() { public void run() { sp.edit().putBoolean(key, !sp.getBoolean(key, false)).apply(); } };
        hit(664, y - 32, 1380 + E, y + 68, run);
        toggle(1800 + E, y - 24, on, run);
    }

    /** per own place: its usual departures and charging speed, or how much is still to learn; then an outing's usual use */
    private static String[] learn(Context ctx, Snapshot s, long now) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        com.nemesis.kilowatch.core.ChargePlan[] all = Plans.all(ctx);
        java.util.List<com.nemesis.kilowatch.core.Habits.Event> ev = SmartCharge.events(ctx);
        for (int i = 0; i < all.length - 1 && out.size() < 3; i++) {
            String name = all[i].name;
            com.nemesis.kilowatch.core.Habits.Departures d =
                com.nemesis.kilowatch.core.Habits.departures(ev, name, now, java.util.TimeZone.getDefault());
            float kw = SmartCharge.rate(ctx, name);
            if (i == 0) learnedHome = d.any();
            if (d.total == 0 && Float.isNaN(kw)) continue;
            String speed = Float.isNaN(kw) ? "charging speed still to learn"
                : String.format(java.util.Locale.US, i == 0 && !Float.isNaN(SmartCharge.ownKw(ctx)) ? "planned at %.1f kW into the battery" : "about %.1f kW reaches the battery", kw);
            out.add(name + ": " + (d.any() ? "you usually leave " + com.nemesis.kilowatch.core.Habits.describe(d)
                : "still learning when you leave (" + d.total + (d.total == 1 ? " departure" : " departures") + " so far, needs 3 on a day)") + " · " + speed + ".");
        }
        if (out.isEmpty()) out.add("Nothing yet. Kilowatch notes when you plug in and unplug at your places (save their spots: Plan, Edit, then the place), and learns from about a week of overnight charges.");
        // a usual day out from the first place that has some
        for (int i = 0; i < all.length - 1; i++) {
            float[] need = com.nemesis.kilowatch.core.Habits.dayNeed(ev, all[i].name, now, java.util.TimeZone.getDefault());
            int most = -1;
            for (int d = 0; d < 7; d++) if (!Float.isNaN(need[d]) && (most < 0 || need[d] > need[most])) most = d;
            if (most < 0) continue;
            int least = most;
            for (int d = 0; d < 7; d++) if (!Float.isNaN(need[d]) && need[d] < need[least]) least = d;
            out.add("A day out from " + all[i].name + " usually takes up to " + Math.round(need[least]) + "%"
                + (need[most] > need[least] + 2 ? " (" + com.nemesis.kilowatch.core.ChargePlan.DAYS[most] + "s " + Math.round(need[most]) + "%)" : "") + ".");
            return out.toArray(new String[0]);
        }
        float use = com.nemesis.kilowatch.core.Habits.outingUse(ev, now);
        if (!Float.isNaN(use) && s != null) {
            float cap = Float.isNaN(s.capacityKwh) ? com.nemesis.kilowatch.core.Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
            out.add(String.format(java.util.Locale.US, "A usual outing uses about %.0f%% of the battery (%.0f kWh).", use, use / 100f * cap));
        }
        return out.toArray(new String[0]);
    }

    private void popups(final SharedPreferences sp) {
        boolean on = sp.getBoolean("chargeEndPopup", true);
        switchRow("Pop-up when a charge ends", "When charging finishes, or stops short of the limit while still plugged in.",
            on ? CYAN : GREY, on, 394, new Runnable() { public void run() {
                sp.edit().putBoolean("chargeEndPopup", !sp.getBoolean("chargeEndPopup", true)).apply();
            } });
        final int below = sp.getInt("plugBelow", com.nemesis.kilowatch.core.PlugReminder.DEFAULT_BELOW);
        boolean rem = sp.getBoolean("plugReminder", false);
        boolean spot = SmartCharge.anySpot(getContext());
        switchRow("Plug-in reminder", rem && !spot ? "Not working yet: save a place's spot first (Plan, Edit, then the place)."
            : "When you arrive at one of your places below " + below + "% and don't plug in.", rem ? (spot ? CYAN : AMBER) : GREY, rem, 494, new Runnable() { public void run() {
                sp.edit().putBoolean("plugReminder", !sp.getBoolean("plugReminder", false)).apply();
            } });
        // its level, only while it's on
        if (rem) button("Below " + below + "%", 1580 + E, 458, 1756 + E, 516, false, true, new Runnable() { public void run() {
            ask("Remind below this level (%)", String.valueOf(sp.getInt("plugBelow", com.nemesis.kilowatch.core.PlugReminder.DEFAULT_BELOW)),
                InputType.TYPE_CLASS_NUMBER, new Answer() { public void got(String v) {
                    sp.edit().putInt("plugBelow", com.nemesis.kilowatch.core.PlugReminder.level(v)).apply();
                } });
        } });
        boolean op = sp.getBoolean("openOnPlug", false);
        switchRow("Open Kilowatch when you plug in", "Comes up by itself, if the head unit's screen is on.", op ? CYAN : GREY, op, 594,
            new Runnable() { public void run() { sp.edit().putBoolean("openOnPlug", !sp.getBoolean("openOnPlug", false)).apply(); } });
    }

    private void secRates(final SharedPreferences sp) {
        row("AC (home)", String.format(java.util.Locale.US, "$%.2f/kWh", sp.getFloat("homeRate", 0.17f)), 664, 1856 + E, 170, TEXT, new Runnable() { public void run() {
            ask("AC rate, $ per kWh (0.17, or 17 for 17 cents)", num(sp.getFloat("homeRate", 0.17f)), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, rate(sp, "homeRate"));
        } });
        row("DC (public)", String.format(java.util.Locale.US, "$%.2f/kWh", sp.getFloat("publicRate", 0.48f)), 664, 1856 + E, 230, TEXT, new Runnable() { public void run() {
            ask("DC rate, $ per kWh (0.48, or 48 for 48 cents)", num(sp.getFloat("publicRate", 0.48f)), InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, rate(sp, "publicRate"));
        } });
        wrap("Tap a rate to change it. AC sessions are priced on what came from the wall, charging losses included; a place can have its own rate and free or cheap hours "
            + "(Plan, Edit, then the place).", 664, 290, 1190 + E, 24, DIM);

        final float own = sp.getFloat("packOwn", Float.NaN);
        final boolean mine = PackSize.valid(own);
        Snapshot s = Monitor.latest;
        final float whenNew = s == null || Float.isNaN(s.capacityNewKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityNewKwh;
        int soh = PackSize.health;
        label("Battery size", 664, 410);
        row("Usable size", String.format(java.util.Locale.US, "%.1f kWh", mine ? own : PackSize.usable(whenNew)) + (mine ? " \u00b7 yours" : ""),
            664, 1856 + E, 456, TEXT, new Runnable() { public void run() {
            final String was = String.format(java.util.Locale.US, "%.1f", mine ? own : PackSize.usable(whenNew));
            ask("Usable battery size in kWh (empty: from the car)", was, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL,
                new Answer() { public void got(String v) {
                    if (v.equals(was)) return;   // OK without a change
                    Float f = PackSize.parse(v);
                    if (f == null) return;
                    if (f.isNaN()) sp.edit().remove("packOwn").apply(); else sp.edit().putFloat("packOwn", f).apply();
                    Monitor.sessions(getContext());
                } });
        } });
        String car = String.format(java.util.Locale.US, "%.1f kWh when new", whenNew) + (soh > 0 ? ", battery health " + soh + "%" : "; this car hasn't given its battery health");
        float y = wrap("The car says: " + car + ".", 664, 512, 1100 + E, 26, DIM);
        wrap(mine ? "Your size is used for every kWh, cost and efficiency from now on. Sessions already in History keep their kWh. Tap and clear it to use the car's."
            : "Every kWh here is the level times this size. If an OBD app shows less at 100%, tap to set that. Sessions already in History keep their kWh.",
            664, y + 8, 1100 + E, 24, GREY);
    }

    private void secRemote(final SharedPreferences sp, final Context ctx, boolean allow) {
        boolean on = sp.getBoolean("remote", false);
        switchRow("Status page for your phone", on ? "On: open the address below on a phone or computer on the same Wi-Fi as the car."
            : "Off: nothing listens.", on ? CYAN : GREY, on, 150, new Runnable() { public void run() {
                sp.edit().putBoolean("remote", !sp.getBoolean("remote", false)).apply();
                Remote.apply(ctx);
            } });
        boolean stopOn = sp.getBoolean("remoteStop", false);
        switchRow("Let the page stop a charge", !stopOn ? "Off: the page only shows the status." : allow ? "On: Resume starts it again."
            : "Needs “Let Kilowatch change charge settings” on too.", stopOn && !allow ? AMBER : stopOn ? CYAN : GREY, stopOn, least > 0 ? 246 : 240, new Runnable() { public void run() {
                sp.edit().putBoolean("remoteStop", !sp.getBoolean("remoteStop", false)).apply();
                CarWriter.log(ctx, "remote stop " + (sp.getBoolean("remoteStop", false) ? "allowed" : "off"));
            } });
        if (on) {
            String ip = Remote.address();
            if (ip == null) {
                wrap("Connect the head unit to your home Wi-Fi (its Wi-Fi client) to use this.", 664, 350, 900 + E, 26, AMBER);
            } else {
                String url = "http://" + ip + ":" + Remote.PORT;
                label("Open on your phone", 664, 350);
                text(url, 664, 388, 30, TEXT, regular, Paint.Align.LEFT);
                label("PIN", 664, 440);
                text(Remote.pin(ctx), 664, 492, 46, CYAN, light, Paint.Align.LEFT);
                button("New PIN", 904, 446, 1074, 506, false, true, new Runnable() { public void run() {
                    sp.edit().putString("pin", Remote.newPin()).apply();
                } });
                long lv = Remote.lastViewed;
                text("Last viewed: " + (lv == 0 ? "not yet" : Format.clock(lv)), 664, 548, 24, DIM, regular, Paint.Align.LEFT);
                if (Remote.lastError != null) text("Error: " + Remote.lastError, 664, 576, 24, AMBER, regular, Paint.Align.LEFT);
                if (!url.equals(qrFor)) { qrFor = url; qr = Qr.encode(url.getBytes(), -1); }
                float size = 220, l = (least > 0 ? 1600 : 1636) + E, t = 334;
                if (words == null) qrCode(c, l, t, size);
                else {   // in blocks no phone could read it: drawn over them, as it is (drawPixels)
                    c.getMatrix(at);
                    pt[0] = l; pt[1] = t; pt[2] = l + size; pt[3] = t;
                    at.mapPoints(pt);
                    qrAt = new float[] { pt[0] * BLOCK, pt[1] * BLOCK, (pt[2] - pt[0]) * BLOCK };
                }
                text("Scan, then enter the PIN", l + size / 2, t + size + 28, 24, GREY, regular, Paint.Align.CENTER);
            }
        }
        wrap("Uses the head unit's Wi-Fi, which can make wireless CarPlay drop every 1–2 minutes. Never "
            + "on the CarPlay hotspot. Works only while the head unit is awake.", 664, 634, 930 + E, 24, GREY);
    }

    boolean supportOpen;   // Settings > Help and privacy
    private boolean[][] koFi, sponsors;

    /** where to support the project: codes for a phone, as the head unit has no browser to open them in */
    boolean powerOpen;              // Plan > V2L and Utility Mode
    private int v2lTo;              // the V2L limit chosen, not sent yet (0: the car's)
    private long utilityArmed;      // "Turn on" tapped once: a second tap within 5 s sends it

    /** power taken from the car while it stands (core/CarPower): each is sent on its own button, nothing by itself */
    private void powerSheet(final Snapshot s) {
        final Context ctx = getContext();
        final boolean ok = CarWriter.allowed(ctx);
        dim(0xC8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, null);
        r.set(420, 44, 1500, 676); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(420, 44, 1500, 676);
        text("Power from the car", 468, 112, 36, TEXT, light, Paint.Align.LEFT);

        text("V2L stops at", 468, 182, 30, TEXT, regular, Paint.Align.LEFT);
        text("Whatever is plugged into the car is cut off", 468, 218, 26, DIM, regular, Paint.Align.LEFT);
        text("at this battery level.", 468, 250, 26, DIM, regular, Paint.Align.LEFT);
        String no = CarPower.limitBlocked(s, ok);
        final int now = s == null ? -1 : s.v2lStopSoc, to = v2lTo > 0 ? v2lTo : now;
        if (no == null) {
            stepper(1130, 206, to + "%", 100, new Runnable() { public void run() { v2lTo = Math.max(CarPower.MIN, (to - 1) / CarPower.STEP * CarPower.STEP); } },
                new Runnable() { public void run() { v2lTo = Math.min(CarPower.MAX, (to / CarPower.STEP + 1) * CarPower.STEP); } });
            button("Send", 1290, 174, 1460, 238, to != now, to != now, new Runnable() { public void run() {
                powerOpen = false;
                DashView.this.run("V2L limit", new Task() { public List<String> run() { return one(CarWriter.v2lLimit(ctx, to)); } });
            } });
        }
        String note = no != null ? no : CarPower.limitNote(s, to);
        if (!note.isEmpty()) text(note, 468, 294, 24, AMBER, regular, Paint.Align.LEFT);

        p.setColor(0xFF1E2731); c.drawRect(468, 326, 1460, 327, p);
        text("Utility Mode", 468, 388, 30, TEXT, regular, Paint.Align.LEFT);
        text("Runs the climate, lights and audio from the main battery while parked.", 468, 424, 26, DIM, regular, Paint.Align.LEFT);
        text("The car can't be driven, and sets its parking brake.", 468, 456, 26, DIM, regular, Paint.Align.LEFT);
        text("Only the car's power button ends it.", 468, 488, 26, DIM, regular, Paint.Align.LEFT);
        no = CarPower.utilityBlocked(s, ok);
        boolean on = s != null && s.utility, armed = no == null && SystemClock.uptimeMillis() - utilityArmed < 5000 && utilityArmed > 0;
        text(on ? "On" : no != null ? no : armed ? "Sure? Tap again to turn it on." : "Uses the battery until you end it.", 468, 536, 24, on ? CYAN : no != null || armed ? AMBER : GREY, regular, Paint.Align.LEFT);
        if (!on) button(armed ? "Tap again" : "Turn on", 1250, 500, 1460, 564, armed, no == null, new Runnable() { public void run() {
            long t = SystemClock.uptimeMillis();
            if (utilityArmed == 0 || t - utilityArmed >= 5000) { utilityArmed = t; return; }
            utilityArmed = 0;
            powerOpen = false;
            DashView.this.run("Utility Mode", new Task() { public List<String> run() { return one(CarWriter.utility(ctx)); } });
        } });
        button("Done", 1290, 592, 1460, 656, true, true, new Runnable() { public void run() { powerOpen = false; } });
    }

    private void supportSheet() {
        dim(0xC8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, null);
        r.set(420, 60, 1500, 660); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(420, 60, 1500, 660);
        text("Support Kilowatch", 468, 128, 36, TEXT, light, Paint.Align.LEFT);
        text("It's free and stays free. If it's useful to you, you can chip in here. Thank you!", 468, 170, 26, DIM, regular, Paint.Align.LEFT);
        if (koFi == null) {
            koFi = Qr.encode("https://ko-fi.com/zpoon".getBytes(), -1);
            sponsors = Qr.encode("https://github.com/sponsors/zpoon".getBytes(), -1);
        }
        String[][] w = { { "Ko-fi", "ko-fi.com/zpoon" }, { "GitHub Sponsors", "github.com/sponsors/zpoon" } };
        for (int i = 0; i < 2; i++) {
            float x = i == 0 ? 690 : 1230;
            if (words == null) qrCode(c, i == 0 ? koFi : sponsors, x - 130, 206, 260);   // in pixel mode the address does
            text(w[i][0], x, 512, 30, TEXT, regular, Paint.Align.CENTER);
            text(w[i][1], x, 548, 26, CYAN, regular, Paint.Align.CENTER);
        }
        text("Scan with your phone", 468, 626, 24, GREY, regular, Paint.Align.LEFT);
        button("Done", 1290, 580, 1460, 644, true, true, new Runnable() { public void run() { supportOpen = false; } });
    }

    private float[] qrAt;   // pixel mode: where the page's code goes, on the screen

    private void qrCode(Canvas on, float l, float t, float size) { qrCode(on, qr, l, t, size); }

    private void qrCode(Canvas on, boolean[][] qr, float l, float t, float size) {
        float m = size / (qr.length + 8);
        plain = true;   // dark on white in every theme: phones don't read it the other way round
        p.setShader(null); p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF); r.set(l, t, l + size, t + size); on.drawRoundRect(r, 10, 10, p);
        p.setColor(0xFF000000);
        for (int yy = 0; yy < qr.length; yy++) for (int xx = 0; xx < qr.length; xx++) {
            if (qr[yy][xx]) on.drawRect(l + (xx + 4) * m, t + (yy + 4) * m, l + (xx + 5) * m + .5f, t + (yy + 5) * m + .5f, p);
        }
        plain = false;
    }

    private void secHomeAssistant(final SharedPreferences sp, final Context ctx) {
        boolean mq = sp.getBoolean("mqtt", false);
        switchRow("Send to Home Assistant (MQTT)", mq ? "Status: " + HomeAssistant.state : "Off",
            HomeAssistant.state.startsWith("error") ? AMBER : mq ? CYAN : GREY, mq, 150, new Runnable() { public void run() {
                sp.edit().putBoolean("mqtt", !sp.getBoolean("mqtt", false)).apply();
                HomeAssistant.apply(ctx);
            } });
        String[][] f = {
            { "Broker", "mqttHost", "" }, { "Port", "mqttPort", "1883" }, { "User name", "mqttUser", "" },
            { "Password", "mqttPass", "" }, { "Topic", "mqttTopic", "kilowatch" }, { "Send every (s)", "mqttEvery", "60" },
        };
        float y = 266;
        for (int i = 0; i < f.length; i++) {
            final String[] x = f[i];
            boolean isInt = "mqttPort".equals(x[1]) || "mqttEvery".equals(x[1]);
            String v = isInt ? String.valueOf(sp.getInt(x[1], Integer.parseInt(x[2]))) : sp.getString(x[1], x[2]);
            String shown = "mqttPass".equals(x[1]) ? (v.isEmpty() ? Format.DASH : "••••••") : v.isEmpty() ? Format.DASH : v;
            final boolean num = isInt;
            float l = i % 2 == 0 ? 664 : 1290 + E / 2, rr = l + 566 + E / 2;
            row(x[0], shown, l, rr, y + (i / 2) * 56, TEXT, new Runnable() { public void run() {
                String cur = num ? String.valueOf(sp.getInt(x[1], Integer.parseInt(x[2]))) : sp.getString(x[1], x[2]);
                int type = num ? InputType.TYPE_CLASS_NUMBER : "mqttPass".equals(x[1])
                    ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
                ask(x[0], cur, type, new Answer() { public void got(String v) {
                    SharedPreferences.Editor ed = sp.edit();
                    if (num) { try { ed.putInt(x[1], Math.max("mqttEvery".equals(x[1]) ? 10 : 1, Integer.parseInt(v))); } catch (NumberFormatException e) { return; } }
                    else ed.putString(x[1], v);
                    ed.apply();
                    HomeAssistant.apply(ctx);
                } });
            } });
        }
        if (HomeAssistant.lastSent > 0) text("Last sent " + Format.clock(HomeAssistant.lastSent) + " · " + HomeAssistant.lastCount + " values", 664, 466, 24, DIM, regular, Paint.Align.LEFT);
        button("Send test", 1686 + E, 432, 1856 + E, 492, false, mq, new Runnable() { public void run() { HomeAssistant.testNow = true; } });
        wrap("Publishes only (MQTT, with discovery: each value becomes a sensor): battery, charging state and power, time to limit, "
            + "limits, range, odometer, outside temperature, driving efficiency, battery temperature, place, preconditioning, "
            + "full charge, and this month's energy and cost. Home Assistant keeps the last values while the car is off.",
            664, 536, 1100 + E, 24, GREY);
    }

    private void secServer(final Context ctx) {
        if (Cloud.linked(ctx)) {
            String srv = Cloud.server(ctx);
            text(srv.replaceFirst("^https?://", ""), 664, 166, 30, TEXT, regular, Paint.Align.LEFT);
            text(Cloud.state + (Cloud.lastSent > 0 ? " · last sent " + Format.clock(Cloud.lastSent) : ""), 664, 200, 24,
                Cloud.state.startsWith("connected") ? CYAN : AMBER, regular, Paint.Align.LEFT);
            button("Unlink", 1686 + E, 142, 1856 + E, 202, false, true, new Runnable() { public void run() { Cloud.unlink(ctx); } });
        } else {
            text("Not linked", 664, 166, 30, TEXT, regular, Paint.Align.LEFT);
            button("Link", 1686 + E, 134, 1856 + E, 194, true, true, new Runnable() { public void run() { linkCloud(); } });
        }
        wrap("Status, sessions, drives, daily backups, and stop/resume while you're away, through a Kilowatch server you run yourself (guide: "
            + "server/README.md on GitHub). Stop and resume from there need “Let the page stop a charge” (Page for your phone) and changing settings on.",
            664, 260, 1100 + E, 26, DIM);
    }

    /** Settings > Backup: to USB and the owner's server, and back (Backups) */
    private void secBackup(final SharedPreferences sp, final Context ctx) {
        final boolean free = !Backups.busy, linked = Cloud.linked(ctx);
        wrap("Your charges, drives, places and settings in one file. Restoring never deletes a charge or drive.", 664, 130, 1190 + E, 26, DIM);
        text("USB drive", 664, 206, 30, TEXT, regular, Paint.Align.LEFT);
        text("Holds where your places are: keep it private.", 664, 240, 26, DIM, regular, Paint.Align.LEFT);
        button("Back up", 1470 + E, 186, 1650 + E, 246, false, free, new Runnable() { public void run() { Backups.toUsb(ctx); } });
        button("Restore", 1666 + E, 186, 1856 + E, 246, false, free, new Runnable() { public void run() { Backups.fromUsb(ctx); } });
        p.setColor(0xFF1E2731); c.drawRect(664, 272, 1856 + E, 273, p);

        text("Your server", 664, 322, 30, TEXT, regular, Paint.Align.LEFT);
        if (!linked) {
            text("Link one in Remote access and it backs up by itself.", 664, 356, 26, DIM, regular, Paint.Align.LEFT);
            button("Remote access", 1610 + E, 300, 1856 + E, 360, false, true, new Runnable() { public void run() { section = 4; remotePage = 3; } });
            p.setColor(0xFF1E2731); c.drawRect(664, 388, 1856 + E, 389, p);
        } else {
            long at = sp.getLong("cloudBackupAt", 0);
            boolean sending = Cloud.backupNow;
            String how = sending ? "Sending with the next check-in\u2026" : !Cloud.backupState.isEmpty() ? Cloud.backupState : at == 0 ? "None sent yet." : "Last sent " + Format.day(at) + ", " + Format.clock(at) + ".";
            text(fitW(how, 770 + E, 26), 664, 356, 26, sending ? CYAN : !Cloud.backupState.isEmpty() ? AMBER : DIM, regular, Paint.Align.LEFT);
            button("Back up", 1470 + E, 302, 1650 + E, 362, false, free && !sending, new Runnable() { public void run() { Cloud.backupState = ""; Cloud.backupNow = true; } });
            button("Restore", 1666 + E, 302, 1856 + E, 362, false, free, new Runnable() { public void run() { Backups.fromServer(ctx); } });
            p.setColor(0xFF1E2731); c.drawRect(664, 388, 1856 + E, 389, p);
            final boolean auto = Cloud.backsUp(ctx);
            switchRow("Send drives and backups by itself", auto ? "Each drive, and a backup about once a day when something changed. No positions."
                : "Off: only charging status and sessions.", auto ? CYAN : DIM, auto, 440, new Runnable() { public void run() {
                    sp.edit().putBoolean("cloudBackup", !sp.getBoolean("cloudBackup", true)).apply();
                } });
        }
        String said = Backups.said;
        if (said != null) wrap(said, 664, linked ? 556 : 446, 1190 + E, 26, CYAN);
        wrap("Passwords, the PIN and your server's link aren't in it, so set those up again after restoring.", 664, 650, 1190 + E, 24, GREY);
    }

    /** a backup was found: what's in it, and what to put back */
    private void restoreSheet(final com.nemesis.kilowatch.core.Backup b) {
        final Context ctx = getContext();
        dim(0xC8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, null);
        r.set(420, 130, 1500, 590); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(420, 130, 1500, 590);
        text("Restore this backup?", 468, 198, 36, TEXT, light, Paint.Align.LEFT);
        text("From " + Backups.foundOn + ", made " + Format.day(b.made) + ", " + Format.clock(b.made), 468, 242, 26, DIM, regular, Paint.Align.LEFT);
        String[][] w = { { String.valueOf(b.count(Sessions.LOG)), "charges" }, { String.valueOf(b.count(Drives.LOG)), "drives" }, { String.valueOf(b.places()), "places" } };
        for (int i = 0; i < 3; i++) {
            float x = 468 + i * 240;
            text(w[i][0], x, 324, 48, TEXT, light, Paint.Align.LEFT);
            text(w[i][1], x, 358, 26, DIM, regular, Paint.Align.LEFT);
        }
        wrap("History: adds the charges and drives this car doesn't have. With settings: your places, presets, prices and choices become the backup's.", 468, 412, 990, 26, DIM);
        button("Cancel", 468, 502, 650, 566, false, true, new Runnable() { public void run() { Backups.found = null; Backups.said = null; } });
        button("History only", 880, 502, 1110, 566, false, true, new Runnable() { public void run() { Backups.restore(ctx, false); } });
        button("History and settings", 1126, 502, 1460, 566, true, true, new Runnable() { public void run() { Backups.restore(ctx, true); } });
    }

    private boolean exportDrives;
    private long forgetAt;   // "Delete drives" tapped once, and when

    /** the log, the drive under way, and the copies the NEMESIS package keeps for updates (its root service: svc/star-wheel.sh) */
    private void forgetDrives(Context ctx, int n) {
        Monitor.drives.forget();
        drive = null; trip = null; drivesFrom = 0; usualN = -1; routesN = -1; nextKey = null;
        if (!StarKey.hmgApi()) new Monitor.FileStore(ctx.getFilesDir()).write("forget-drives", System.currentTimeMillis() + "\n");
        // the owner's server deletes them too, with the backups they're in
        if (Cloud.linked(ctx)) prefs().edit().putBoolean("cloudForget", true).putLong("cloudDrivesUpTo", 0).putLong("cloudBackupAt", 0).apply();
        show("Drives deleted", one(n + (n == 1 ? " drive" : " drives") + " deleted" + (Cloud.linked(ctx) ? ", on your server too" : "") + ". Backups on USB stay."), 5000);
    }

    private void secHelp(final Context ctx, Snapshot s) {
        text("Kilowatch " + Cloud.version(ctx), 664, 150, 30, TEXT, regular, Paint.Align.LEFT);
        text("Open source, by zpoon: github.com/zpoon/gen5w-kilowatch", 664, 182, 26, DIM, regular, Paint.Align.LEFT);
        button("Support", 1470 + E, 126, 1630 + E, 186, false, true, new Runnable() { public void run() { supportOpen = true; } });
        button("What's new", 1646 + E, 126, 1856 + E, 186, false, true, new Runnable() { public void run() { newsDue = true; page = 0; } });
        p.setColor(0xFF1E2731); c.drawRect(664, 214, 1856 + E, 215, p);
        text("Save logs to USB", 664, 256, 30, TEXT, regular, Paint.Align.LEFT);
        text(fitW(exportMsg != null ? exportMsg : "Shows when you drove and charged, not where.", 740 + E, 26), 664, 288, 26,
            exportMsg != null ? CYAN : DIM, regular, Paint.Align.LEFT);
        final boolean with = exportDrives;
        button(with ? "Drives: yes" : "Drives: no", 1424 + E, 236, 1630 + E, 296, with, true, new Runnable() { public void run() { exportDrives = !with; } });
        button("Save to USB", 1646 + E, 236, 1856 + E, 296, false, true, new Runnable() { public void run() {
            exportMsg = "Saving\u2026 leave the drive in.";
            new Thread(new Runnable() { public void run() { exportMsg = Export.run(getContext(), with); postInvalidate(); } }).start();
            exportDrives = false;   // asked for each time
        } });
        p.setColor(0xFF1E2731); c.drawRect(664, 320, 1856 + E, 321, p);
        final SharedPreferences sp = prefs();
        final boolean keep = sp.getBoolean("driveLog", true);
        text("Keep a drive log", 664, 368, 30, TEXT, regular, Paint.Align.LEFT);
        text(fitW(keep ? "Time, distance, energy, places and how you drove." : "Off: new drives aren't kept.", 850 + E, 26), 664, 400, 26, keep ? DIM : GREY, regular, Paint.Align.LEFT);
        hit(664, 338, 1856 + E, 426, new Runnable() { public void run() { forgetAt = 0; sp.edit().putBoolean("driveLog", !sp.getBoolean("driveLog", true)).apply(); } });
        toggle(1800 + E, 344, keep, null);
        final int kept = Monitor.drives == null ? 0 : Monitor.drives.history().size();
        final long up = SystemClock.uptimeMillis();
        final boolean sure = forgetAt > 0 && up - forgetAt < 6000;
        button(kept == 0 ? "No drives" : sure ? "Tap to confirm" : "Delete drives", 1530 + E, 352, 1750 + E, 412, sure, kept > 0, new Runnable() { public void run() {
            if (!sure) { forgetAt = up; return; }
            forgetAt = 0;
            forgetDrives(ctx, kept);
        } });
        p.setColor(0xFF1E2731); c.drawRect(664, 434, 1856 + E, 435, p);
        final boolean hw = sp.getBoolean("hwDraw", true);
        switchRow("Hardware drawing", hw ? "Switch it off only if something on screen looks wrong."
            : "Off: drawn in software, slower.", hw ? DIM : AMBER, hw, 482, new Runnable() { public void run() {
                boolean on = !sp.getBoolean("hwDraw", true);
                sp.edit().putBoolean("hwDraw", on).apply();
                useHardware(on);
            } });
        String ci = ChargeInfo.error;
        text("Charging readings: " + (ci != null ? ci : s == null ? "not yet" : "charger " + raw(s, "HS_CCM_EVSEMAINSPWR") + " / "
            + raw(s, "HS_VCMS_EVSEPWRDIS") + " · AC " + raw(s, "HS_OBC_ACPWRDIS") + " (EV service " + raw(s, "OBC_ACPWRDIS")
            + ") · derating " + raw(s, "BCM_VCMS_CHGPWRDERATING")), 664, 594, 24, GREY, regular, Paint.Align.LEFT);
        long ga = Monitor.fixAge();
        text("GPS: " + (ga == Long.MAX_VALUE ? Monitor.gps : "last position " + (ga < 60000 ? ga / 1000 + " s" : ga / 60000 + " min") + " ago"
            + (Monitor.gps.startsWith("the head") || Monitor.gps.startsWith("no GPS") ? " · " + Monitor.gps : "")), 664, 630, 24, GREY, regular, Paint.Align.LEFT);
        text("Reading the car: " + (Monitor.status == null ? "not yet" : Monitor.status) + (s == null ? "" : " · " + s.raw.size() + " values"),
            664, 666, 24, GREY, regular, Paint.Align.LEFT);
    }

    private static String raw(Snapshot s, String name) {
        Integer v = s.raw.get(name);
        return v == null ? "–" : String.valueOf(v);
    }

    private void linkCloud() {
        final Context ctx = getContext();
        ask("Your server's address, with :8080 at the end", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, new Answer() {
            public void got(final String url) {
                ask("Code from the web page (Link a car)", "", InputType.TYPE_CLASS_NUMBER, new Answer() {
                    public void got(final String code) {
                        Cloud.state = "linking\u2026";
                        new Thread(new Runnable() { public void run() {
                            Cloud.state = Cloud.link(ctx, url, code);
                            postInvalidate();
                        } }, "kilowatch-link").start();
                    }
                });
            }
        });
    }

    private Answer rate(final SharedPreferences sp, final String key) {
        return new Answer() { public void got(String v) {
            float f = TimeOfUse.typedRate(v);
            if (!Float.isNaN(f)) { sp.edit().putFloat(key, f).apply(); Monitor.sessions(getContext()); }
        } };
    }

    private void away(Sessions.Session a, Snapshot s) {
        dim(0xB8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, new Runnable() { public void run() { Monitor.awaySession = null; } });
        r.set(560, 120, 1360, 600); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(560, 120, 1360, 600);
        text("While the car was off", 600, 184, 34, TEXT, light, Paint.Align.LEFT);
        text(Format.day(a.start) + " " + Format.clock(a.start) + " – " + Format.clock(a.end), 600, 220, 26, DIM, regular, Paint.Align.LEFT);
        text(Format.pct(a.soc0) + "% → " + Format.pct(a.soc1) + "%", 600, 310, 56, CYAN, light, Paint.Align.LEFT);
        text("about " + Format.num(a.kwh, 1) + " kWh · about " + Format.money(a.cost), 600, 366, 30, TEXT, regular, Paint.Align.LEFT);
        if (s != null) text("Range now " + Format.dist(s, s.rangeKm) + " " + Format.unit(s), 600, 406, 26, DIM, regular, Paint.Align.LEFT);
        wrap("Worked out from the battery level change, as the head unit was suspended while it charged.", 600, 456, 720, 24, GREY);
        button("History", 984, 512, 1160, 576, false, true, new Runnable() { public void run() { Monitor.awaySession = null; page = 2; session = null; drive = null; trip = null; showDrives = false; } });
        button("OK", 1176, 512, 1320, 576, true, true, new Runnable() { public void run() { Monitor.awaySession = null; } });
    }

    /** the What's new card: once after an update (WhatsNew), or from Settings > Help */
    Boolean newsDue;   // null: not checked yet (package-visible for the preview)

    private boolean newsWanted() {
        if (newsDue == null) {
            try { newsDue = WhatsNew.due(getContext()); } catch (Throwable t) { newsDue = false; }
        }
        return newsDue;
    }

    private void news() {
        final Runnable done = new Runnable() { public void run() {
            newsDue = false;
            try { WhatsNew.seen(getContext()); } catch (Throwable ignored) { }
        } };
        wayBack = done;
        dim(0xB8040A0E);
        hit(-E / 2, 0, lw - E / 2, H, done);
        float h = 0;
        for (String line : WhatsNew.LINES) h += wrapHeight(line, 850, 26) + 8;
        float top = Math.max(16, (H - (250 + h)) / 2), bottom = Math.min(H - 16, top + 250 + h);
        r.set(480, top, 1440, bottom); p.setColor(0xFF0F171F); c.drawRoundRect(r, 18, 18, p);
        card(480, top, 1440, bottom);
        text("What's new", 520, top + 64, 34, TEXT, light, Paint.Align.LEFT);
        text("Kilowatch " + Cloud.version(getContext()), 520, top + 100, 26, DIM, regular, Paint.Align.LEFT);
        float y = top + 150;
        for (String line : WhatsNew.LINES) {
            p.setColor(CYAN); c.drawCircle(530, y - 7, 4, p);
            y = wrap(line, 548, y, 850, 26, TEXT) + 8;
        }
        button("OK", 1230, bottom - 84, 1400, bottom - 20, true, true, done);
    }

    // ---------------------------------------------------------------- touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = (e.getX() - ox) / scale, y = (e.getY() - oy) / scale;   // the view's own drawing coordinates
        int act = e.getAction();
        if (steer(act, x, y)) { removeCallbacks(again); pressedHit = null; invalidate(); return true; }
        if (act == MotionEvent.ACTION_DOWN) {   // shade what's under the finger straight away
            Hit h = find(x, y);
            pressedHit = h != null && h.run != null ? h : null;
            pressedUntil = 0;
            repeated = false;
            removeCallbacks(again);
            if (h != null && h.repeat) { heldX = x; heldY = y; postDelayed(again, 450); }
            invalidate();
            return true;
        }
        if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) removeCallbacks(again);
        if (act == MotionEvent.ACTION_UP && repeated) { repeated = false; pressedHit = null; invalidate(); return true; }
        if (act == MotionEvent.ACTION_CANCEL) { pressedHit = null; invalidate(); return true; }
        if (act != MotionEvent.ACTION_UP) return true;
        Hit h = find(x, y);
        if (h != null) {
            if (h.run != null) {
                // the head unit's own touch sound, as its stock buttons (and HMG-API's) make;
                // the car's touch-sound setting decides whether it plays
                playSoundEffect(SoundEffectConstants.CLICK);
                h.run.run();
            }
            performClick();
        }
        if (pressedHit != null) pressedUntil = SystemClock.uptimeMillis() + PRESS_MS;
        invalidate();
        return true;
    }

    /** a small target counts out to this size around it: about 13 mm on this screen (cars: 12 mm or more) */
    static final float TOUCH = 84;

    /** the tap target at this point: the one on top, else the nearest small one just missed; a sheet keeps what's under it out */
    private Hit find(float x, float y) {
        Hit near = null, under = null, big = null;
        float best = Float.MAX_VALUE;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            boolean in = h.r.contains(x, y);
            if (in && h.r.width() > 1500) { under = h; break; }   // a sheet's or card's surroundings: nothing below counts
            if (in && h.r.height() <= TOUCH) return h;
            if (in) { big = big == null ? h : big; continue; }   // a card: a small button right beside it goes first (Edit, not the preset under it)
            if (h.run == null) continue;
            float ax = Math.max(0, TOUCH - h.r.width()) / 2, ay = Math.max(0, TOUCH - h.r.height()) / 2;
            float dx = Math.max(0, Math.max(h.r.left - x, x - h.r.right)), dy = Math.max(0, Math.max(h.r.top - y, y - h.r.bottom));
            if (dx > ax || dy > ay) continue;
            float d = dx * dx + dy * dy;
            if (d < best) { best = d; near = h; }
        }
        if (big != null) return near != null && best <= 14 * 14 ? near : big;
        return near != null ? near : under;
    }

    /** held on a stepper: again and again, faster than tapping; each time the target as drawn now */
    private float heldX, heldY;
    private boolean repeated;
    private final Runnable again = new Runnable() { public void run() {
        Hit h = find(heldX, heldY);
        if (h == null || !h.repeat || h.run == null) return;
        repeated = true;
        h.run.run();
        invalidate();
        postDelayed(this, 110);
    } };

    /** every tap target of the last frame as {left, top, right, bottom}, for the preview's check */
    List<float[]> targets() {
        List<float[]> o = new ArrayList<float[]>();
        for (Hit h : hits) {
            if (h.r.width() > 1500) o.clear();
            else if (h.run != null) o.add(new float[] { h.r.left, h.r.top, h.r.right, h.r.bottom });
        }
        return o;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
