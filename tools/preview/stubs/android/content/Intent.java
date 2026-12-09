package android.content;
public class Intent {
    public static final String ACTION_SCREEN_ON = "android.intent.action.SCREEN_ON", ACTION_SCREEN_OFF = "android.intent.action.SCREEN_OFF";
    public Intent() { } public Intent(Context c, Class<?> k) { } public Intent(String a) { }
    public Intent setClass(Context c, Class<?> k) { return this; }
    public String getAction() { return null; }
}
