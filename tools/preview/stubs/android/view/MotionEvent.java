package android.view;
public class MotionEvent {
    public static final int ACTION_UP = 1;
    final float x, y;
    public MotionEvent(float x, float y) { this.x = x; this.y = y; }
    public int getAction() { return ACTION_UP; }
    public float getX() { return x; }
    public float getY() { return y; }
}
