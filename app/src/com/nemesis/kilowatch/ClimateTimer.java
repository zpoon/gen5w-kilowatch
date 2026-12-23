package com.nemesis.kilowatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.PowerManager;

import com.nemesis.kilowatch.core.ClimatePlan;
import com.nemesis.kilowatch.core.ClimateRun;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Signals;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.Arrays;
import java.util.TimeZone;

/**
 * Timed climate (Settings > Timed climate, off by default): starts the cabin climate at a set
 * time with the car parked, plugged in or not, from the car alone: no phone, no connection.
 * core/ClimatePlan decides when, core/ClimateRun runs it; here are the calls to the car, each
 * reviewed in notes/vehicle-commands.md ("Timed climate") and made only through {@link #call}:
 *
 * - climate: the telematics CAN service's requestImmediatelyAirCon, what the car's own
 *   telematics app sends for the phone app's remote start, which needs no cable;
 * - before that, waking the body bus: requestPreCranking(true), which that app sends before the
 *   IG3 request when it refreshes the car's status, and the car's service before a remote lock,
 *   lights or heating. It starts nothing: starting is requestStartEngine, never called here;
 * - the car's network with the car off: that app's IG3 request (its IG3Checker), on and off;
 * - keeping the head unit powered for a run the owner starts by hand: requestPwrKeepStart/Stop(3).
 *
 * Waking the head unit for a start, and keeping it on for it, is Nightshift's
 * (github.com/zpoon/gen5w-nightshift, which our NEMESIS package needs): the head unit has one
 * wake timer, and Nightshift shares it between packages. We leave it one job, the next start,
 * in files/nightshift; at that time it calls {@link Alarm}, and we tell it when we're done. It
 * decides whether a wake is allowed (12 V level, wakes a day), so a timed start waits for its call.
 *
 * Only with "Let Kilowatch change charge settings" on. A run is noted (climateOwned) before
 * anything is sent, so if the head unit goes down in the middle, the next start of the service
 * stops climate and lets the car's network go.
 */
final class ClimateTimer {
    private ClimateTimer() { }

    static final String ACTION = "com.nemesis.kilowatch.CLIMATE";
    private static final String PLAN = "climatePlan", OWNED = "climateOwned", BYHAND = "climateByHand", SAID = "climateSaid";
    private static final int KEEP_MODE = 3;       // the update app's "scheduled download" keep-power mode
    static final String JOB = "climate";          // files/nightshift/climate.job, and climate.done

    static volatile boolean busy;                 // a run is on, from its first step to its last
    static volatile long until;                   // climate runs until then; 0 while it starts or stops
    private static volatile boolean stop;
    private static volatile boolean called;       // Nightshift's job is running: it waits for "done"
    private static boolean recovered;
    private static PowerManager.WakeLock hold;

    // ------------------------------------------------------------ the plan

    static ClimatePlan plan(Context c) { return ClimatePlan.decode(prefs(c).getString(PLAN, null)); }

    private static void save(Context c, ClimatePlan p) { prefs(c).edit().putString(PLAN, p.encode()).commit(); }

    /** the owner changed it on the screen */
    static synchronized void set(Context c, ClimatePlan p) {
        p.changed(System.currentTimeMillis());
        save(c, p);   // the next reading leaves Nightshift the new time
    }

    /** the owner's "Go on" after a pause */
    static void resume(Context c) { set(c, plan(c)); }

    /** how the last run ended, with its time; "" none */
    static String said(Context c) { return prefs(c).getString(SAID, ""); }

    // ------------------------------------------------------------ with every reading (Monitor)

