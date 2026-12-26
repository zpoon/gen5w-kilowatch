package android.graphics;

import java.awt.*;
import java.awt.image.BufferedImage;

public class Paint {
    public static final int ANTI_ALIAS_FLAG = 1, DITHER_FLAG = 4, FILTER_BITMAP_FLAG = 2;
    float narrow = 1;
    public void setTextScaleX(float k) { narrow = k; }
    public enum Style { FILL, STROKE }
    public enum Align { LEFT, CENTER, RIGHT }
    public enum Cap { BUTT, ROUND, SQUARE }
    public enum Join { MITER, ROUND, BEVEL }
    Style style = Style.FILL;
    Align align = Align.LEFT;
    int color = 0xFF000000;
    float size = 12, stroke = 0;
    Typeface tf = Typeface.DEFAULT;
    Shader shader;
    Cap cap = Cap.BUTT;
    private static final Graphics2D M = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
    static { M.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON); }   // as Canvas draws it

    public Paint() { }
    public Paint(int flags) { }
    public void setStyle(Style s) { style = s; }
    public void setColor(int c) { color = c; alpha = c >>> 24; }
    int alpha = 255;
    /** as Android: the colour's alpha, and how much of a shader shows */
    public void setAlpha(int a) { alpha = a & 0xFF; color = (color & 0x00FFFFFF) | (alpha << 24); }
    public void setTextSize(float s) { size = s; }
    public void setTypeface(Typeface t) { tf = t; }
    public void setTextAlign(Align a) { align = a; }
    public void setStrokeWidth(float w) { stroke = w; }
    public void setStrokeCap(Cap c) { cap = c; }
    public void setStrokeJoin(Join j) { }   // drawn round-joined (see apply)
    public Shader setShader(Shader s) { shader = s; return s; }
    public void setShadowLayer(float r, float dx, float dy, int c) { }
    public void clearShadowLayer() { }
    boolean smooth = true;
    public void setAntiAlias(boolean on) { smooth = on; }
    public void setFilterBitmap(boolean f) { }
    Font font() { Font f = new Font(tf.family, tf.weight, 1).deriveFont(size); return narrow == 1 ? f : f.deriveFont(java.awt.geom.AffineTransform.getScaleInstance(narrow, 1)); }
    public float measureText(String s) { M.setFont(font()); return (float) M.getFontMetrics().getStringBounds(s, M).getWidth(); }

    void apply(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, smooth ? RenderingHints.VALUE_ANTIALIAS_ON : RenderingHints.VALUE_ANTIALIAS_OFF);
        g.setPaint(shader != null ? shader.paint() : new java.awt.Color(color, true));
        g.setComposite(shader != null && alpha < 255 ? AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha / 255f) : AlphaComposite.SrcOver);
        g.setStroke(new BasicStroke(Math.max(stroke, 1f), cap == Cap.ROUND ? BasicStroke.CAP_ROUND : BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
    }
}
