package android.graphics;

public class LinearGradient extends Shader {
    final float x0, y0, x1, y1; final int[] c; final float[] s;
    public LinearGradient(float x0, float y0, float x1, float y1, int a, int b, TileMode m) { this(x0, y0, x1, y1, new int[] { a, b }, null, m); }
    public LinearGradient(float x0, float y0, float x1, float y1, int[] c, float[] s, TileMode m) {
        this.x0 = x0; this.y0 = y0; this.x1 = x1 == x0 && y1 == y0 ? x1 + 1 : x1; this.y1 = y1; this.c = c; this.s = s;
    }
    java.awt.Paint paint() { return new java.awt.LinearGradientPaint(x0, y0, x1, y1, stops(s, c.length), cols(c)); }
}
