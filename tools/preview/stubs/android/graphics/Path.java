package android.graphics;

import java.awt.geom.*;

public class Path {
    public enum Direction { CW, CCW }
    Path2D.Float p = new Path2D.Float();
    public void reset() { p = new Path2D.Float(); }
    public void moveTo(float x, float y) { p.moveTo(x, y); }
    public void lineTo(float x, float y) { p.lineTo(x, y); }
    public void cubicTo(float a, float b, float c, float d, float e, float f) { p.curveTo(a, b, c, d, e, f); }
    public void addRoundRect(RectF r, float x, float y, Direction d) { addRoundRect(r, new float[] { x, y }, d); }
    public void close() { p.closePath(); }
    /** Android angles: degrees clockwise from 3 o'clock (Java2D's run counter-clockwise) */
    public void arcTo(RectF r, float start, float sweep, boolean forceMoveTo) {
        p.append(new Arc2D.Float(r.left, r.top, r.width(), r.height(), -start, -sweep, Arc2D.OPEN), !forceMoveTo);
    }
    public void addRoundRect(RectF r, float[] radii, Direction d) { p.append(new RoundRectangle2D.Float(r.left, r.top, r.width(), r.height(), radii[0] * 2, radii[1] * 2), false); }
}
