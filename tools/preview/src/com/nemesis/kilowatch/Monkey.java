package com.nemesis.kilowatch;

import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import com.nemesis.kilowatch.core.*;
import java.awt.image.BufferedImage;
import java.util.Random;

/** Random taps, slides and readings on every screen: nothing may throw. After Preview's set-up (its files and settings). */
final class Monkey {
    static int run(DashView v, Snapshot[] states, int taps, long seed) {
        Random r = new Random(seed);
        java.util.Map<String, Integer> bad = new java.util.TreeMap<String, Integer>();
        int races = 0;
        for (int i = 0; i < taps; i++) {
            String at = "";
            try {
                if (r.nextInt(12) == 0) {
                    Monitor.latest = r.nextInt(25) == 0 ? null : states[r.nextInt(states.length)];
                    if (Monitor.latest != null) Monitor.latest.time = System.currentTimeMillis();
                }
                if (r.nextInt(40) == 0) v.pixelMode = !v.pixelMode;
                if (r.nextInt(60) == 0) { v.height = r.nextInt(3) == 0 ? 720 : 560 + r.nextInt(160); v.width = r.nextInt(8) == 0 ? 1280 : 1920; }
                if (r.nextInt(30) == 0) v.page = r.nextInt(5);
                SystemClock.now += r.nextInt(900);
                at = "page " + v.page + (v.pixelMode ? " pixels" : "") + (v.race != null ? " race" : "");
                draw(v);
                if (v.race != null) races++;
                java.util.List<float[]> t = v.targets();
                float x = r.nextInt(v.width), y = r.nextInt(v.height), k = v.height / 720f;
                if (!t.isEmpty() && r.nextInt(4) > 0) { float[] h = t.get(r.nextInt(t.size())); x = (h[0] + h[2]) / 2 * k; y = (h[1] + h[3]) / 2 * k; }
                v.onTouchEvent(new MotionEvent(x, y, MotionEvent.ACTION_DOWN));
                draw(v);
                if (v.posted != null && r.nextInt(3) == 0) v.posted.run();
                if (r.nextInt(5) == 0) v.onTouchEvent(new MotionEvent(x + r.nextInt(200) - 100, y + r.nextInt(200) - 100, MotionEvent.ACTION_MOVE));
                v.onTouchEvent(new MotionEvent(x, y, r.nextInt(20) == 0 ? MotionEvent.ACTION_CANCEL : MotionEvent.ACTION_UP));
                draw(v);
            } catch (Throwable e) {
                StringBuilder b = new StringBuilder(e.toString()).append(" on ").append(at);
                int n = 0;
                for (StackTraceElement s : e.getStackTrace()) if (s.getClassName().contains("nemesis") && n++ < 4) b.append(" < ").append(s.getMethodName()).append(':').append(s.getLineNumber());
                String q = b.toString();
                bad.put(q, bad.containsKey(q) ? bad.get(q) + 1 : 1);
            }
        }
        for (java.util.Map.Entry<String, Integer> e : bad.entrySet()) System.out.println("AUDIT TAP FAIL random taps: " + e.getValue() + " x " + e.getKey());
        System.out.println((bad.isEmpty() ? "TAP ok   " : "") + taps + " random taps (seed " + seed + "), " + races + " in the race");
        return bad.size();
    }

    private static final BufferedImage IMG = new BufferedImage(48, 27, BufferedImage.TYPE_INT_ARGB);   // a corner is enough: only errors count

    private static void draw(DashView v) { Canvas.dry = true; try { v.onDraw(new Canvas(IMG)); } finally { Canvas.dry = false; } }
}