    static synchronized void step(final Context c, Snapshot s) {
        final long now = System.currentTimeMillis();
        TimeZone tz = TimeZone.getDefault();
        if (!recovered) {
            recovered = true;
            logBoot(c);
            if (prefs(c).getBoolean(OWNED, false) && !busy) { recover(c); return; }
        }
        ClimatePlan p = plan(c);
        if (s.carOn && p.idleRuns > 0 && !busy) { p.idleRuns = 0; save(c, p); }   // driven: the count starts again
        if (busy) return;   // its job stays as it is until the run is over
        if (!p.on || !CarWriter.allowed(c)) { job(c, 0); return; }
        if (!Sessions.clockSet(now)) return;

        long missed = p.missed(now, tz);
        if (missed > 0) {
            p.finished(missed, false, tz);
            save(c, p);
            if (!s.carOn) say(c, "Missed " + Format.clock(missed) + ": the head unit wasn't woken, or its 12 V battery was low.");
        }
        final long due = p.due(now, tz);
        if (due > 0) {
            if (s.carOn) {   // being driven at that time: nothing to do
                p.finished(due, false, tz);
                save(c, p);
                say(c, "Skipped: the car was already on.");
            } else {
                if (called) start(c, p, due);
                else job(c, due);   // its call is a moment away, or it won't come (12 V low)
                return;
            }
        }
        job(c, p.next(now, tz));
    }

    // ------------------------------------------------------------ Nightshift

    /** for the screen; the HMG-API mod can't require it as the NEMESIS package does */
    static boolean nightshift() { return new java.io.File(NIGHTSHIFT).exists(); }
    static String NIGHTSHIFT = "/data/nemesis/apps/nightshift/NEMESIS.data";   // the preview has its own

    private static String wrote;   // the job as last written, "" none

    /**
     * The next start as Nightshift's job; 0: none. Its limit on days without the car doesn't
     * count (unused=yes): Timed climate has its own pause, which the owner sets. Written before
     * "done", which ends the call this start came from: the head unit may go off right after.
     */
    private static void job(Context c, long next) {
        String t = next <= 0 ? "" : "once=" + next / 1000 + "\nbroadcast=" + c.getPackageName() + "/.ClimateTimer$Alarm\nmax=40\nlate="
            + ClimatePlan.LATE / 60000 + "\nunused=yes\n";
        java.io.File dir = new java.io.File(c.getFilesDir(), "nightshift");
        Monitor.FileStore f = new Monitor.FileStore(dir);
        if (wrote == null) { wrote = f.read(JOB + ".job"); if (wrote == null) wrote = ""; }
        if (!t.equals(wrote)) {
            dir.mkdirs();
            if (t.isEmpty()) f.delete(JOB + ".job"); else f.write(JOB + ".job", t);
            String now = f.read(JOB + ".job");
            if (!t.equals(now == null ? "" : now)) { Awake.log(c, "timed climate: couldn't leave Nightshift the next start"); return; }
            wrote = t;
            Awake.log(c, t.isEmpty() ? "timed climate: no next start" : "timed climate: next start " + Format.clock(next) + ", left to Nightshift");
        }
        if (called) { called = false; f.write(JOB + ".done", ""); release(); }
    }

