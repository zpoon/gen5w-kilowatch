package android.graphics;
public class BitmapFactory {
    public static class Options { public boolean inScaled, inJustDecodeBounds; public int inSampleSize, outWidth; }
    public static Bitmap decodeStream(java.io.InputStream in, Rect r, Options o) { return decodeStream(in); }
    public static Bitmap decodeStream(java.io.InputStream in) {
        try { return new Bitmap(javax.imageio.ImageIO.read(in)); } catch (java.io.IOException e) { return null; }
    }
}
