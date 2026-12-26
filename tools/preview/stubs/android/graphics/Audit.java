package android.graphics;

import java.awt.Shape;
import java.awt.geom.*;
import java.util.*;

/**
 * Checks each drawn screen for text that can't be read: smaller than MIN (at 1920x720), over other text, running
 * out of the box it starts in or off the screen, or with too little contrast against what's behind it.
 */
public final class Audit {
    public static final float MIN = 24;
    public static final double CONTRAST = 7;
    /** sizes as they come out on the screen, for the pages laid out for it */
    public static boolean onScreen;
    static final class Txt { String s; float size; Rectangle2D b; }
    static final List<Txt> texts = new ArrayList<Txt>();
    static final List<Rectangle2D> boxes = new ArrayList<Rectangle2D>(), lines = new ArrayList<Rectangle2D>();
    static final Set<String> found = new LinkedHashSet<String>();

    static void clear() { texts.clear(); boxes.clear(); lines.clear(); found.clear(); }

    static void box(Canvas c, float l, float t, float r, float b, boolean opaque) {
        if (c.img.getWidth() < 1000) return;   // the pixel mode's small picture
        Rectangle2D q = c.g.getTransform().createTransformedShape(new Rectangle2D.Float(l, t, r - l, b - t)).getBounds2D();
        if (opaque && q.getWidth() > 600 && q.getHeight() > 90) {   // a popup over the page: what it covers doesn't count
            for (Iterator<Txt> i = texts.iterator(); i.hasNext();) if (i.next().b.intersects(q)) i.remove();
            for (List<Rectangle2D> x : Arrays.asList(boxes, lines)) for (Iterator<Rectangle2D> i = x.iterator(); i.hasNext();) if (i.next().intersects(q)) i.remove();
        }
        if (opaque && q.getHeight() >= 25) for (Iterator<Rectangle2D> i = lines.iterator(); i.hasNext();) if (i.next().intersects(q)) i.remove();
        if (q.getHeight() >= 18 && q.getWidth() >= 18) boxes.add(q);
    }

    static void rect(Canvas c, float l, float t, float r, float b) {
        if (c.img.getWidth() < 1000) return;
        if (r - l > 1500 && b - t > 600) { texts.clear(); boxes.clear(); lines.clear(); return; }   // a new background or a sheet's shade: what's under it doesn't count
        Rectangle2D q = c.g.getTransform().createTransformedShape(new Rectangle2D.Float(l, t, r - l, b - t)).getBounds2D();
        if (b - t <= 3 && r - l > 60) lines.add(q);
    }

    static double lum(int c) {
        double o = 0; double[] k = { .2126, .7152, .0722 };
        for (int i = 0; i < 3; i++) { double v = ((c >> (16 - 8 * i)) & 255) / 255.0; o += k[i] * (v <= .03928 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4)); }
        return o;
    }

    static void text(Canvas c, String s, float x, float y, Paint p, java.awt.font.GlyphVector v) {
        if (s.trim().isEmpty()) return;
        AffineTransform at = c.g.getTransform();
        Shape sh = at.createTransformedShape(v.getVisualBounds().createIntersection(v.getLogicalBounds()));
        Rectangle2D w = v.getVisualBounds(); w.setRect(w.getX() + x, w.getY() + y, w.getWidth(), w.getHeight());
        Txt t = new Txt(); t.s = s; t.size = (float) (p.size * (onScreen ? at.getScaleY() : 1)); t.b = at.createTransformedShape(w).getBounds2D();
        if (t.size < MIN - 0.01) found.add("small " + t.size + ": " + s);
        // what's behind, just left of and above the text
        int px = (int) t.b.getX() - 3, py = (int) t.b.getCenterY();
        if (px >= 0 && py >= 0 && px < c.img.getWidth() && py < c.img.getHeight() && (p.color >>> 24) > 0) {
            int bg = c.img.getRGB(px, py), a = p.color >>> 24, fg = 0;
            for (int k = 0; k < 24; k += 8) fg |= (((p.color >> k) & 255) * a + ((bg >> k) & 255) * (255 - a)) / 255 << k;
            double l1 = lum(fg), l2 = lum(bg), r = (Math.max(l1, l2) + .05) / (Math.min(l1, l2) + .05);
            if (r < CONTRAST && r > 1.02) found.add(String.format(Locale.US, "contrast %.1f: %s", r, s));
        }
        texts.add(t);
    }

    /** the findings for the screen drawn since the last background */
    public static List<String> check(int w, int h) {
        for (int i = 0; i < texts.size(); i++) {
            Txt a = texts.get(i);
            if (a.b.getX() < 0 || a.b.getMaxX() > w || a.b.getMaxY() > h) found.add("off the screen: " + a.s);
            for (int j = 0; j < i; j++) {
                Rectangle2D o = a.b.createIntersection(texts.get(j).b);
                if (o.getWidth() > -5 && o.getHeight() > 0) found.add("over other text: \"" + texts.get(j).s + "\" and \"" + a.s + "\"");
            }
            for (Rectangle2D b : boxes) {
                Rectangle2D o = a.b.createIntersection(b);
                if (o.getWidth() > 1 && o.getHeight() > 1 && !b.contains(a.b)) found.add("across an edge (" + (int) b.getX() + "," + (int) b.getY() + " " + (int) b.getWidth() + "x" + (int) b.getHeight() + "): " + a.s);
                else if (b.contains(a.b) && b.getHeight() < 700 && b.getWidth() > 60 && (a.b.getX() - b.getX() < 5 || b.getMaxX() - a.b.getMaxX() < 5)) found.add("tight in its box: " + a.s);
            }
            for (Rectangle2D l : lines) if (a.b.intersects(l)) found.add("on a line: " + a.s);
        }
        return new ArrayList<String>(found);
    }

    public static void start() { clear(); }
}
