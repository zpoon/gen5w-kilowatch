package com.nemesis.kilowatch;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Geofence;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Snapshot;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Runs while the head unit is on: reads the car every few seconds (once a second while
 * the screen is open), keeps the latest snapshot for the screens, logs charging sessions
 * and, for calibrating the readings, every change in the raw signals (signals.csv,
 * 2 MB, then rotated). Also runs remote viewing and Home Assistant when they're on.
 * Never sends anything to the car itself: only CarWriter does (the Plan screen, places on
 * arrival, full charges).
 */
public final class Monitor extends Service {
    static volatile Snapshot latest;
    static volatile Sessions.Session awaySession;
    static volatile String status = "starting";
    static volatile boolean fast;           // the screen is open
    // position, for places only: kept in memory, never logged, exported or sent anywhere
    static volatile double lat = Double.NaN, lon = Double.NaN;
    static volatile float accuracy = Float.NaN;
    static volatile long fixTime;
    static volatile String place = "";      // the saved place the car is at, if any
    static volatile android.content.Context app;   // the application, for status readers without one
    static volatile String notice;          // what an automatic send did, for the Charging page
    static volatile long noticeTime;
    static com.nemesis.kilowatch.core.Power power = new com.nemesis.kilowatch.core.Power();   // for the Energy page
    static com.nemesis.kilowatch.core.PackMeasure pack;   // the battery's size by the owner's drives, for Settings > Rates and battery
    static com.nemesis.kilowatch.core.Ride ride = new com.nemesis.kilowatch.core.Ride();      // and the drive under way there
    static volatile com.nemesis.kilowatch.core.Drives drives;
    private Geofence fence;
    static Sessions sessions;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final HevSource car = new HevSource();
    private final com.nemesis.kilowatch.core.RawLog raw = new com.nemesis.kilowatch.core.RawLog();
    private boolean first = true;