    /** Nightshift's call at a start's time; the start itself comes with the next reading, checks included */
    public static final class Alarm extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            Awake.log(c, "timed climate: called by Nightshift");
            called = true;
            hold(c);
            c.startService(new Intent(c, Monitor.class));
        }
    }

    /** awake with the screen off for a run (40 min at most) */
    private static synchronized void hold(Context c) {
        if (hold == null) {
            hold = ((PowerManager) c.getApplicationContext().getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kilowatch:climate");
            hold.setReferenceCounted(false);
        }
        if (hold.isHeld()) return;
        hold.acquire(40 * 60000L);
    }

    private static synchronized void release() {
        if (hold != null && hold.isHeld()) hold.release();
    }

    private static void keep(Context c, boolean on) {
        try {
            call(service("POWER_SERVICE", "com.hkmc.power.IMicomPowerService"), "com.hkmc.power.IMicomPowerService",
                on ? "requestPwrKeepStart" : "requestPwrKeepStop", new Class<?>[] { int.class }, KEEP_MODE);
        } catch (Throwable t) {
            Awake.log(c, "timed climate: keep power " + (on ? "on" : "off") + ": " + HevSource.root(t));
        }
    }

    // ------------------------------------------------------------ a run

    /** "Start now" on the screen: the same run, without waiting for the time */
    static synchronized void startNow(Context c) {
        if (busy) return;
        if (!CarWriter.allowed(c)) { say(c, "Not started: changing settings is switched off."); return; }
        start(c, plan(c), 0);
    }

    static void stopNow() { stop = true; }

    private static void start(Context ctx, final ClimatePlan p, final long due) {
        final Context c = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        busy = true; stop = false; until = 0;
        hold(c);
        // before anything is sent: a restart in the middle must not start it a second time
        SharedPreferences.Editor e = prefs(c).edit().putBoolean(OWNED, true).putBoolean(BYHAND, due == 0);
        if (due > 0) { p.finished(due, true, TimeZone.getDefault()); e.putString(PLAN, p.encode()); }
        e.commit();
        final int temp = p.temp, run = p.run;
        final boolean defrost = p.defrost;
        new Thread(new Runnable() {
            public void run() {
                CarWriter.log(c, "timed climate: start (" + (due > 0 ? "at its time" : "owner") + "), temperature " + temp + ", defrost " + defrost + ", " + run + " min");
                String text;
                try {
                    text = ClimateRun.run(new Real(c, due == 0), new ClimateRun.Control() {
                        public boolean stopped() { return stop || !CarWriter.allowed(c); }
                        public void running(long t) { until = t; }
                    }, temp, defrost, run).text;
                } catch (Throwable t) {
                    text = "Climate: " + HevSource.root(t);
                }
                finish(c, text);
            }
        }, "kilowatch-climate").start();
    }

    /** the head unit went down during a run: climate off, the car's network let go */
    private static void recover(final Context c) {
        busy = true;
        if (!prefs(c).getBoolean(BYHAND, false)) called = true;   // if Nightshift still waits for it: "done" once it's put back
        new Thread(new Runnable() {
            public void run() {
                CarWriter.log(c, "timed climate: putting back a run the head unit went down in");
                String left;
                try {
                    Real car = new Real(c, prefs(c).getBoolean(BYHAND, false));
                    boolean on = car.ready() == 1;   // the driver's by now: only our request is cleared
                    left = ClimateRun.close(car, true, on);
                } catch (Throwable t) { left = HevSource.root(t); }
                finish(c, "Climate was cut short: the head unit went off." + (left == null ? "" : " " + left));
            }
        }, "kilowatch-climate").start();
    }

    private static void finish(Context c, String text) {
        prefs(c).edit().putBoolean(OWNED, false).commit();
        say(c, text);
        until = 0;
        synchronized (ClimateTimer.class) { busy = false; if (!called) release(); }
    }

    private static void say(Context c, String text) {
        CarWriter.log(c, "timed climate: " + text);
        prefs(c).edit().putString(SAID, System.currentTimeMillis() + "|" + text).apply();
    }

    // ------------------------------------------------------------ the car

    /** the calls ClimateRun asks for; names and order as the car's telematics app makes them */
    private static final class Real implements ClimateRun.Car {
        private static final String CAN = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService", EV = "com.hkmc.hev.IHEVService",
            BCM = "com.hkmc.bcm.IBCMService";
        private final Context c;
        private final Object can, ev;
        private final boolean byHand;

        Real(Context c, boolean byHand) throws Exception {
            this.c = c; this.byHand = byHand;
            can = as(CAN, "tm_hscan_service");
            ev = service("HEV_SERVICE", EV);
        }

        private Object can(String name) throws Exception { return Class.forName(CAN).getMethod(name).invoke(can); }

        private void set(Object on, String itf, String name, Class<?>[] t, Object... v) throws Exception {
            CarWriter.log(c, name + Arrays.toString(v).replace('[', '(').replace(']', ')'));
            call(on, itf, name, t, v);
        }

        /** at its time Nightshift keeps it on, maybe for others' jobs too: ours to ask, and take back, only by hand */
        public void keepPower(boolean on) { if (byHand) keep(c, on); }

        /** only ever true, as the telematics app sends it; it never sends false */
        public void wakeBus() throws Exception {
            Object bcm = service("BCM_SERVICE", BCM);
            log("body bus supported: " + Class.forName(BCM).getMethod("isSupportMMCAN").invoke(bcm));   // false: the service drops the request
            set(bcm, BCM, "requestPreCranking", new Class<?>[] { boolean.class }, true);
        }

        public void network(boolean on) throws Exception {
            if (on) {
                set(can, CAN, "sendIG3RlyMode", new Class<?>[] { byte.class }, (byte) 3);
                set(can, CAN, "requestTMUIG3DrvState", new Class<?>[] { int.class }, 1);
                set(ev, EV, "reqEVIG3Change", new Class<?>[] { boolean.class }, true);
                return;
            }
            Exception first = null;   // each on its own: one failing must not leave the others on
            try { set(ev, EV, "reqEVIG3Change", new Class<?>[] { boolean.class }, false); } catch (Exception e) { first = e; }
            sleep(1000);
            try { set(can, CAN, "sendIG3RlyMode", new Class<?>[] { byte.class }, (byte) 0); } catch (Exception e) { if (first == null) first = e; }
            try { set(can, CAN, "requestTMUIG3DrvState", new Class<?>[] { int.class }, 0); } catch (Exception e) { if (first == null) first = e; }
            if (first != null) throw first;
        }

        private String network;   // as last logged

        public boolean networkOn() throws Exception {
            boolean on = (Boolean) Class.forName(EV).getMethod("getLastIGN3Status").invoke(ev);
            String now;
            try { now = "network " + (on ? "on" : "off") + ", relay mode " + can("getIG3RlyMode"); } catch (Exception e) { now = "network " + (on ? "on" : "off"); }
            if (!now.equals(network)) { network = now; log(now); }
            return on;
        }

        public int ready() throws Exception {
            Snapshot s = read();
            if (s == null || s.raw.get("EV_RDY") == null) return -1;
            return s.carOn || (Integer) can("getEvRdy") == 1 ? 1 : 0;
        }

        public boolean park() throws Exception {
            int g = (Integer) can("getGearPosition");
            if (g != 0) CarWriter.log(c, "timed climate: gear " + g + ", Park signal " + ChargePort.park());
            return g == 0;   // the telematics app's own check
        }

        public boolean fault() throws Exception { return (Integer) can("getCfBmsFlt") == 1; }

        public float soc() { Snapshot s = read(); return s == null ? Float.NaN : s.soc; }

        public int blower() throws Exception { return (Integer) can("getAirConOnOffStatus"); }

        private static final String AIR = "requestImmediatelyAirCon";
        private static final Class<?>[] AIR_T = { int.class, int.class, int.class, boolean.class };

        public void start(int temp, boolean defrost) throws Exception { set(can, CAN, AIR, AIR_T, 1, 0, temp, defrost); }
        public void stop() throws Exception { set(can, CAN, AIR, AIR_T, 1, 1, 0, false); }
        public void stopEnd() throws Exception { set(can, CAN, AIR, AIR_T, 0, 1, 0, false); }

        public void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }
        public long now() { return System.currentTimeMillis(); }
        public void log(String line) { CarWriter.log(c, "timed climate: " + line); }

        private Snapshot read() {
            HevSource h = new HevSource();
            return h.connect() ? Decoder.decode(h, System.currentTimeMillis()) : null;
        }
    }

    /** the only way out to the car from here: a reviewed name or nothing */
    private static void call(Object on, String itf, String name, Class<?>[] types, Object... args) throws Exception {
        if (!Arrays.asList(Signals.SETTERS).contains(name)) throw new SecurityException(name + " is not a reviewed setter");
        Class.forName(itf).getMethod(name, types).invoke(on, args);
    }

    private static Object service(String field, String itf) throws Exception {
        return as(itf, (String) Class.forName("com.hkmc.Service").getField(field).get(null));
    }

    private static Object as(String itf, String name) throws Exception {
        Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
        if (b == null) throw new IllegalStateException(name + " isn't running");
        return Class.forName(itf + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    /** why the head unit last started, in power.log (notes: "What wakes the head unit"): 1 normal, 5 SMS, 8 charging, 18 the timer */
    private static void logBoot(Context c) {
        try {
            Object sys = service("SYSTEM_SERVICE", "com.hkmc.micom.ISystemService");
            Awake.log(c, "start reason " + Class.forName("com.hkmc.micom.ISystemService").getMethod("getMicomBootMode").invoke(sys));
        } catch (Throwable ignored) { }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }
}
