package com.nemesis.kilowatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import com.nemesis.kilowatch.core.Snapshot;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * power.log: what the head unit's power did, for problem reports. Service start (a reboot shows as
 * a small uptime), the screen going off and on, and each gap in the readings (time asleep, from
 * the difference between elapsed time and awake time). It only writes these down: nothing here
 * keeps the head unit awake or wakes it. No position or car identity in it.
 */
final class Awake {
    private static long lastTick, lastEl, lastUpAwake;

    private Awake() {}

    /** service start: whether the head unit rebooted shows in the uptime */
    static void started(Context c) {
        log(c, "service start, up " + mins(SystemClock.elapsedRealtime()) + " (awake " + mins(SystemClock.uptimeMillis()) + ")");
    }

    /** every reading: notes gaps */
    static synchronized void tick(Context c, Snapshot s) {
        long now = System.currentTimeMillis(), up = SystemClock.uptimeMillis(), el = SystemClock.elapsedRealtime();
        if (lastTick > 0 && now - lastTick > 20_000) {
            long asleep = (el - lastEl) - (up - lastUpAwake);
            log(c, "gap " + mins(now - lastTick) + " (asleep " + mins(Math.max(0, asleep)) + "), then " + describe(s));
        }
        lastTick = now; lastEl = el; lastUpAwake = up;
    }

    static void screen(Context c, boolean screenOn) {
        log(c, "screen " + (screenOn ? "on" : "off"));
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