    public static final class Boot extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            c.startService(new Intent(c, Monitor.class));
        }
    }

    private static int savedHealth;   // the battery health kept in the settings, for when the car is off

    static Sessions sessions(Context c) {
        if (sessions == null) sessions = new Sessions(new FileStore(c.getFilesDir()));
        SharedPreferences p = c.getSharedPreferences("settings", MODE_PRIVATE);
        com.nemesis.kilowatch.core.PackSize.own = p.getFloat("packOwn", Float.NaN);
        if (com.nemesis.kilowatch.core.PackSize.health == 0) com.nemesis.kilowatch.core.PackSize.health = savedHealth = p.getInt("packHealth", 0);
        sessions.homeRate = Plans.homeRate(c);
        sessions.publicRate = p.getFloat("publicRate", 0.48f);
        sessions.place = p.getString("lastPlan", "");
        return sessions;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        app = getApplicationContext();
        com.nemesis.kilowatch.core.CarKind.product = PrecondControl.product();   // before the first reading
        sessions(this);
        Remote.apply(this);
        HomeAssistant.apply(this);
        Cloud.apply(this);
        startLocation();
        Awake.started(this);
        new Thread(new Runnable() { public void run() { StarKey.keep(app); } }, "kilowatch-star-keep").start();
        IntentFilter sf = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        sf.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screen, sf);
        h.post(tick);
        speedThread = new android.os.HandlerThread("kilowatch-speed");
        speedThread.start();
        speedHandler = new Handler(speedThread.getLooper());
        speedHandler.post(speed);
    }

    private android.os.HandlerThread speedThread;
    private Handler speedHandler;

    /**
     * The speed once a second while the car is on, for how a drive was driven (core/Style). It's only added up: never
     * among the raw signals, logged or shown, and not read while the drive log is off.
     */
    private final Runnable speed = new Runnable() {
        @Override
        public void run() {
            Snapshot s = latest;
            com.nemesis.kilowatch.core.Drives d = drives;
            boolean on = s != null && s.carOn && d != null && d.keep;
            if (on) {
                Integer v = null;
                try { v = ChargePort.speed(); } catch (Throwable ignored) { }
                d.speed(android.os.SystemClock.elapsedRealtime(), v == null ? -1 : v);
            }
            speedHandler.postDelayed(this, on ? 1000 : 5000);
        }
    };

    private final Awake.Screen screen = new Awake.Screen();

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
        int soh = com.nemesis.kilowatch.core.PackSize.health;
        if (soh != savedHealth) {
            savedHealth = soh;
            getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("packHealth", soh).apply();
        }
        // the session log comes first: nothing before it may stop it
        try { whereForSessions(s); } catch (RuntimeException e) { status = "places: " + HevSource.root(e); }
        boolean clock = Sessions.clockSet(s.time);   // not yet right after a restart, sometimes
        if (first && clock && !Float.isNaN(s.soc)) {
            first = false;
            Sessions.Session left = sessions.recover();   // left open when the head unit went off: goes on if it's the same charge
            if (left != null && !left.where.isEmpty()) for (ChargePlan p : Plans.all(this)) if (p.name.equals(left.where)) { sessions.resumePrices(p); break; }
            int n = sessions.dropFromZero();
            if (n > 0) CarWriter.log(this, "history: " + n + " charge from 0% taken out (the car was asleep and read 0)");
        }
        calm = quiet.step(s.carOn, s.raw.get("MICOM_GEAR_P"), android.os.SystemClock.elapsedRealtime());
        sayLater();
        if (byItself && fast && Integer.valueOf(0).equals(s.raw.get("MICOM_GEAR_P"))) { byItself = false; Runnable b = back; if (b != null) b.run(); }
        if (clock) wakes(s);   // before the return below: a head unit woken in a sleeping car reads nothing
        if (s.asleep) {   // no readings: nothing is logged, compared or sent to the car on zeros
            Awake.tick(this, s);
            status = "car asleep";
            logRaw(s);
            return;
        }
        if (!odoChecked) fixOdometer(s);   // before anything new is logged
        if (Float.isNaN(s.powerKw)) {   // DC, and AC on a car that doesn't say: estimated from how fast the level rises
            float cap = Float.isNaN(s.capacityKwh) ? com.nemesis.kilowatch.core.Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
            s.powerKw = s.fast ? dcRate.kw(s, cap) : acRate.kw(s, cap);
            s.powerEstimated = !Float.isNaN(s.powerKw);
        } else {
            dcRate.kw(s, 0); acRate.kw(s, 0);   // both forget
        }
        Sessions.Session a = null;
        if (clock) {
            sessions.place = Plans.inUse(this, s);
            sessions.update(s);
            a = sessions.missed();   // charged while the head unit was off or asleep
            if (a != null) awaySession = a;
        }
        Snapshot previous = latest;
        if (pack == null) pack = new com.nemesis.kilowatch.core.PackMeasure(new FileStore(getFilesDir()));
        pack.update(s);
        latest = s;
        power.add(s);
        Awake.tick(this, s);
        BatteryInfo.maybeAsk(fast, s.charging);   // battery temperature for the next sample
        PrecondControl.step(this, s);
        FullChargeControl.step(this, s);   // before places, so a place sent now keeps a full charge's 100 %
        CarWriter.releaseLeft(this);
        if (CarWriter.goesOn(this, s)) StarKey.say(this, com.nemesis.kilowatch.core.Say.INFO, "Kilowatch: Charging started again after the stop.", 1);
        resumeAfterStop(s);
        chargeEnded(s);
        if (clock) coldCharge(s);
        keepConditioning(s);
        geofence(previous, s);
        if (clock) {   // after the place is known
            try { ChargeCost.step(this, s, a, fixAge() < 120000, lat, lon, accuracy, Plans.all(this)); }
            catch (RuntimeException e) { CarWriter.log(this, "charge cost: " + HevSource.root(e)); }
            if (drives == null) drives = new com.nemesis.kilowatch.core.Drives(new FileStore(getFilesDir()));
            drives.keep = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("driveLog", true);
            drives.update(s, place, com.nemesis.kilowatch.core.Drives.rate(sessions.history(),
                Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh));
            ride.update(s, com.nemesis.kilowatch.core.Energy.kwh(s.soc, Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh));   // the losses are in now
        }
        SmartCharge.step(this, s);   // after the place's own settings
        try { ShareProvider.changed(this); } catch (RuntimeException ignored) { }   // an extra: never at the readings' cost
        status = "ok";
        logRaw(s);
    }

    /**
     * "Open at Home" (the first place only) and "Open on plug-in" (both off by default), with the head unit's screen on; once when
     * both come on the same reading. A plug already in at a start doesn't count, and one not read is no plug-out.
     */
    private void autoOpen(SharedPreferences p, Snapshot last, Snapshot s, boolean parked) {
        if (fast) return;
        boolean pluggedIn = last != null && last.raw.get("STD_CHA") != null && !last.plugged && s.plugged
            && s.time >= last.time && s.time - last.time <= 60000;
        boolean arrival = parked && fence.at == 0 && p.getBoolean("openAtHome", false);
        if (!arrival && !(pluggedIn && p.getBoolean("openOnPlug", false))) return;
        try {
            if (!screenOn(this)) return;
            if (arrival) StarKey.openOnArrival(this);
            else StarKey.open(this, true);
        } catch (Throwable t) { CarWriter.log(this, "automatic open: " + HevSource.root(t)); }
    }

    static boolean screenOn(Context c) { return ((android.os.PowerManager) c.getSystemService(POWER_SERVICE)).isScreenOn(); }

    // ------------------------------------------------------------ places by position

    private final LocationListener where = new LocationListener() {
        public void onLocationChanged(Location l) {
            lat = l.getLatitude(); lon = l.getLongitude();
            accuracy = l.hasAccuracy() ? l.getAccuracy() : 50f;
            fixTime = System.currentTimeMillis();
            gps = "ok";
        }
        public void onStatusChanged(String p, int st, Bundle b) { }
        public void onProviderEnabled(String p) { gps = "waiting for a position"; }
        public void onProviderDisabled(String p) { gps = "the head unit's GPS is off"; }
    };

    /** what the GPS is doing, for the places editor and Settings > Help */
    static volatile String gps = "starting";

    /**
     * Updates every 10 s, also while standing still (a minimum distance would stop them once
     * parked, and a parked car is when a spot is saved), and the head unit's last known
     * position to start from, so there is one before the car moves.
     */
    private void startLocation() {
        try {
            LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 10000, 0, where);
            gps = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? "waiting for a position" : "the head unit's GPS is off";
            lastKnown(lm);
        } catch (Throwable t) {
            gps = "no GPS: " + HevSource.root(t);
            status = gps;
        }
    }

    /** the head unit's last known GPS position, if it's newer than ours (by its age since boot) */
    private void lastKnown(LocationManager lm) {
        Location l = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
        if (l == null) return;
        long ageMs = (android.os.SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1000000L;
        if (ageMs < 0 || ageMs > 24 * 3600000L) return;
        long at = System.currentTimeMillis() - ageMs;
        if (at <= fixTime) return;
        lat = l.getLatitude(); lon = l.getLongitude();
        accuracy = l.hasAccuracy() ? l.getAccuracy() : 50f;
        fixTime = at;
    }

    /** how old the position is, in ms (Long.MAX_VALUE: none yet) */
    static long fixAge() {
        return fixTime == 0 ? Long.MAX_VALUE : Math.max(0, System.currentTimeMillis() - fixTime);
    }

    private int fenceList = -1;

    /** the saved place the car is at, and its cost, for the session being logged */
    private void whereForSessions(Snapshot s) {
        ChargePlan[] places = Plans.all(this);
        int at = fence(getSharedPreferences("settings", MODE_PRIVATE), s, places).at;
        boolean ok = at >= 0 && at < places.length - 1;
        sessions.where = ok ? places[at].name : "";
        sessions.whereRate = ok ? places[at].rate : Float.NaN;
        sessions.whereTou = ok && places[at].tou.on ? places[at].tou : null;
        sessions.whereWinter = ok && places[at].winter.on ? places[at].winter : null;
    }

    /** the geofence as of this reading: made if needed, and out of a place the car has driven away from */
    private Geofence fence(SharedPreferences p, Snapshot s, ChargePlan[] places) {
        if (fenceList != Plans.listVersion) { fence = null; fenceList = Plans.listVersion; }   // a place added or deleted
        if (fence == null) {
            fence = new Geofence(p.getInt("fenceAt", -1), s.plugged);
            fence.atKm = p.getFloat("fenceKm", Float.NaN);
        }
        if (fence.at >= places.length) fence.at = -1;
        if (!s.asleep) fence.odometer(s.odoKm, places);
        return fence;
    }

    private void geofence(Snapshot previous, final Snapshot s) {
        final SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        final ChargePlan[] places = Plans.all(this);
        fence(p, s, places);
        if (fixAge() > 15000) {
            try { lastKnown((LocationManager) getSystemService(LOCATION_SERVICE)); } catch (Throwable ignored) { }
        }
        long age = fixAge();
        boolean fresh = age < 120000;
        final int k = fence.update(fresh ? lat : Double.NaN, fresh ? lon : Double.NaN, accuracy, s.plugged, places);
        if (fence.at != p.getInt("fenceAt", -1) || Float.compare(fence.atKm, p.getFloat("fenceKm", Float.NaN)) != 0)
            p.edit().putInt("fenceAt", fence.at).putFloat("fenceKm", fence.atKm).apply();
        place = fence.at >= 0 ? places[fence.at].name : "";
        autoOpen(p, previous, s, fence.parkedOnArrival(k, places, s.time, s.raw.get("MICOM_GEAR_P"), age, accuracy));
        if (k < 0) return;
        plugReminder(p, s, places[k].name, k == places.length - 1);
        final ChargePlan want = FullChargeControl.keep(this, places[k]);
        final String here = k == places.length - 1 ? "Away from your places" : "At " + want.name;
        if (!CarWriter.allowed(this) || SmartCharge.offPending(this)) {
            notice(here + ": not sent (changing settings is off)");
            return;
        }
        final Changes ch = Changes.between(ChargePlan.fromCar(s), want);
        if (ch.none()) {
            Plans.chosen(this, want.name);
            notice(here + " \u00b7 nothing to change");
            return;
        }
        final Context ctx = this;
        new Thread(new Runnable() {
            public void run() {
                CarWriter.log(ctx, "geofence: " + here + ", sending " + want.name);
                List<String> r = CarWriter.send(ctx, new HevSource(), ch);
                Plans.chosen(ctx, want.name);
                // short when the car took all of it (the details are in commands.log), else what it said
                notice(took(r) ? here + " · settings sent" : here + ": " + (r.isEmpty() ? "nothing came back" : join(r)));
            }
        }, "kilowatch-geofence").start();
    }

    /** Settings > Keys and pop-ups: on arriving at a saved place below the chosen level, unplugged (core/PlugReminder) */
    private void plugReminder(SharedPreferences p, Snapshot s, String name, boolean anywhereElse) {
        if (!p.getBoolean("plugReminder", false)) return;
        String msg = com.nemesis.kilowatch.core.PlugReminder.message(name, anywhereElse, s.soc, s.plugged,
            p.getInt("plugBelow", com.nemesis.kilowatch.core.PlugReminder.DEFAULT_BELOW));
        if (msg == null) return;
        CarWriter.log(this, "plug-in reminder: " + msg);
        // a toast lasts about 3.5 s; three in a row keep it up about 10 s, long enough to see while parking
        StarKey.say(this, com.nemesis.kilowatch.core.Say.NOTICE, "Kilowatch: " + msg, 3);
    }

    /** how often the parked car is woken (core/Wakes); null: not yet, or the owner doesn't want to hear about it */
    static com.nemesis.kilowatch.core.Wakes wakes;

    private void wakes(Snapshot s) {
        SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        if (!p.getBoolean("wakeWarn", true)) { wakes = null; return; }
        if (wakes == null) wakes = new com.nemesis.kilowatch.core.Wakes(p.getString("wakes", ""));
        boolean was = wakes.open;
        boolean tell = wakes.step(s.time, s.carOn, s.asleep ? Float.NaN : s.soc);
        if (wakes.open && !was) CarWriter.log(this, "the head unit was woken " + wakes.count + " times in 24 hours while parked");
        saveWakes(this);
        if (tell) later.put("wakes", "Kilowatch: Something keeps waking your car while it's parked. Open Kilowatch to see more.");
    }

    private final com.nemesis.kilowatch.core.Calm quiet = new com.nemesis.kilowatch.core.Calm();
    private boolean calm;
    /** messages that wait until nobody is setting off or backing out (core/Calm), by what they're about */
    private final Map<String, String> later = new java.util.LinkedHashMap<String, String>();

    private void sayLater() {
        if (!calm || later.isEmpty()) return;
        for (String m : later.values()) StarKey.say(this, com.nemesis.kilowatch.core.Say.NOTICE, m, 2);
        later.clear();
    }

    /** Kilowatch came up by itself and nobody has touched it: driving off, what was there before comes back */
    static volatile boolean byItself;
    /** set by the screen while it's in front */
    static volatile Runnable back;
    /** since when it's in front (time since the head unit started), and the page on it */
    static volatile long frontAt;
    static volatile int page;

    static void saveWakes(Context c) {
        String v = wakes == null ? null : wakes.save();
        if (v != null) c.getSharedPreferences("settings", MODE_PRIVATE).edit().putString("wakes", v).apply();
    }

    /** the battery conditioning setting, watched (core/KeepConditioning); null: not yet, or changes are off */
    static com.nemesis.kilowatch.core.KeepConditioning keep;

    /** found off with nobody there to turn it off: back on (Settings > Changing settings), or the owner is asked, in Park */
    private void keepConditioning(Snapshot s) {
        final SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        if (!CarWriter.allowed(this)) { keep = null; return; }
        if (SmartCharge.offPending(this)) return;   // changes are going off: nothing new goes out
        boolean on = p.getBoolean("keepConditioning", false);
        if (keep == null) keep = new com.nemesis.kilowatch.core.KeepConditioning(p.getBoolean("keepWanted", on));
        ChargePlan now = ChargePlan.fromCar(s), want = new ChargePlan();
        int what = keep.step(now.conditioning, s.carOn, s.carOn || screenOn(this), s.park, on, android.os.SystemClock.elapsedRealtime());
        saveKeep(this);
        if (now.conditioning == 1) later.remove("conditioning");
        if (what == com.nemesis.kilowatch.core.KeepConditioning.ASK) {
            later.remove("conditioning");
            CarWriter.log(this, "battery conditioning went off with nobody at the screen: asking");
            try { if (!fast && screenOn(this)) StarKey.open(this, true); } catch (Throwable t) { CarWriter.log(this, "asking about conditioning: " + HevSource.root(t)); }
        } else if (what == com.nemesis.kilowatch.core.KeepConditioning.TELL)
            later.put("conditioning", "Kilowatch: The Battery Conditioning setting was turned off. You can turn it back on when you park.");
        if (what != com.nemesis.kilowatch.core.KeepConditioning.SEND) return;
        want.conditioning = 1;
        final Changes ch = Changes.between(now, want);
        final Context ctx = this;
        new Thread(new Runnable() {
            public void run() {
                CarWriter.log(ctx, "battery conditioning went off with nobody at the screen: turning it back on");
                List<String> r = CarWriter.send(ctx, new HevSource(), ch);
                if (r.contains("Battery Conditioning setting on")) StarKey.say(ctx, com.nemesis.kilowatch.core.Say.DONE, "Kilowatch: The Battery Conditioning setting was off. It's back on.", 1);
            }
        }, "kilowatch-conditioning").start();
    }

    static void saveKeep(Context c) {
        SharedPreferences p = c.getSharedPreferences("settings", MODE_PRIVATE);
        if (keep != null && (!p.contains("keepWanted") || keep.wanted != p.getBoolean("keepWanted", false))) p.edit().putBoolean("keepWanted", keep.wanted).apply();
    }

    /** the switch: turned on, it's asking for it, also if it's off at the moment */
    static void keepSwitch(Context c, boolean on) {
        c.getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("keepConditioning", on).apply();
        if (on && keep != null) { keep.wanted = true; saveKeep(c); }
    }

    /** every line of CarWriter.send's read-back says the car took it */
    static boolean took(List<String> r) {
        for (String x : r) if (!x.matches("(Charge limits|Charging current|Off-peak hours|Departures) set.*|Battery Conditioning setting (on|off).*")) return false;
        return !r.isEmpty();
    }

    private static String join(List<String> r) {
        StringBuilder b = new StringBuilder();
        for (String x : r) if (!took(java.util.Collections.singletonList(x))) b.append(b.length() > 0 ? ". " : "").append(x);
        return b.toString();
    }

    /** for the screen to show as a pop-up (StarKey.say): { kind, text } */
    static volatile Object[] said;

    static void notice(String text) {
        notice = text;
        noticeTime = System.currentTimeMillis();
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        if (speedThread != null) speedThread.quit();
        try { unregisterReceiver(screen); } catch (Throwable ignored) { }
        try { ((LocationManager) getSystemService(LOCATION_SERVICE)).removeUpdates(where); } catch (Throwable ignored) { }
        if (sessions != null) sessions.close();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    private void logRaw(Snapshot s) {
        Map<String, String> now = new java.util.LinkedHashMap<String, String>();
        for (Map.Entry<String, Integer> e : s.raw.entrySet()) now.put(e.getKey(), String.valueOf(e.getValue()));
        // groups as name=a:b:c, so the charge settings' raw values can be checked too
        for (Map.Entry<String, int[]> e : s.groups.entrySet()) {
            StringBuilder b = new StringBuilder();
            int[] v = e.getValue();
            for (int i = 0; i < v.length; i++) b.append(i > 0 ? ":" : "").append(v[i]);
            now.put(e.getKey(), b.toString());
        }
        File f = new File(getFilesDir(), "signals.csv");
        boolean newFile = f.length() > 2_000_000 && f.renameTo(new File(getFilesDir(), "signals.1.csv")) || f.length() == 0;
        String line = raw.line(s.time, String.valueOf(s.state), now, newFile);
        if (line != null) new FileStore(getFilesDir()).append("signals.csv", line);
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
                // The head unit loses power without warning. A whole file is written beside the old
                // one and swapped in; the session log and the open session go right to storage.
                File f = new File(dir, name), to = append ? f : new File(dir, name + ".new");
                if (append && halfLine(f)) text = "\n" + text;
                FileOutputStream o = new FileOutputStream(to, append);
                try {
                    o.write(text.getBytes("UTF-8"));
                    if (name.equals(Sessions.LOG) || name.equals(Sessions.OPEN) || name.equals(com.nemesis.kilowatch.core.Drives.LOG)) o.getFD().sync();
                } finally { o.close(); }
                if (!append && !to.renameTo(f)) to.delete();
            } catch (IOException ignored) { }
        }

        /** a cut-off last line must not swallow the next one */
        private static boolean halfLine(File f) throws IOException {
            if (f.length() == 0) return false;
            java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r");
            try { r.seek(f.length() - 1); return r.read() != '\n'; } finally { r.close(); }
        }
    }

    private long unpluggedSince;
    private long resumeAt = -1;   // when they were last sent; -1: not yet since it was unplugged

    /**
     * A stop lowered the limit of the charger in use; once the car is unplugged, the limits go
     * back as they were, so the next charge isn't held at the lowered limit. Also when it was
     * unplugged while the head unit was off (no plug-out seen). Only on 20 s of readings that
     * say unplugged, with the plug signal read: just after a start the readings aren't all in
     * yet, and a missing one reads as unplugged, which would end a stop the owner still wants.
     * Again a minute later until the car shows them; only with "allow changes" still on (CarWriter.resume checks it).
     */
    private void resumeAfterStop(Snapshot s) {
        if (s.plugged) { unpluggedSince = 0; resumeAt = -1; return; }
        if (s.raw.get("STD_CHA") == null || !(s.soc > 0)) { unpluggedSince = 0; return; }
        if (unpluggedSince == 0) unpluggedSince = s.time;
        if (s.time - unpluggedSince < 20000 || !CarWriter.stopped(this)) return;
        if (resumeAt >= 0 && (!CarWriter.allowed(this) || Math.abs(s.time - resumeAt) < 60000)) return;   // again only if the car didn't take them
        resumeAt = s.time;
        final Context ctx = this;
        new Thread(new Runnable() {
            public void run() { CarWriter.resume(ctx, "unplugging after a stop", true); }
        }, "kilowatch-resume-unplug").start();
    }

    private final com.nemesis.kilowatch.core.ChargeEnd chargeEnd = new com.nemesis.kilowatch.core.ChargeEnd();

    /** a fast charge begun on a cold battery (core/ColdCharge) */
    private final com.nemesis.kilowatch.core.ColdCharge cold = new com.nemesis.kilowatch.core.ColdCharge();

    private void coldCharge(Snapshot s) {
        SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        if (PrecondControl.state.phase != com.nemesis.kilowatch.core.Precondition.Phase.OFF) cold.tried(s.time);
        String msg = cold.step(s, p.getLong("coldSaid", 0), Format.temp(s, s.battTempC));
        if (msg == null) return;
        p.edit().putLong("coldSaid", s.time).apply();
        CarWriter.log(this, "fast charging began on a cold battery (" + s.battTempC + " \u00b0C)");
        StarKey.say(this, com.nemesis.kilowatch.core.Say.INFO, "Kilowatch: " + msg, 3);
    }

    /**
     * The car's own pop-up (over any screen) when a charge ends while still plugged in:
     * complete, or stopped short of the limit. Not after a stop asked for from Kilowatch, which
     * says so itself; off with Settings > Keys and pop-ups.
     */
    private void chargeEnded(Snapshot s) {
        String msg = chargeEnd.step(s);
        if (msg == null) return;
        boolean stopped = CarWriter.stopped(this);
        try { StarKey.chargeEnded(this, chargeEnd, stopped); CcncOffer.ended(this, chargeEnd, stopped); } catch (RuntimeException ignored) { }   // an extra: never at the readings' cost
        if (stopped) return;
        if (!getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("chargeEndPopup", true)) return;
        notice(msg);
        // a toast lasts about 3.5 s; sent twice in a row it stays up about 7 s
        StarKey.say(this, chargeEnd.complete ? com.nemesis.kilowatch.core.Say.DONE : com.nemesis.kilowatch.core.Say.NOTICE, "Kilowatch: " + msg, 2);
    }
    /**
     * Once: sessions logged on a car showing miles before 2026-12-18 kept the odometer 1.609×
     * too high (it was read as miles; it's km, Decoder.odometer). Corrected here, after which
     * every reading is km. A car showing km had it right.
     */
    private boolean odoChecked;

    private void fixOdometer(Snapshot s) {
        SharedPreferences p = getSharedPreferences("settings", MODE_PRIVATE);
        if (p.getBoolean("odoKm", false)) { odoChecked = true; return; }
        if (s.raw.get("TRIP_UNIT") == null || Float.isNaN(s.soc)) return;   // the car's unit not read yet: next time
        odoChecked = true;
        if (s.miles) {
            int n = sessions.scaleOdometer(1 / 1.609344f);
            CarWriter.log(this, "odometer: " + n + " logged readings corrected (were read as miles; the car gives km)");
        }
        p.edit().putBoolean("odoKm", true).apply();
    }
    private final com.nemesis.kilowatch.core.AcRate acRate = new com.nemesis.kilowatch.core.AcRate();
    private final com.nemesis.kilowatch.core.DcRate dcRate = new com.nemesis.kilowatch.core.DcRate();
}
