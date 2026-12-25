package android.graphics;
public class Matrix {
    java.awt.geom.AffineTransform t = new java.awt.geom.AffineTransform();
    public void mapPoints(float[] p) { t.transform(p, 0, p, 0, p.length / 2); }
}
