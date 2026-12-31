package android.provider;
public class Settings {
    public static class System { public static int getInt(android.content.ContentResolver r, String k, int d) { return d; } }
    public static class Global { public static int getInt(android.content.ContentResolver r, String k, int d) { return 1; } }
}
