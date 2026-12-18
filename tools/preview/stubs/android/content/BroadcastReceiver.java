package android.content;
public abstract class BroadcastReceiver {
    public abstract void onReceive(Context c, Intent i);
    public static class PendingResult { public void finish() { } }
    public final PendingResult goAsync() { return new PendingResult(); }
}
