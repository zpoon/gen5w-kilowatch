package android.graphics;

public abstract class Shader {
    public enum TileMode { CLAMP, REPEAT, MIRROR }
    abstract java.awt.Paint paint();
    static java.awt.Color[] cols(int[] c) { java.awt.Color[] o = new java.awt.Color[c.length]; for (int i = 0; i < c.length; i++) o[i] = new java.awt.Color(c[i], true); return o; }
    static float[] stops(float[] s, int n) { if (s != null) return s; float[] o = new float[n]; for (int i = 0; i < n; i++) o[i] = i / (float) (n - 1); return o; }
}
