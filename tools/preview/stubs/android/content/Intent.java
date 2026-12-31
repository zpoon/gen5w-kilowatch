package android.content;
public class Intent {
    public static final String ACTION_SCREEN_ON = "android.intent.action.SCREEN_ON", ACTION_SCREEN_OFF = "android.intent.action.SCREEN_OFF";
    public static final String ACTION_MAIN = "android.intent.action.MAIN", CATEGORY_LAUNCHER = "android.intent.category.LAUNCHER";
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000, FLAG_ACTIVITY_CLEAR_TOP = 0x4000000, FLAG_ACTIVITY_SINGLE_TOP = 0x20000000;
    public Intent addCategory(String c) { return this; } public Intent addFlags(int f) { return this; }
    public Intent setClassName(Context c, String n) { return this; }
    public Intent() { } public Intent(Context c, Class<?> k) { } public Intent(String a) { } public Intent(Intent i) { }
    public Intent setPackage(String p) { return this; } public Intent setComponent(ComponentName n) { return this; }
    public Intent setClass(Context c, Class<?> k) { return this; }
    public String getAction() { return null; }
    public boolean hasExtra(String k) { return false; }
    public boolean getBooleanExtra(String k, boolean d) { return d; }
    public byte[] getByteArrayExtra(String k) { return null; }
    public int getIntExtra(String k, int d) { return d; }
    public Intent putExtra(String k, String v) { return this; }
    public Intent putExtra(String k, boolean v) { return this; }
    public Intent putExtra(String k, int v) { return this; }
}
