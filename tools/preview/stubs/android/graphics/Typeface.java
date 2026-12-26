package android.graphics;

public class Typeface {
    public static final int NORMAL = 0;
    public static final Typeface DEFAULT = new Typeface("Roboto", java.awt.Font.PLAIN);
    final String family;
    final int weight;
    Typeface(String f, int w) { family = f; weight = w; }
    public static Typeface createFromAsset(android.content.res.AssetManager a, String name) {
        try {
            java.awt.Font f = java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, a.open(name));
            java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(f);
            return new Typeface(f.getFontName(), java.awt.Font.PLAIN);
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    public static Typeface createFromFile(java.io.File f) { throw new RuntimeException("not here"); }
    /** a stand-in for a font of another shape */
    public static Typeface of(String family) { return new Typeface(family, java.awt.Font.PLAIN); }
    public static Typeface create(String name, int style) {
        if (name.endsWith("-light")) return new Typeface("Roboto Light", java.awt.Font.PLAIN);
        if (name.endsWith("-medium")) return new Typeface("Roboto Medium", java.awt.Font.PLAIN);
        return DEFAULT;
    }
}
