package com.nemesis.kilowatch;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

/**
 * Kilowatch's marks for its cards in ccNC, as fine line art in the soft grey of ccNC's own icons (Nick, 2026-12-26: the app's
 * coloured tile stood out there). Kilowatch's own shapes, drawn here; nothing of ccNC's is copied. ccNC shows them as they come,
 * so a light theme gets a dark one.
 */
final class CcncIcon {
    private CcncIcon() {}

    static final int CHARGE = 0, ENERGY = 1, SIZE = 192;
    private static final Bitmap[] made = new Bitmap[4];

    static synchronized Bitmap of(int what, boolean light) {
        int k = what * 2 + (light ? 1 : 0);
        if (made[k] == null) made[k] = draw(what, light);
        return made[k];
    }

    private static Bitmap draw(int what, boolean light) {
        Bitmap b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(6); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        p.setShader(new LinearGradient(0, 30, 0, 162, light ? 0xFF59626C : 0xFFDADDE1, light ? 0xFF7A838C : 0xFF9CA2A9, Shader.TileMode.CLAMP));
        Path s = new Path();
        if (what == CHARGE) {   // the logo: a ring that isn't closed, and the bolt
            double r = 60;
            for (int i = 0; i <= 90; i++) {   // from the top, clockwise, three quarters round
                double a = Math.toRadians(-90 + 3 * i);
                float x = (float) (96 + r * Math.cos(a)), y = (float) (96 + r * Math.sin(a));
                if (i == 0) s.moveTo(x, y); else s.lineTo(x, y);
            }
            c.drawPath(s, p);
            float k = 60 / 148f;
            float[] v = { 267, 169.5f, 193.4f, 268.9f, 246.8f, 268.9f, 235.8f, 342.5f, 318.6f, 241.3f, 265.2f, 241.3f };
            Path z = new Path();
            for (int i = 0; i < v.length; i += 2) {
                float x = 96 + (v[i] - 256) * k, y = 96 + (v[i + 1] - 256) * k;
                if (i == 0) z.moveTo(x, y); else z.lineTo(x, y);
            }
            z.close();
            p.setStrokeWidth(5); c.drawPath(z, p);
        } else {   // the Energy page's: one line going to three
            for (int i = -1; i <= 1; i++) {
                s.moveTo(58, 96);
                s.cubicTo(96, 96, 92, 96 + i * 44, 132, 96 + i * 44);
            }
            c.drawPath(s, p);
            c.drawCircle(46, 96, 11, p);
            for (int i = -1; i <= 1; i++) c.drawCircle(143, 96 + i * 44, 10, p);
        }
        return b;
    }
}
