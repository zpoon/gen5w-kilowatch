package com.nemesis.kilowatch;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.SystemClock;

import com.nemesis.kilowatch.core.Snapshot;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Test: keeping the readings coming while the car charges with the head unit off
 * ("Stay awake while charging", Remote page, off by default).
 *
 * With the switch on:
 * - while the car is charging, a partial wake lock (screen off, processor on) keeps the
 *   head unit from suspending; released when charging stops or the cable comes out, and
 *   after {@link #CAP_MS} at most;
 * - while it's plugged in, a wake-up alarm every {@link #ALARM_MS} brings a suspended head
 *   unit back for {@link #WAKE_MS}, enough for a reading (catches a scheduled charge starting,
 *   and a car that forces the head unit to sleep anyway).
 *
 * Always, switch on or off, power.log records what happened: service start (a reboot shows
 * as a small uptime), the screen going off and on, each gap in the readings (time asleep,
 * from the difference between elapsed time and awake time), wake lock on/off and each alarm.
 * No position or car identity in it.
 */
final class Awake {
    static final long CAP_MS = 14 * 3600_000L;
    static final long ALARM_MS = 5 * 60_000L;
    static final long WAKE_MS = 30_000L;
    static final String ACTION = "com.nemesis.kilowatch.WAKE";

    private static PowerManager.WakeLock hold;
    private static long holdSince;
    private static boolean alarmSet;
    private static long lastTick, lastEl, lastUpAwake;
    private static String lastWhy = "";

    private Awake() {}

    static boolean on(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("awakeCharging", false);
    }

    static void set(Context c, boolean v) {
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("awakeCharging", v).apply();
        log(c, "stay awake while charging " + (v ? "on" : "off"));
        if (!v) { release(c, "switched off"); cancelAlarm(c); }
    }

    /** service start: whether the head unit rebooted shows in the uptime */
    static void started(Context c) {
        log(c, "service start, up " + mins(SystemClock.elapsedRealtime()) + " (awake " + mins(SystemClock.uptimeMillis()) + ")"
            + (on(c) ? ", stay awake on" : ""));
    }

    /** every reading: notes gaps, then holds or lets go */
    static synchronized void tick(Context c, Snapshot s) {
        long now = System.currentTimeMillis(), up = SystemClock.uptimeMillis(), el = SystemClock.elapsedRealtime();
        if (lastTick > 0 && now - lastTick > 20_000) {
            long asleep = (el - lastEl) - (up - lastUpAwake);
            log(c, "gap " + mins(now - lastTick) + " (asleep " + mins(Math.max(0, asleep)) + "), then " + describe(s));
        }
        lastTick = now; lastEl = el; lastUpAwake = up;

        if (!on(c)) { release(c, "switch off"); cancelAlarm(c); return; }
        if (s.charging && (hold == null || !hold.isHeld()) && !"cap".equals(lastWhy)) acquire(c, s);
        else if (hold != null && hold.isHeld()) {
            if (!s.charging) release(c, s.plugged ? "charging stopped (" + s.state + ")" : "unplugged");
            else if (now - holdSince > CAP_MS) { release(c, "14 h cap"); lastWhy = "cap"; }
        }
        if (!s.charging && !"cap".equals(lastWhy)) lastWhy = "";
        if (s.plugged) setAlarm(c); else { cancelAlarm(c); lastWhy = ""; }
    }


    static void screen(Context c, boolean screenOn) {
        log(c, "screen " + (screenOn ? "on" : "off"));
    }

    private static void acquire(Context c, Snapshot s) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        if (hold == null) { hold = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kilowatch:charging"); hold.setReferenceCounted(false); }
        hold.acquire(CAP_MS);
        holdSince = System.currentTimeMillis();
        lastWhy = "held";
        log(c, "wake lock on: " + describe(s));
    }

    private static void release(Context c, String why) {
        if (hold != null && hold.isHeld()) {
            hold.release();
            log(c, "wake lock off: " + why + " after " + mins(System.currentTimeMillis() - holdSince));
        }
    }

    private static PendingIntent alarmIntent(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(ACTION).setClass(c, Alarm.class), PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void setAlarm(Context c) {
        if (alarmSet) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.setRepeating(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + ALARM_MS, ALARM_MS, alarmIntent(c));
        alarmSet = true;
        log(c, "wake-up alarm every " + (ALARM_MS / 60_000) + " min");
    }

    private static void cancelAlarm(Context c) {
        if (!alarmSet) return;
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(alarmIntent(c));
        alarmSet = false;
        log(c, "wake-up alarm off");
    }

    /** the alarm: keeps the processor up long enough for the service to take a reading */
    public static final class Alarm extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock w = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kilowatch:alarm");
            w.acquire(WAKE_MS);
            log(c, "alarm, up " + mins(SystemClock.elapsedRealtime()) + " (awake " + mins(SystemClock.uptimeMillis()) + ")");
            c.startService(new Intent(c, Monitor.class));
        }
    }

    /** the screen going off and on */
    public static final class Screen extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            screen(c, Intent.ACTION_SCREEN_ON.equals(i.getAction()));
        }
    }

    private static String describe(Snapshot s) {
        if (s == null) return "no reading";
        String soc = Float.isNaN(s.soc) ? "?" : String.valueOf(Math.round(s.soc));
        String kw = Float.isNaN(s.powerKw) ? "?" : String.format(Locale.US, "%.1f", s.powerKw);
        return s.state + ", " + soc + "%, " + kw + " kW";
    }

    private static String mins(long ms) {
        long m = ms / 60_000;
        return m >= 60 ? (m / 60) + " h " + (m % 60) + " min" : m + " min " + (ms / 1000 % 60) + " s";
    }

    static void log(Context c, String line) {
        File f = new File(c.getFilesDir(), "power.log");
        if (f.length() > 500_000) f.renameTo(new File(c.getFilesDir(), "power.1.log"));
        String t = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        new Monitor.FileStore(c.getFilesDir()).append("power.log", t + " " + line);
    }
}
