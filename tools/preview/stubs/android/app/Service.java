package android.app;
public abstract class Service extends android.content.Context {
    public static final int START_STICKY = 1;
    public void onCreate() { }
    public void onDestroy() { }
    public int onStartCommand(android.content.Intent i, int f, int id) { return 0; }
    public abstract android.os.IBinder onBind(android.content.Intent i);
}
