package android.graphics;

public class RadialGradient extends Shader {
    final float x, y, r; final int[] c; final float[] s;
    public RadialGradient(float x, float y, float r, int a, int b, TileMode m) { this(x, y, r, new int[] { a, b }, null, m); }
    public RadialGradient(float x, float y, float r, int[] c, float[] s, TileMode m) { this.x = x; this.y = y; this.r = r; this.c = c; this.s = s; }
    java.awt.Paint paint() { return new java.awt.RadialGradientPaint(x, y, r, stops(s, c.length), cols(c)); }
}
