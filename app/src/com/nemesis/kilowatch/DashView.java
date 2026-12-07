package com.nemesis.kilowatch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.Calendar;
import java.util.List;
import java.util.Map;

/**
 * The whole app is drawn here at 1920x720 (the head unit's screen) and scaled to the
 * view: a rail on the left (Charging, Schedule, History, Signals) and the page.
 * Read only: no page sends anything to the car.
 */
final class DashView extends View {
    static final int W = 1920, H = 720;
    static final int CYAN = 0xFF3DC4E6, AMBER = 0xFFE8A33A, BLUE = 0xFF6F9DB5, GREY = 0xFF8D99A6;
    static final int TEXT = 0xFFE8EDF2, DIM = 0xFFA9B4C0, LINE = 0xFF22303D;

    int page;   // 0 charging, 1 schedule, 2 history, 3 signals
    volatile String exportMsg;
    boolean awayDismissed;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final RectF r = new RectF();
    private final Path path = new Path();
    private float scale = 1, ox, oy;

    DashView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);   // glows (shadow layers) on shapes need software drawing on 4.4
    }

    // ---------------------------------------------------------------- drawing helpers

    private void card(float l, float t, float rr, float b) {
        r.set(l, t, rr, b);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(l, t, rr, b, 0xEB1C2A37, 0xEB0F171F, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 18, 18, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        p.setColor(LINE);
        c.drawRoundRect(r, 18, 18, p);
        p.setStyle(Paint.Style.FILL);
    }

    private float text(String s, float x, float y, float size, int color, Typeface tf, Paint.Align a) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(size);
        p.setColor(color);
        p.setTypeface(tf);
        p.setTextAlign(a);
        c.drawText(s, x, y, p);
        return p.measureText(s);
    }

    private void label(String s, float x, float y) {
        text(s.toUpperCase(), x, y, 15, DIM, medium, Paint.Align.LEFT);
    }

    private Canvas c;

    @Override
    protected void onDraw(Canvas canvas) {
        c = canvas;
        float sx = getWidth() / (float) W, sy = getHeight() / (float) H;
        scale = Math.min(sx, sy);
        ox = (getWidth() - W * scale) / 2;
        oy = (getHeight() - H * scale) / 2;
        canvas.drawColor(0xFF080D12);
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(scale, scale);

        Snapshot s = Monitor.latest;
        int accent = accent(s);
        p.setShader(new RadialGradient(992, 450, 760, new int[] { tint(accent, 0x30), 0xFF0B1218, 0xFF080D12 },
            new float[] { 0, .55f, 1 }, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);

        rail();
        if (s == null) waiting();
        else if (page == 0) charging(s, accent);
        else if (page == 1) schedule(s);
        else if (page == 2) history(s);
        else signals(s);
        Sessions.Session a = Monitor.awaySession;
        if (a != null && !awayDismissed) away(a, s);
        canvas.restore();

        boolean animate = page == 0 && s != null && (s.state == Snapshot.State.AC || s.state == Snapshot.State.DC || s.state == Snapshot.State.V2L);
        postInvalidateDelayed(animate ? 50 : 1000);
    }

    static int accent(Snapshot s) {
        if (s == null) return CYAN;
        switch (s.state) {
            case DC: case STOPPED: case V2L: return AMBER;
            case WAITING: return BLUE;
            case UNPLUGGED: case UNKNOWN: return GREY;
            default: return CYAN;
        }
    }

    static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    // ---------------------------------------------------------------- rail

    private static final String[] PAGES = { "Charging", "Schedule", "History", "Signals" };

    private void rail() {
        p.setShader(new LinearGradient(0, 0, 0, H, 0xFF111A23, 0xFF0B1117, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 104, H, p);
        p.setShader(null);
        p.setColor(0xFF1E2A36);
        c.drawRect(103, 0, 104, H, p);
        // our mark: a bolt in a rounded square
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(CYAN);
        r.set(26, 28, 78, 80); c.drawRoundRect(r, 16, 16, p);
        p.setStyle(Paint.Style.FILL);
        bolt(52, 54, 1.1f, CYAN);
        for (int i = 0; i < PAGES.length; i++) {
            float y = 124 + i * 84;
            boolean on = i == page;
            if (on) {
                r.set(18, y, 86, y + 68);
                p.setColor(0xFF15303B); c.drawRoundRect(r, 18, 18, p);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(0xFF2A5867); c.drawRoundRect(r, 18, 18, p);
                p.setStyle(Paint.Style.FILL);
            }
            icon(i, 52, y + 34, on ? CYAN : GREY);
        }
        text("KILOWATCH", 52, 690, 12, DIM, medium, Paint.Align.CENTER);
    }

    private void icon(int i, float x, float y, int color) {
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.4f); p.setStrokeCap(Paint.Cap.ROUND);
        if (i == 0) { for (int k = 0; k < 4; k++) { float dx = (k % 2) * 16 - 15, dy = (k / 2) * 16 - 15; r.set(x + dx, y + dy, x + dx + 13, y + dy + 13); c.drawRoundRect(r, 3, 3, p); } }
        else if (i == 1) { c.drawCircle(x, y, 14, p); c.drawLine(x, y, x, y - 8, p); c.drawLine(x, y, x + 6, y + 4, p); }
        else if (i == 2) { c.drawLine(x - 14, y + 12, x + 14, y + 12, p); for (int k = 0; k < 3; k++) c.drawLine(x - 9 + k * 9, y + 12, x - 9 + k * 9, y - 4 - k * 5, p); }
        else { path.reset(); path.moveTo(x - 15, y); path.lineTo(x - 7, y); path.lineTo(x - 3, y - 10); path.lineTo(x + 3, y + 10); path.lineTo(x + 7, y); path.lineTo(x + 15, y); c.drawPath(path, p); }
        p.setStyle(Paint.Style.FILL);
    }

    private void bolt(float x, float y, float k, int color) {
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
        text(Monitor.status == null ? "" : Monitor.status, 1010, 390, 20, DIM, regular, Paint.Align.CENTER);
    }

    private void charging(Snapshot s, int A) {
        long now = SystemClock.uptimeMillis();
        boolean live = s.state == Snapshot.State.AC || s.state == Snapshot.State.DC;
        boolean v2l = s.state == Snapshot.State.V2L;
        float target = s.targetForState();

        // battery card
        card(128, 24, 528, 696);
        label("Battery", 154, 62);
        float cx = 328, cy = 350, rad = 125;
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(18); p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xFF1E2C38); c.drawCircle(cx, cy, rad, p);
        if (!Float.isNaN(s.soc)) {
            r.set(cx - rad, cy - rad, cx + rad, cy + rad);
            p.setColor(A);
            if (live || v2l) p.setShadowLayer(14, 0, 0, A);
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
        text(target > 0 ? (v2l ? "STOPS AT " : "TARGET ") + (int) target + "%" : "", cx, cy + 70, 17, GREY, medium, Paint.Align.CENTER);
        p.setColor(LINE); c.drawRect(154, 620, 502, 621, p);
        String note = v2l ? "Discharging" : live ? "Charging" : s.state == Snapshot.State.DONE ? "At your limit"
            : s.state == Snapshot.State.STOPPED ? "Stopped" : "Resting";
        text(note, cx, 662, 22, A, regular, Paint.Align.CENTER);

        // centre: title, line, status, car
        String[] t = titles(s);
        text(t[0], 552, 84, 48, TEXT, light, Paint.Align.LEFT);
        text(t[1], 552, 124, 21, DIM, regular, Paint.Align.LEFT);
        boolean warn = s.state == Snapshot.State.STOPPED;
        text(t[2], 992, 176, 16, warn ? AMBER : A, medium, Paint.Align.CENTER);
        car(s, A, now, live, v2l);

        // charging status card
        card(1456, 24, 1896, 428);
        String[] st = status(s);
        label(st[0], 1482, 62);
        bolt(1508, 158, 2.2f, live || v2l ? A : tint(A, 0x99));
        if (live || v2l) p.setShadowLayer(22, 0, 0, tint(A, 0x66));
        float bw = text(st[1], 1540, 196, 116, live ? 0xFFF2FBFE : TEXT, light, Paint.Align.LEFT);
        p.clearShadowLayer();
        text(st[2], 1540 + bw + 10, 196, 36, A, regular, Paint.Align.LEFT);
        text(st[3], 1482, 250, 19, 0xFFC3CCD5, regular, Paint.Align.LEFT);
        text(st[4], 1482, 278, 19, GREY, regular, Paint.Align.LEFT);
        r.set(1482, 304, 1870, 400);
        p.setColor(0x990A1016); c.drawRoundRect(r, 12, 12, p);
        p.setColor(0xFF1E2A36); c.drawRect(1498, 352, 1854, 353, p);
        text(st[5], 1498, 336, 18, DIM, regular, Paint.Align.LEFT);
        text(st[6], 1854, 336, 18, TEXT, regular, Paint.Align.RIGHT);
        text(st[7], 1498, 384, 18, DIM, regular, Paint.Align.LEFT);
        text(st[8], 1854, 384, 18, TEXT, regular, Paint.Align.RIGHT);

        // range card
        card(1456, 452, 1896, 696);
        label("Estimated range", 1482, 490);
        float rw = text(Format.dist(s, s.rangeKm), 1482, 580, 64, TEXT, light, Paint.Align.LEFT);
        text(Format.unit(s), 1482 + rw + 8, 580, 24, DIM, regular, Paint.Align.LEFT);
        String at = Float.isNaN(s.rangeAtTargetKm) ? "" : Format.dist(s, s.rangeAtTargetKm) + " " + Format.unit(s) + " at " + (int) target + "%";
        text(v2l || target <= 0 ? "" : at, 1482, 622, 19, A, regular, Paint.Align.LEFT);
        path.reset(); path.moveTo(1896, 590); path.cubicTo(1850, 600, 1820, 610, 1812, 630); path.cubicTo(1800, 660, 1780, 680, 1740, 696);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3); p.setColor(A); c.drawPath(path, p); p.setStyle(Paint.Style.FILL);
    }

    /** our own top-down car (front to the left) with the battery lit inside the floor */
    private void car(Snapshot s, int A, long now, boolean live, boolean v2l) {
        // platform
        p.setShader(new RadialGradient(992, 560, 380, tint(A, 0x50), tint(A, 0), Shader.TileMode.CLAMP));
        r.set(612, 500, 1372, 620); c.drawOval(r, p); p.setShader(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f);
        float[][] rings = { { 400, 66, 0x30 }, { 320, 52, 0x55 }, { 230, 36, 0x75 } };
        for (float[] g : rings) { p.setColor(tint(A, (int) g[2])); r.set(992 - g[0], 560 - g[1], 992 + g[0], 560 + g[1]); c.drawOval(r, p); }
        p.setStyle(Paint.Style.FILL);
        // wheels
        p.setColor(0xFF05080B);
        float[] wx = { 710, 1170 };
        for (float x : wx) { r.set(x, 238, x + 96, 262); c.drawRoundRect(r, 8, 8, p); r.set(x, 538, x + 96, 562); c.drawRoundRect(r, 8, 8, p); }
        // body
        path.reset();
        r.set(620, 250, 1370, 550);
        path.addRoundRect(r, new float[] { 150, 150, 70, 70, 70, 70, 150, 150 }, Path.Direction.CW);
        p.setShader(new LinearGradient(0, 250, 0, 550, new int[] { 0xFF26313C, 0xFF384654, 0xFF26313C }, null, Shader.TileMode.CLAMP));
        c.drawPath(path, p); p.setShader(null);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2); p.setColor(tint(A, 0x55)); c.drawPath(path, p); p.setStyle(Paint.Style.FILL);
        // glass and cabin
        p.setColor(0xFF0A0F14);
        r.set(770, 280, 1250, 520); c.drawRoundRect(r, 46, 46, p);
        p.setColor(0x18FFFFFF);
        r.set(784, 292, 836, 508); c.drawRoundRect(r, 24, 24, p);
        // mirrors and lights
        p.setColor(0xFF2C3846);
        r.set(812, 228, 846, 252); c.drawRoundRect(r, 8, 8, p); r.set(812, 548, 846, 572); c.drawRoundRect(r, 8, 8, p);
        p.setColor(0xFFE8EDF2);
        for (int k = 0; k < 4; k++) { c.drawRect(634, 300 + k * 10, 640, 306 + k * 10, p); c.drawRect(634, 466 + k * 10, 640, 472 + k * 10, p); }
        p.setColor(0xFFE0484A); c.drawRect(1360, 300, 1365, 500, p);

        // battery cells: 2 rows of 6, lit to the battery level, a slow wave while charging
        int lit = Float.isNaN(s.soc) ? 0 : Math.round(s.soc / 100f * 6);
        float x0 = 812, y0 = 304, cw = 64, ch = 90, gap = 8;
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 6; col++) {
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
                p.setColor(on || filling ? tint(A, (int) (a * 255)) : 0x800E1A22);
                if (on && (live || v2l)) p.setShadowLayer(10, 0, 0, A);
                c.drawRoundRect(r, 7, 7, p);
                p.clearShadowLayer();
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.5f); p.setColor(tint(A, on ? 0xE6 : 0x55));
                c.drawRoundRect(r, 7, 7, p); p.setStyle(Paint.Style.FILL);
            }
        }

        // cable to the charge port (rear right: top edge near the back), pulses while energy flows
        if (s.plugged || v2l) {
            path.reset(); path.moveTo(1432, 196); path.cubicTo(1400, 196, 1370, 236, 1318, 252);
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
            p.setColor(A); c.drawCircle(1316, 252, 6, p);
        }
    }

    private static String lim(int t) {
        return t > 0 ? "full to " + t + "% " : "";
    }

    /** title, line under it, status line */
    private static String[] titles(Snapshot s) {
        String done = Format.doneAt(s);
        switch (s.state) {
            case AC: return new String[] { "Charging", "AC · " + lim(s.targetAc) + "at " + done, "CHARGING" };
            case DC: return new String[] { "Fast charging", "DC · " + lim(s.targetDc) + "at " + done, "FAST CHARGING" };
            case WAITING: return new String[] { "Scheduled", "Plugged in, waiting to start", "WAITING" };
            case DONE: return new String[] { "Charge complete", "At your limit · unplug any time", "COMPLETE" };
            case STOPPED: return new String[] { "Charging stopped", "Stopped before your limit (code " + Math.max(s.stopCode, s.alarmCode) + ")", "CHARGING STOPPED" };
            case V2L: return new String[] { "V2L", "Powering devices" + (s.v2lStopSoc > 0 ? " · stops at " + s.v2lStopSoc + "%" : ""), "V2L ON" };
            case IDLE: return new String[] { "Parked", "Car on · climate running", "NOT PLUGGED IN" };
            default: return new String[] { "Ready to drive", "Not plugged in", "NOT PLUGGED IN" };
        }
    }

    /** label, big number, unit, two lines, two rows (label, value) */
    private String[] status(Snapshot s) {
        Sessions.Session cur = Monitor.sessions == null ? null : Monitor.sessions.current();
        String added = cur == null ? Format.DASH : Format.num(cur.kwh, 1) + " kWh";
        switch (s.state) {
            case AC: case DC:
                return new String[] { "Charging status", Format.num(s.powerKw, s.powerKw >= 100 ? 0 : 1), "kW",
                    s.targetForState() > 0 ? "Charging to " + (int) s.targetForState() + "%" : "Charging", "Ready by " + Format.doneAt(s),
                    "Time remaining", Format.duration(s.minutesLeft), "Energy added", added };
            case V2L:
                return new String[] { "V2L output", Format.num(s.powerKw, 1), "kW", s.v2lStopSoc > 0 ? "Stops at " + s.v2lStopSoc + "%" : "",
                    "in " + Format.duration(s.v2lMinutesLeft), "Time until stop", Format.duration(s.v2lMinutesLeft),
                    "Range left at stop", Format.DASH };
            case IDLE:
                return new String[] { "Using now", Format.num(s.climateW / 1000f, 1), "kW", "Climate", "while parked",
                    "Battery heating", Float.isNaN(s.heaterW) ? Format.DASH : Format.num(s.heaterW, 0) + " W",
                    "12 V systems", Float.isNaN(s.lowVoltW) ? Format.DASH : Format.num(s.lowVoltW, 0) + " W" };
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

    private void schedule(Snapshot s) {
        card(128, 24, 1896, 696);
        text("Charge settings in the car", 168, 90, 34, TEXT, light, Paint.Align.LEFT);
        text("Read only in this version: changing them comes after each setting has been reviewed.", 168, 128, 19, DIM, regular, Paint.Align.LEFT);
        String[][] rows = {
            { "AC charge limit", s.targetAc < 0 ? Format.DASH : s.targetAc + "%" },
            { "DC charge limit", s.targetDc < 0 ? Format.DASH : s.targetDc + "%" },
            { "AC charging current", raw(s.groups.get("getLastOBCCurrentInfo")) },
            { "Off-peak charging", raw(s.groups.get("getLastEconomicChargeTime")) },
            { "Departure and climate", raw(s.groups.get("getLastDepartTimeNClimateSet")) },
            { "Schedule in use", raw(s.groups.get("getRealSchedInfo")) },
        };
        float y = 200;
        for (String[] row : rows) {
            text(row[0], 168, y, 22, DIM, regular, Paint.Align.LEFT);
            text(row[1], 1856, y, 22, TEXT, regular, Paint.Align.RIGHT);
            p.setColor(LINE); c.drawRect(168, y + 24, 1856, y + 25, p);
            y += 72;
        }
        text("Values in brackets are what the car reports, before decoding: the EV data dump will tell what each number means.", 168, 660, 17, GREY, regular, Paint.Align.LEFT);
    }

    private static String raw(int[] v) {
        if (v == null) return Format.DASH;
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < v.length && i < 16; i++) b.append(i == 0 ? "" : ", ").append(v[i]);
        return b.append(v.length > 16 ? ", …]" : "]").toString();
    }

    private void history(Snapshot s) {
        List<Sessions.Session> h = Monitor.sessions == null ? null : Monitor.sessions.history();
        card(128, 24, 640, 696);
        Calendar cal = Calendar.getInstance();
        int month = cal.get(Calendar.MONTH), year = cal.get(Calendar.YEAR);
        float kwh = 0, cost = 0, home = 0;
        if (h != null) for (Sessions.Session x : h) {
            cal.setTimeInMillis(x.end);
            if (cal.get(Calendar.MONTH) == month && cal.get(Calendar.YEAR) == year) {
                kwh += x.kwh; cost += x.cost; if (!"dc".equals(x.kind)) home += x.kwh;
            }
        }
        label("This month", 160, 70);
        float w = text(Format.num(kwh, 1), 160, 170, 72, TEXT, light, Paint.Align.LEFT);
        text("kWh", 160 + w + 8, 170, 26, DIM, regular, Paint.Align.LEFT);
        text(Format.money(cost), 160, 260, 56, TEXT, light, Paint.Align.LEFT);
        if (kwh > 0) {
            float f = home / kwh;
            r.set(160, 300, 608, 316); p.setColor(AMBER); c.drawRoundRect(r, 8, 8, p);
            r.set(160, 300, 160 + 448 * f, 316); p.setColor(CYAN); c.drawRoundRect(r, 8, 8, p);
            text("Home / AC " + Math.round(f * 100) + "%", 160, 346, 18, CYAN, regular, Paint.Align.LEFT);
            text("DC " + Math.round((1 - f) * 100) + "%", 608, 346, 18, AMBER, regular, Paint.Align.RIGHT);
        }
        text("Energy is the battery level change × pack size.", 160, 660, 16, GREY, regular, Paint.Align.LEFT);

        card(664, 24, 1896, 696);
        text("Charging sessions", 700, 84, 30, TEXT, regular, Paint.Align.LEFT);
        if (h == null || h.isEmpty()) {
            text("None yet: sessions show here once the car has charged.", 700, 150, 20, DIM, regular, Paint.Align.LEFT);
            return;
        }
        float y = 150;
        for (int i = h.size() - 1; i >= 0 && y < 680; i--, y += 58) {
            Sessions.Session x = h.get(i);
            text(Format.day(x.end), 700, y, 20, TEXT, regular, Paint.Align.LEFT);
            text("dc".equals(x.kind) ? "DC" : "away".equals(x.kind) ? "While off" : "AC", 860, y, 20, "dc".equals(x.kind) ? AMBER : CYAN, regular, Paint.Align.LEFT);
            text(Format.pct(x.soc0) + " → " + Format.pct(x.soc1) + "%", 1080, y, 20, TEXT, regular, Paint.Align.LEFT);
            text(Format.num(x.kwh, 1) + " kWh" + (x.estimated ? " (est.)" : ""), 1320, y, 20, TEXT, regular, Paint.Align.LEFT);
            text(Format.money(x.cost), 1856, y, 20, TEXT, regular, Paint.Align.RIGHT);
            p.setColor(0xFF1E2731); c.drawRect(700, y + 20, 1856, y + 21, p);
        }
    }

    private void signals(Snapshot s) {
        card(128, 24, 1896, 696);
        text("Signals from the car (raw)", 160, 74, 28, TEXT, regular, Paint.Align.LEFT);
        text("state " + s.state + " · for checking the readings; nothing here is sent to the car", 560, 74, 17, DIM, regular, Paint.Align.LEFT);
        r.set(1620, 40, 1868, 96); p.setColor(0xFF2E3A47); c.drawRoundRect(r, 28, 28, p);
        text("Save to USB", 1744, 76, 20, TEXT, regular, Paint.Align.CENTER);
        if (exportMsg != null) text(exportMsg, 1868, 680, 17, CYAN, regular, Paint.Align.RIGHT);
        int i = 0;
        for (Map.Entry<String, Integer> e : s.raw.entrySet()) {
            float x = 160 + (i / 18) * 440, y = 118 + (i % 18) * 31;
            if (x > 1800) break;
            text(e.getKey(), x, y, 15, DIM, regular, Paint.Align.LEFT);
            text(String.valueOf(e.getValue()), x + 410, y, 15, TEXT, regular, Paint.Align.RIGHT);
            i++;
        }
    }

    private void away(Sessions.Session a, Snapshot s) {
        p.setColor(0xB8040A0E); c.drawRect(0, 0, W, H, p);
        card(560, 150, 1360, 570);
        text("While the car was off", 600, 214, 34, TEXT, light, Paint.Align.LEFT);
        text(Format.clock(a.start) + " – " + Format.clock(a.end), 600, 250, 19, DIM, regular, Paint.Align.LEFT);
        text(Format.pct(a.soc0) + "% → " + Format.pct(a.soc1) + "%", 600, 340, 56, CYAN, light, Paint.Align.LEFT);
        text("about " + Format.num(a.kwh, 1) + " kWh · about " + Format.money(a.cost), 600, 396, 24, TEXT, regular, Paint.Align.LEFT);
        text("Worked out from the battery level, as the head unit was suspended.", 600, 440, 17, GREY, regular, Paint.Align.LEFT);
        r.set(1180, 486, 1320, 542); p.setColor(CYAN); c.drawRoundRect(r, 28, 28, p);
        text("OK", 1250, 524, 22, 0xFF06161C, medium, Paint.Align.CENTER);
    }

    // ---------------------------------------------------------------- touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() != MotionEvent.ACTION_UP) return true;
        float x = (e.getX() - ox) / scale, y = (e.getY() - oy) / scale;
        if (Monitor.awaySession != null && !awayDismissed) { awayDismissed = true; invalidate(); return true; }
        if (page == 3 && x >= 1620 && x <= 1868 && y >= 40 && y <= 96) {
            exportMsg = "Saving\u2026";
            new Thread(new Runnable() { public void run() { exportMsg = Export.run(getContext()); postInvalidate(); } }).start();
            invalidate();
            return true;
        }
        if (x < 104) {
            for (int i = 0; i < PAGES.length; i++) {
                float top = 124 + i * 84;
                if (y >= top - 6 && y <= top + 74) { page = i; invalidate(); performClick(); }
            }
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
