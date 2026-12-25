package android.view;
public class View {
    public static final int LAYER_TYPE_NONE = 0, LAYER_TYPE_SOFTWARE = 1;
    private final android.content.Context ctx;
    public int width = 1920, height = 720;
    public View(android.content.Context c) { ctx = c; }
    public android.content.Context getContext() { return ctx; }
    public void setLayerType(int t, Object p) { }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public void invalidate() { }
    public void postInvalidate() { }
    public void postInvalidateDelayed(long d) { }
    public Runnable posted;   // the last one posted, for the preview to run
    public boolean postDelayed(Runnable r, long d) { posted = r; return true; }
    public boolean removeCallbacks(Runnable r) { if (posted == r) posted = null; return true; }
    public boolean performClick() { return true; }
    public void playSoundEffect(int id) { }
    protected void onDraw(android.graphics.Canvas c) { }
    public boolean onTouchEvent(MotionEvent e) { return true; }
    public void draw(android.graphics.Canvas c) { onDraw(c); }
}
