package android.view;
public class MotionEvent {
    public static final int ACTION_DOWN = 0, ACTION_UP = 1, ACTION_MOVE = 2, ACTION_CANCEL = 3;
    final float x, y;
    final int action;
    public MotionEvent(float x, float y) { this(x, y, ACTION_UP); }
    public MotionEvent(float x, float y, int a) { this.x = x; this.y = y; action = a; }
    public int getAction() { return action; }
    public float getX() { return x; }
    public float getY() { return y; }
}
