package android.graphics;

import java.awt.geom.*;
import java.util.*;

public class PathMeasure {
    private final List<float[]> pts = new ArrayList<float[]>();
    private float len;
    public PathMeasure(Path path, boolean closed) {
        PathIterator it = path.p.getPathIterator(null, 0.5);
        float[] c = new float[6]; float[] last = null;
        while (!it.isDone()) {
            it.currentSegment(c);
            float[] q = { c[0], c[1], 0 };
            if (last != null) len += (float) Math.hypot(q[0] - last[0], q[1] - last[1]);
            q[2] = len; pts.add(q); last = q; it.next();
        }
    }
    public float getLength() { return len; }
    public boolean getPosTan(float d, float[] pos, float[] tan) {
        for (int i = 1; i < pts.size(); i++) {
            float[] a = pts.get(i - 1), b = pts.get(i);
            if (b[2] >= d) { float t = b[2] == a[2] ? 0 : (d - a[2]) / (b[2] - a[2]); pos[0] = a[0] + (b[0] - a[0]) * t; pos[1] = a[1] + (b[1] - a[1]) * t; return true; }
        }
        return false;
    }
}
