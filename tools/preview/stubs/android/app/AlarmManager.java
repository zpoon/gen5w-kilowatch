package android.app;
public class AlarmManager {
    public static final int RTC_WAKEUP = 0;
    public void setExact(int t, long at, PendingIntent p) { }
    public void setRepeating(int t, long at, long every, PendingIntent p) { } public void cancel(PendingIntent p) { }
}
