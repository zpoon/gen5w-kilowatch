package android.content;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

public class Context {
    public static final int MODE_PRIVATE = 0;
    private static final Map<String, SharedPreferences> PREFS = new HashMap<String, SharedPreferences>();
    public static File files = new File(System.getProperty("java.io.tmpdir"), "kilowatch-preview");
    public SharedPreferences getSharedPreferences(String name, int mode) {
        SharedPreferences p = PREFS.get(name);
        if (p == null) PREFS.put(name, p = new SharedPreferences());
        return p;
    }
    public ContentResolver getContentResolver() { return new ContentResolver(); }
    public File getCacheDir() { return getFilesDir(); }
    public Context createPackageContext(String p, int f) { return this; }
    public File getFilesDir() { files.mkdirs(); return files; }
    public Context getApplicationContext() { return this; }
    public void startService(Intent i) { }
    public void startActivity(Intent i) { }
    public void sendBroadcast(Intent i) { }
    public static final String LOCATION_SERVICE = "location", POWER_SERVICE = "power", ALARM_SERVICE = "alarm";
    public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) { return null; }
    public void unregisterReceiver(BroadcastReceiver r) { }
    public Object getSystemService(String n) { return new android.location.LocationManager(); }
    public static android.content.pm.PackageManager packages;   // a test's
    public android.content.pm.PackageManager getPackageManager() { return packages; }
    public android.content.res.AssetManager getAssets() { return new android.content.res.AssetManager(); }
    public String getPackageName() { return "com.nemesis.kilowatch"; }
}
