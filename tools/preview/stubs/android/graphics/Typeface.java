package android.graphics;

public class Typeface {
    public static final int NORMAL = 0;
    public static final Typeface DEFAULT = new Typeface("Roboto", java.awt.Font.PLAIN);
    final String family;
    final int weight;
    Typeface(String f, int w) { family = f; weight = w; }
    public static Typeface create(String name, int style) {
        if (name.endsWith("-light")) return new Typeface("Roboto Light", java.awt.Font.PLAIN);
        if (name.endsWith("-medium")) return new Typeface("Roboto Medium", java.awt.Font.PLAIN);
        return DEFAULT;
    }
}
