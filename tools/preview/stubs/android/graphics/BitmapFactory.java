package android.graphics;
public class BitmapFactory {
    public static Bitmap decodeStream(java.io.InputStream in) {
        try { return new Bitmap(javax.imageio.ImageIO.read(in)); } catch (java.io.IOException e) { return null; }
    }
}
