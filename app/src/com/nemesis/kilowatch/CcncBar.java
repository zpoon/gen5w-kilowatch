package com.nemesis.kilowatch;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * ccNC's own bars around Kilowatch's pages, in the ccNC look (CcncLook): the status strip along the top
 * (name, date, Bluetooth, clock), and the bottom row with back and home on the driver's side, what's playing on
 * the other, and Kilowatch's tabs between them as in ccNC's EV app. Adapted from ccNC's Chrome, with its
 * author's blessing (JacobPantuso/ccnc-gen5w, MIT, licenses/ccnc-gen5w-MIT.txt): sizes, colours and layout are ccNC's,
 * in the screen's own pixels (1920 x 720).
 */
final class CcncBar {
    /** what the bars can do outside Kilowatch (MainActivity) */
    interface Nav { void back(); void home(); void media(); boolean hasMedia(); }

    /** the page between the bars, at 720 high: from TOP to 720 - BOTTOM */
    static final int TOP = 54, BOTTOM = 94, SIDE = 24;
    private static final float ROW = 90, NAV_W = 330, PLAY_W = 472, ROUND = 20;

    // what's playing (CcncMedia, UI thread)
    static String title = "", artist = "", source = "";
    static Bitmap art;
    static long at, length;

    private final DashView view;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), pic = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF r = new RectF();
    private final Path path = new Path();
    private final boolean right = CcncLook.prop("persist.sys.climate.rhd").matches("1|true");   // right-hand drive

    CcncBar(DashView view) {
        this.view = view;
        line.setStyle(Paint.Style.STROKE);
    }

    static int ink() { return com.nemesis.kilowatch.core.Skin.light() ? 0xFF16212A : 0xFFFFFFFF; }
    private static int soft() { return com.nemesis.kilowatch.core.Skin.light() ? 0xFF404B55 : 0xFFC3CCD4; }

    void draw(Canvas c, int w, int h, CcncLook.Theme t, int page, final Nav nav) {
        float k = h / 720f, wide = Math.min(1, w / 1920f);
        strip(c, w, k, page);
        float top = h - ROW * k, navW = NAV_W * k * wide, playW = PLAY_W * k * Math.max(0.75f, wide);
        float navL = right ? w - navW : 0, playL = right ? 0 : w - playW;
        boolean play = nav == null || nav.hasMedia();

        pill(c, navL, top, navL + navW, h);
        float y = top + 45 * k;
        for (int i = 0; i < 2; i++) {
            float x = navL + navW * (i == 0 ? 0.25f : 0.71f), half = 40 * k;
            Bitmap b = i == 0 ? t.back : t.home;
            if (b != null && !com.nemesis.kilowatch.core.Skin.light()) { r.set(x - half, y - half, x + half, y + half); c.drawBitmap(b, null, r, pic); }
            else glyph(c, i == 0, x, y, k);
            final boolean back = i == 0;
            view.barHit(navL + navW * i / 2, top, navL + navW * (i + 1) / 2, h, new Runnable() { public void run() {
                if (nav == null) return;
                if (back) nav.back(); else nav.home();
            } });
        }

        // the tabs, centred between the two pills
        float side = Math.max(navW, play ? playW : navW), from = side + 20 * k, each = (w - 2 * from) / DashView.RAIL.length;
        for (int i = 0; i < DashView.RAIL.length; i++) {
            final int tab = DashView.RAIL[i];
            float x = from + each * (i + 0.5f);
            boolean on = tab == page;
            view.tab(c, tab, x, y - 6 * k, 1.5f * k, on);
            if (on) {
                p.setColor(com.nemesis.kilowatch.core.Skin.fill(DashView.CYAN));
                r.set(x - 32 * k, h - 13 * k, x + 32 * k, h - 8 * k); c.drawRoundRect(r, 3 * k, 3 * k, p);
            }
            view.barHit(x - each / 2 + 2, top, x + each / 2 - 2, h, new Runnable() { public void run() { view.go(tab); } });
        }
        if (play) playing(c, playL, top, playW, h, k, t, nav);
    }

    /** the page named top left, as ccNC names its apps there; the first one is the app itself */
    private static final String[] NAMES = { "Kilowatch", "Charge plan", "History", "Settings", "Energy" };

    private void strip(Canvas c, int w, float k, int page) {
        Date now = new Date();
        Locale l = Locale.getDefault();
        boolean h24 = view.clock24();
        float y = 38 * k, m = 44 * k;
        p.setTypeface(view.strong()); p.setTextScaleX(1); p.setColor(ink());
        p.setTextAlign(Paint.Align.LEFT); p.setTextSize(30 * k);
        String name = NAMES[page];
        c.drawText(name, m, y, p);
        view.barHit(0, 0, m + p.measureText(name) + m, 57 * k, new Runnable() { public void run() { view.go(0); view.boltTapped(); } });   // the rail's bolt
        p.setTextAlign(Paint.Align.CENTER); p.setTextSize(28 * k);
        c.drawText(new SimpleDateFormat("EEE, MMM. d", l).format(now), w / 2f, y, p);
        p.setTextAlign(Paint.Align.RIGHT);
        float x = w - m;
        if (!h24) {
            String ap = new SimpleDateFormat("a", Locale.US).format(now).toUpperCase(Locale.US);
            p.setTextSize(24 * k); c.drawText(ap, x, y, p); x -= p.measureText(ap) + 6 * k;
        }
        String clock = new SimpleDateFormat(h24 ? "H:mm" : "h:mm", l).format(now);
        p.setTextSize(34 * k); c.drawText(clock, x, y, p); x -= p.measureText(clock) + 30 * k;
        if (!view.bluetooth()) return;
        float s = 13 * k, cy = y - 11 * k;
        path.reset();
        path.moveTo(x - s * 0.55f, cy - s * 0.45f); path.lineTo(x + s * 0.5f, cy + s * 0.45f); path.lineTo(x, cy + s);
        path.lineTo(x, cy - s); path.lineTo(x + s * 0.5f, cy - s * 0.45f); path.lineTo(x - s * 0.55f, cy + s * 0.45f);
        line.setStrokeWidth(2.6f * k); line.setColor(ink()); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(path, line);
    }

    private void pill(Canvas c, float l, float t, float rr, float b) {
        boolean day = com.nemesis.kilowatch.core.Skin.light();
        r.set(l, t + 1, rr, b - 1);
        p.setColor(day ? 0xB0FFFFFF : 0x1F85BAFF); c.drawRoundRect(r, ROUND, ROUND, p);
        line.setStrokeWidth(1); line.setColor(day ? 0x26203040 : 0x3185BAFF); c.drawRoundRect(r, ROUND, ROUND, line);
    }

    /** back and home by hand, when ccNC's pictures can't be read (or are white on a light theme) */
    private void glyph(Canvas c, boolean back, float x, float y, float k) {
        path.reset();
        if (back) { path.moveTo(x + 7 * k, y - 14 * k); path.lineTo(x - 8 * k, y); path.lineTo(x + 7 * k, y + 14 * k); }
        else {
            path.moveTo(x - 15 * k, y - 2 * k); path.lineTo(x, y - 15 * k); path.lineTo(x + 15 * k, y - 2 * k);
            path.lineTo(x + 15 * k, y + 14 * k); path.lineTo(x - 15 * k, y + 14 * k); path.close();
        }
        line.setStrokeWidth(3 * k); line.setColor(ink()); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
        c.drawPath(path, line);
    }

    private void playing(Canvas c, float l, float t, float w, float h, float k, CcncLook.Theme look, final Nav nav) {
        pill(c, l, t, l + w, h);
        float side = h - t;
        r.set(l, t, l + side, h);
        if (art != null) {
            c.save();
            path.reset(); path.addRoundRect(r, ROUND, ROUND, Path.Direction.CW);
            c.clipPath(path);
            float s = Math.max(side / art.getWidth(), side / art.getHeight()), aw = art.getWidth() * s, ah = art.getHeight() * s;
            r.set(l + (side - aw) / 2, t + (side - ah) / 2, l + (side + aw) / 2, t + (side + ah) / 2);
            c.drawBitmap(art, null, r, pic);
            c.restore();
        } else {
            p.setColor(0x2285BAFF); c.drawRoundRect(r, ROUND, ROUND, p);
            float x = l + side / 2, y = t + side / 2;
            line.setStrokeWidth(2.6f * k); line.setColor(ink()); line.setStrokeJoin(Paint.Join.ROUND);
            c.drawCircle(x, y, 19 * k, line);
            path.reset(); path.moveTo(x - 5 * k, y - 8 * k); path.lineTo(x + 8 * k, y); path.lineTo(x - 5 * k, y + 8 * k); path.close();
            c.drawPath(path, line);
        }
        if (length > 0) {
            c.save();
            path.reset(); r.set(l, t + 1, l + w, h - 1); path.addRoundRect(r, ROUND, ROUND, Path.Direction.CW);
            c.clipPath(path);
            p.setColor(0x33000000 | ink() & 0xFFFFFF); c.drawRect(l + side, t + 1, l + w, t + 5 * k, p);
            p.setColor(com.nemesis.kilowatch.core.Skin.fill(DashView.CYAN));
            c.drawRect(l + side, t + 1, l + side + (w - side) * Math.min(1f, at / (float) length), t + 5 * k, p);
            c.restore();
        }
        if (!title.isEmpty()) {
            float x = l + side + 18 * k, room = w - side - 32 * k;
            boolean two = !artist.isEmpty();
            p.setTypeface(view.plain()); p.setTextScaleX(1); p.setTextAlign(Paint.Align.LEFT); p.setTextSize(28 * k);
            p.setColor(ink()); c.drawText(fit(title, room), x, t + (two ? 40 : 54) * k, p);
            if (two) { p.setColor(soft()); c.drawText(fit(artist, room), x, t + 74 * k, p); }
        }
        view.barHit(l, t, l + w, h, new Runnable() { public void run() { if (nav != null) nav.media(); } });
    }

    private String fit(String s, float room) {
        if (p.measureText(s) <= room) return s;
        while (s.length() > 1 && p.measureText(s + "\u2026") > room) s = s.substring(0, s.length() - 1).trim();
        return s + "\u2026";
    }
}
