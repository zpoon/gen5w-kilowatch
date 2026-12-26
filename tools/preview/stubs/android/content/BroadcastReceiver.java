package android.content;
public abstract class BroadcastReceiver {
    public abstract void onReceive(Context c, Intent i);
    public static class PendingResult { public void finish() { } public void setResult(int code, String data, android.os.Bundle extras) { } }
    public final boolean isOrderedBroadcast() { return false; }
    public final PendingResult goAsync() { return new PendingResult(); }
}
