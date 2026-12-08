package com.nemesis.kilowatch;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Snapshot;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Map;

/**
 * Runs while the head unit is on: reads the car every few seconds (once a second while
 * the screen is open), keeps the latest snapshot for the screens, logs charging sessions
 * and, for calibrating the readings, every change in the raw signals (signals.csv,
 * 2 MB, then rotated). Also runs remote viewing and Home Assistant when they're on.
 * Never sends anything to the car itself: only CarWriter does, from the Plan screen.
 */
public final class Monitor extends Service {
    static volatile Snapshot latest;
    static volatile Sessions.Session awaySession;
    static volatile String status = "starting";
    static volatile boolean fast;           // the screen is open
    static Sessions sessions;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final HevSource car = new HevSource();
    private String lastRaw = "";
    private boolean first = true;

    public static final class Boot extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            c.startService(new Intent(c, Monitor.class));
        }
    }

    static Sessions sessions(Context c) {
        if (sessions == null) sessions = new Sessions(new FileStore(c.getFilesDir()));
        SharedPreferences p = c.getSharedPreferences("settings", MODE_PRIVATE);
        sessions.homeRate = p.getFloat("homeRate", 0.17f);
        sessions.publicRate = p.getFloat("publicRate", 0.48f);
        sessions.place = p.getString("lastPlan", "");
        return sessions;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sessions(this);
        Remote.apply(this);
        HomeAssistant.apply(this);
        h.post(tick);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        return START_STICKY;
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                sample();
            } catch (Throwable t) {
                status = "error: " + HevSource.root(t);
            }
            h.postDelayed(this, fast ? 1000 : 5000);
        }
    };

    private void sample() {
        if (!car.connect()) { status = car.error; return; }
        Snapshot s = Decoder.decode(car, System.currentTimeMillis());
        if (first && !Float.isNaN(s.soc)) {
            first = false;
            Sessions.Session a = sessions.away(s);
            if (a != null) awaySession = a;
        }
        sessions.update(s);
        latest = s;
        status = "ok";
        logRaw(s);
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        if (sessions != null) sessions.close();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    private void logRaw(Snapshot s) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, Integer> e : s.raw.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()).append(' ');
        // groups as name=a:b:c, so the charge settings' raw values can be checked too
        for (Map.Entry<String, int[]> e : s.groups.entrySet()) {
            b.append(e.getKey()).append('=');
            int[] v = e.getValue();
            for (int i = 0; i < v.length; i++) b.append(i > 0 ? ":" : "").append(v[i]);
            b.append(' ');
        }
        String now = b.toString();
        if (now.equals(lastRaw)) return;
        lastRaw = now;
        File f = new File(getFilesDir(), "signals.csv");
        if (f.length() > 2_000_000) f.renameTo(new File(getFilesDir(), "signals.1.csv"));
        new FileStore(getFilesDir()).append("signals.csv", s.time + "," + s.state + "," + now.trim());
    }

    /** files in the app's own data folder */
    static final class FileStore implements Sessions.Store {
        private final File dir;

        FileStore(File dir) { this.dir = dir; }

        @Override
        public String read(String name) {
            File f = new File(dir, name);
            if (!f.exists()) return null;
            try {
                FileInputStream in = new FileInputStream(f);
                try {
                    byte[] b = new byte[(int) f.length()];
                    int n = 0;
                    while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
                    return new String(b, 0, n, "UTF-8");
                } finally { in.close(); }
            } catch (IOException e) {
                return null;
            }
        }

        @Override
        public void write(String name, String text) {
            save(name, text, false);
        }

        @Override
        public void append(String name, String line) {
            save(name, line + "\n", true);
        }

        @Override
        public void delete(String name) {
            new File(dir, name).delete();
        }

        private void save(String name, String text, boolean append) {
            try {
                FileOutputStream o = new FileOutputStream(new File(dir, name), append);
                try { o.write(text.getBytes("UTF-8")); } finally { o.close(); }
            } catch (IOException ignored) { }
        }
    }
}
