package android.graphics;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;

/** Java2D stand-in for the calls DashView makes, so the screens can be drawn off-car. */
public class Canvas {
    public static boolean hardware;   // the preview can draw as the hardware renderer would (fake glows)
    public boolean isHardwareAccelerated() { return hardware; }
    /** nothing is painted: for the thousands of frames where only what the page works out, or that nothing throws, counts */
    public static boolean dry;
    final Graphics2D g;
    final BufferedImage img;
    private final java.util.ArrayDeque<Object[]> stack = new java.util.ArrayDeque<Object[]>();

    public Canvas(BufferedImage img) {
        this.img = img;
        g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    public Canvas(Bitmap b) { this(b.img); }
    public void getMatrix(Matrix m) { m.t = g.getTransform(); }
    public void drawBitmap(Bitmap b, float x, float y, Paint p) {
        if (dry) return;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        g.setComposite(AlphaComposite.SrcOver);
        g.drawImage(b.img, Math.round(x), Math.round(y), null);
    }
    public void drawColor(int c) { if (dry) return; AffineTransform t = g.getTransform(); g.setTransform(new AffineTransform()); g.setColor(new java.awt.Color(c, true)); g.fillRect(0, 0, 4000, 4000); g.setTransform(t); }
    public int save() { stack.push(new Object[] { g.getTransform(), g.getClip() }); return stack.size(); }
    public void restoreToCount(int n) { while (stack.size() >= n) restore(); }
    public void restore() { Object[] o = stack.pop(); g.setTransform((AffineTransform) o[0]); g.setClip((Shape) o[1]); }
    public static final int ALL_SAVE_FLAG = 31;
    public int saveLayerAlpha(float l, float t, float r, float b, int a, int f) { return save(); }   // each screen is drawn settled here
    public boolean clipPath(Path p) { g.clip(p.p); return true; }
    public boolean clipRect(float l, float t, float r, float b) { g.clip(new Rectangle2D.Float(l, t, r - l, b - t)); return true; }
    public void translate(float x, float y) { g.translate(x, y); }
    public void scale(float x, float y) { g.scale(x, y); }

    void paint(Shape s, Paint p) {
        p.apply(g);
        if (dry) return;
        if (p.style == Paint.Style.STROKE) g.draw(s); else g.fill(s);
    }

    public void drawRect(float l, float t, float r, float b, Paint p) { Audit.rect(this, l, t, r, b); paint(new Rectangle2D.Float(l, t, r - l, b - t), p); }
    public void drawRect(RectF r, Paint p) { drawRect(r.left, r.top, r.right, r.bottom, p); }
    public void drawRoundRect(RectF r, float rx, float ry, Paint p) { Audit.box(this, r.left, r.top, r.right, r.bottom, p.style == Paint.Style.FILL && p.shader == null && p.alpha == 255); paint(new RoundRectangle2D.Float(r.left, r.top, r.width(), r.height(), rx * 2, ry * 2), p); }
    public void drawOval(RectF r, Paint p) { paint(new Ellipse2D.Float(r.left, r.top, r.width(), r.height()), p); }
    public void drawCircle(float x, float y, float rad, Paint p) { paint(new Ellipse2D.Float(x - rad, y - rad, rad * 2, rad * 2), p); }
    public void drawArc(RectF r, float start, float sweep, boolean center, Paint p) { paint(new Arc2D.Float(r.left, r.top, r.width(), r.height(), -start, -sweep, center ? Arc2D.PIE : Arc2D.OPEN), p); }
    public void drawLine(float a, float b, float c, float d, Paint p) { paint(new Line2D.Float(a, b, c, d), p); }
    public void drawPath(Path path, Paint p) { paint(path.p, p); }
    public void drawBitmap(Bitmap b, Rect src, RectF dst, Paint p) {
        if (dry) return;
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setComposite(AlphaComposite.SrcOver);
        g.drawImage(b.img, Math.round(dst.left), Math.round(dst.top), Math.round(dst.width()), Math.round(dst.height()), null);
    }
    public void drawText(String s, float x, float y, Paint p) {
        p.apply(g);
        if (dry) return;
        java.awt.Font f = p.font();
        g.setFont(f);
        g.setPaint(new java.awt.Color(p.color, true));
        if (s.isEmpty() || f.canDisplayUpTo(s) < 0) {
            float w = (float) g.getFontMetrics().getStringBounds(s, g).getWidth();
            if (p.align == Paint.Align.CENTER) x -= w / 2; else if (p.align == Paint.Align.RIGHT) x -= w;
            Audit.text(this, s, x, y, p, f.createGlyphVector(g.getFontRenderContext(), s));
            g.drawString(s, x, y);
            return;
        }
        // a character the font lacks (Roboto has no arrows): that character from DejaVu Sans, as
        // the head unit's own font fallback would draw it, instead of a box
        java.text.AttributedString as = new java.text.AttributedString(s);
        as.addAttribute(java.awt.font.TextAttribute.FONT, f);
        java.awt.Font fb = new java.awt.Font("DejaVu Sans", f.getStyle(), 1).deriveFont(f.getSize2D());
        for (int i = 0; i < s.length(); i++)
            if (!f.canDisplay(s.charAt(i))) as.addAttribute(java.awt.font.TextAttribute.FONT, fb, i, i + 1);
        java.awt.font.TextLayout tl = new java.awt.font.TextLayout(as.getIterator(), g.getFontRenderContext());
        float w = tl.getAdvance();
        if (p.align == Paint.Align.CENTER) x -= w / 2; else if (p.align == Paint.Align.RIGHT) x -= w;
        Audit.text(this, s, x, y, p, f.createGlyphVector(g.getFontRenderContext(), s));
        tl.draw(g, x, y);
    }
}
