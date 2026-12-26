package android.graphics;
public class Bitmap implements android.os.Parcelable {
    public enum Config { ARGB_8888 }
    final java.awt.image.BufferedImage img;
    public Bitmap(java.awt.image.BufferedImage i) { img = i; }
    public static Bitmap createBitmap(int w, int h, Config c) { return new Bitmap(new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)); }
    public static final int DENSITY_NONE = 0;
    public void setDensity(int d) { }
    public int getWidth() { return img.getWidth(); }
    public int getHeight() { return img.getHeight(); }
}
