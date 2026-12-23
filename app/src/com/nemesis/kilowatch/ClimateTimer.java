package com.nemesis.kilowatch;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.IBinder;
import android.os.PowerManager;

import com.nemesis.kilowatch.core.ClimatePlan;
import com.nemesis.kilowatch.core.ClimateRun;
import com.nemesis.kilowatch.core.ClimateTest;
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
 *   lights or heating. It starts nothing: starting is requestStartEngine, never called here.
 *   Then requestVehicleStatusReq(1), that app's next step, which only asks for the car's status;
 *   While the car sleeps the service drops the first of those, so the same message goes out
 *   directly ({@link Real#wakeDirect}: those exact bytes, nothing else; owner's OK, 2026-12-22);
 * - the car's network with the car off: that app's IG3 request (its IG3Checker), on and off;
 * - waking the head unit: setDownloadReservationWithMinute, the power controller's timer the
 *   car's update app sets on switch-off for a scheduled download (hours and minutes from now,
 *   up to 15 h). There is one such timer; the wake reason it gives (18) starts a download only
 *   if the update app has one scheduled. It is the only one of the three that can work once the
 *   head unit is off: it is then unpowered, and every wake is a cold boot (notes). The Android
 *   alarm and the NEMESIS package's root service (svc/climate-wake.sh) only help while it is
 *   still up after switching off;
 * - staying awake for it: requestPwrKeepStart/Stop(3), as the update app does on that wake.
 *
 * Only with "Let Kilowatch change charge settings" on. A run is noted (climateOwned) before
 * anything is sent, so if the head unit goes down in the middle, the next start of the service
 * stops climate and lets the car's network go.
 */
final class ClimateTimer {
    private ClimateTimer() { }

    static final String ACTION = "com.nemesis.kilowatch.CLIMATE";
    private static final String PLAN = "climatePlan", OWNED = "climateOwned", ARMED = "climateArmed", SAID = "climateSaid";
    private static final int KEEP_MODE = 3;       // the update app's "scheduled download" keep-power mode
    private static final long REARM_MS = 60000L;   // the timer seems to run from the power cut, not from when it was set: keep it fresh

    private static final int BATTERY = 15, TIMER = 18;   // start reasons: the 12 V check, our timer

    static volatile boolean busy;                 // a run is on, from its first step to its last
    static volatile long until;                   // climate runs until then; 0 while it starts or stops
    private static volatile boolean stop;
    private static long armedAt, armedFor, lastTick;
    private static boolean wasOn, recovered;
    private static int reason = -1;               // why the head unit started (logBoot)
    private static PowerManager.WakeLock hold;

    // ------------------------------------------------------------ the plan

    static ClimatePlan plan(Context c) { return ClimatePlan.decode(prefs(c).getString(PLAN, null)); }

    private static void save(Context c, ClimatePlan p) { prefs(c).edit().putString(PLAN, p.encode()).commit(); }

    /** the owner changed it on the screen */
    static synchronized void set(Context c, ClimatePlan p) {
        p.changed(System.currentTimeMillis());
        save(c, p);
        armedAt = 0;   // the next reading sets the wake again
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
        logPower(c);
        if (testing(c) != ClimateTest.OFF) { if (!busy) test(c, s, now); return; }   // the plan waits until it's over
        ClimatePlan p = plan(c);
        if (s.carOn && p.idleRuns > 0 && !busy) { p.idleRuns = 0; save(c, p); }   // driven: the count starts again
        boolean gap = lastTick > 0 && now - lastTick > 60000;    // it slept
        lastTick = now;
        if (busy) return;
        if (!p.on || !CarWriter.allowed(c)) { disarm(c); release(); wasOn = s.carOn; return; }
        if (!Sessions.clockSet(now)) return;
        long up = android.os.SystemClock.elapsedRealtime(), soonest = p.next(now, tz);
        // the car woke itself for its 12 V check, with its network on for 20 s: a start in the next 10 min
        // goes now, while it's there (notes, "Fourth run")
        if (reason == BATTERY && !s.carOn && up < 120000 && soonest > now && soonest - now <= 600000L) { start(c, p, soonest); return; }

        long missed = p.missed(now, tz);
        if (missed > 0) {
            p.finished(missed, false, tz);
            save(c, p);
            if (!s.carOn) say(c, "Missed: the head unit wasn't awake at " + Format.clock(missed) + ".");
            if (!p.on) return;   // nothing left on
        }
        final long due = p.due(now, tz);
        if (due > 0) {
            if (s.carOn) {   // being driven at that time: nothing to do
                p.finished(due, false, tz);
                save(c, p);
                say(c, "Skipped: the car was already on.");
            } else start(c, p, due);
            return;
        }
        // woken for it by the timer: right away, a few minutes early. When the car itself asked for its
        // network on a parked car (and got it) it was 16 s after the start; ours at the set time, 3 min
        // after it, never came on (notes, "Third run")
        if (reason == TIMER && !s.carOn && up < 120000 && p.soon(now, tz)) { start(c, p, p.next(now, tz)); return; }
        if (p.soon(now, tz)) hold(c); else release();
        // the wake is set as the car goes off, after every sleep, when the plan changes, and
        // every minute in between, so whatever it counts from, it's at most about a minute late
        long next = p.next(now, tz);
        if (next == 0) { disarm(c); wasOn = s.carOn; return; }   // paused
        if (!s.carOn && !goingDown() && (wasOn || gap || armedAt == 0 || next != armedFor || now - armedAt > REARM_MS)) arm(c, p, now, tz, next);
        wasOn = s.carOn;
    }

    // ------------------------------------------------------------ waking up for it

    private static void arm(final Context c, ClimatePlan p, long now, TimeZone tz, long next) {
        armedAt = now;
        boolean news = next != armedFor;
        armedFor = next;
        final int m = p.wakeIn(now, tz);
        if (m <= 0) return;   // none, or so close that it's awake for it
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.setExact(AlarmManager.RTC_WAKEUP, now + m * 60000L, alarm(c));
        file(c, now + m * 60000L);
        String err = null;
        try {
            prefs(c).edit().putBoolean(ARMED, true).commit();
            call(service("SYSTEM_SERVICE", "com.hkmc.micom.ISystemService"), "com.hkmc.micom.ISystemService", "setDownloadReservationWithMinute",
                new Class<?>[] { boolean.class, int.class, int.class }, true, m / 60, m % 60);
        } catch (Throwable t) {
            err = HevSource.root(t);
        }
        if (news || err != null) Awake.log(c, "timed climate " + Format.clock(next) + ": wake in " + m / 60 + " h " + m % 60 + " min" + (err == null ? "" : ", not set: " + err));
    }

    /** takes our wake back, only if one of ours was set: the timer is shared with the update app */
    private static void disarm(Context c) {
        if (!prefs(c).getBoolean(ARMED, false)) return;
        prefs(c).edit().putBoolean(ARMED, false).commit();
        armedAt = armedFor = 0;
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(alarm(c));
        file(c, 0);
        try {
            call(service("SYSTEM_SERVICE", "com.hkmc.micom.ISystemService"), "com.hkmc.micom.ISystemService", "setDownloadReservationWithMinute",
                new Class<?>[] { boolean.class, int.class, int.class }, false, 0, 0);
            Awake.log(c, "timed climate: wake taken back");
        } catch (Throwable t) {
            Awake.log(c, "timed climate: wake not taken back: " + HevSource.root(t));
        }
    }

    /** the wake time for the package's root service (svc/climate-wake.sh), in seconds; 0: none */
    private static void file(Context c, long at) {
        Monitor.FileStore f = new Monitor.FileStore(c.getFilesDir());
        if (at > 0) f.write("climate-wake", String.valueOf(at / 1000)); else f.delete("climate-wake");
    }

    private static PendingIntent alarm(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(ACTION).setClass(c, Alarm.class), PendingIntent.FLAG_UPDATE_CURRENT);
    }

    public static final class Alarm extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            hold(c);
            Awake.log(c, "timed climate: wake-up alarm");
            c.startService(new Intent(c, Monitor.class));
        }
    }

    /** awake with the screen off, for the minutes before a start and the run (40 min at most) */
    private static synchronized void hold(Context c) {
        if (hold == null) {
            hold = ((PowerManager) c.getApplicationContext().getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kilowatch:climate");
            hold.setReferenceCounted(false);
        }
        if (hold.isHeld()) return;
        hold.acquire(40 * 60000L);
        keep(c, true);
    }

    private static synchronized void release() {
        if (hold == null || !hold.isHeld()) return;
        hold.release();
        if (Monitor.app != null) keep(Monitor.app, false);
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
        SharedPreferences.Editor e = prefs(c).edit().putBoolean(OWNED, true);
        if (due > 0) { p.finished(due, true, TimeZone.getDefault()); e.putString(PLAN, p.encode()); }
        e.commit();
        final int temp = p.temp, run = p.run;
        final boolean defrost = p.defrost;
        new Thread(new Runnable() {
            public void run() {
                CarWriter.log(c, "timed climate: start (" + (due == 0 ? "owner" : due > System.currentTimeMillis() ? "early, start reason " + reason : "at its time") + "), temperature " + temp + ", defrost " + defrost + ", " + run + " min");
                String text;
                try {
                    text = ClimateRun.run(new Real(c), new ClimateRun.Control() {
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

    // ------------------------------------------------------------ the quick test (core/ClimateTest; temporary)

    private static final String TEST = "climateTest", TEST_AT = "climateTestAt", TEST_SAID = "climateTestSaid";
    private static long testOff;       // when the car was first seen off, in time since the start
    private static boolean tried;      // a try was made since the head unit started: its start is used up

    static int testing(Context c) { return prefs(c).getInt(TEST, ClimateTest.OFF); }

    static synchronized void testStart(Context c) {
        if (busy || !CarWriter.allowed(c)) return;
        testOff = 0;
        prefs(c).edit().putInt(TEST, ClimateTest.WAITING).putLong(TEST_AT, System.currentTimeMillis()).remove(TEST_SAID).commit();
        CarWriter.log(c, "timed climate: quick test set, waiting for the car to be switched off");
    }

    /** also while a try is on: that one is stopped and put back */
    static synchronized void testCancel(Context c) { stop = true; testEnd(c, "cancelled."); }

    private static void testEnd(Context c, String why) {
        String so = prefs(c).getString(TEST_SAID, "");
        prefs(c).edit().putInt(TEST, ClimateTest.OFF).commit();
        disarm(c);
        armedAt = armedFor = 0;   // the plan sets its own wake again
        if (!busy) release();
        say(c, "Quick test " + why + (so.length() == 0 ? "" : " " + so));
    }

    private static void test(final Context c, Snapshot s, long now) {
        long up = android.os.SystemClock.elapsedRealtime();
        if (!CarWriter.allowed(c)) { testEnd(c, "ended: changing settings was switched off."); return; }
        if (s.carOn) testOff = 0; else if (testOff == 0) testOff = up;
        final int step = testing(c);
        long since = Sessions.clockSet(now) ? now - prefs(c).getLong(TEST_AT, now) : -1;
        boolean fresh = !tried && up < ClimateTest.BOOT && (reason == TIMER || reason == BATTERY);
        switch (ClimateTest.next(step, s.carOn ? -1 : up - testOff, since, fresh)) {
            case NEXT:   // switched off: the tries come after our timer
                prefs(c).edit().putInt(TEST, ClimateTest.TIMER).commit();
                CarWriter.log(c, "timed climate: quick test, the car is off");
                armedAt = 0;
                return;
            case ARM:
                if (!goingDown() && (armedAt == 0 || up - armedAt > REARM_MS || armedAt > up)) { testArm(c, ClimateTest.WAKE); armedAt = up; }
                return;
            case END_DRIVEN: testEnd(c, "ended: the car was switched on."); return;
            case END_LATE: testEnd(c, "ended: it took too long."); return;
            case RUN: break;
            default: return;
        }
        tried = true;
        busy = true; stop = false; until = 0;
        hold(c);
        prefs(c).edit().putBoolean(OWNED, true).putInt(TEST, ClimateTest.after(step)).commit();
        if (step != ClimateTest.TIMER_LONG) testArm(c, ClimateTest.WAKE_DURING);   // in case the head unit goes down in the try
        final ClimatePlan p = plan(c);
        final int temp = p.temp;
        final boolean defrost = p.defrost;
        CarWriter.log(c, "timed climate: quick test " + ClimateTest.name(step) + ": up " + up / 1000 + " s, start reason " + reason + ", car off for " + (up - testOff) / 1000 + " s or more");
        new Thread(new Runnable() {
            public void run() {
                boolean ran = false;
                String text = "";
                try {
                    Real car = new Real(c);
                    for (int i = 0; i < ClimateTest.tries(step) && !ran && !stop; i++) {
                        if (i > 0) car.sleep(12000);
                        ClimateRun.Result r = ClimateRun.run(car, new ClimateRun.Control() {
                            public boolean stopped() { return stop || !CarWriter.allowed(c); }
                            public void running(long t) { until = t; }
                        }, temp, defrost, ClimateTest.RUN);
                        ran = r.ran;
                        text = r.text;
                        car.log("quick test, try " + (i + 1) + ": " + r.text);
                    }
                } catch (Throwable t) {
                    text = "Climate: " + HevSource.root(t);
                }
                testDone(c, step, ran, text);
            }
        }, "kilowatch-climate").start();
    }

    private static synchronized void testDone(Context c, int step, boolean ran, String text) {
        SharedPreferences pr = prefs(c);
        String so = pr.getString(TEST_SAID, "");
        pr.edit().putBoolean(OWNED, false).putString(TEST_SAID, so + (so.length() == 0 ? "" : " ") + (step - 1) + ": " + text).commit();
        until = 0;
        busy = false;
        armedAt = 0;   // the next reading sets the next wake
        release();
        if (pr.getInt(TEST, ClimateTest.OFF) == ClimateTest.OFF && step != ClimateTest.TIMER_LONG) { say(c, "Quick test cancelled. " + pr.getString(TEST_SAID, "")); return; }
        if (step == ClimateTest.TIMER_LONG || step == ClimateTest.TIMER && ran) testEnd(c, "done.");
    }

    private static void testArm(Context c, int minutes) {
        long at = System.currentTimeMillis() + minutes * 60000L;
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).setExact(AlarmManager.RTC_WAKEUP, at, alarm(c));
        String err = "";
        try {
            prefs(c).edit().putBoolean(ARMED, true).commit();
            call(service("SYSTEM_SERVICE", "com.hkmc.micom.ISystemService"), "com.hkmc.micom.ISystemService", "setDownloadReservationWithMinute",
                new Class<?>[] { boolean.class, int.class, int.class }, true, 0, minutes);
        } catch (Throwable t) { err = ", not set: " + HevSource.root(t); }
        Awake.log(c, "quick test: wake in " + minutes + " min" + err);
    }

    /** the head unit went down during a run: climate off, the car's network let go */
    private static void recover(final Context c) {
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                CarWriter.log(c, "timed climate: putting back a run the head unit went down in");
                String left;
                try {
                    Real car = new Real(c);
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
        synchronized (ClimateTimer.class) { armedAt = 0; busy = false; release(); }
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

        Real(Context c) throws Exception {
            this.c = c;
            can = as(CAN, "tm_hscan_service");
            ev = service("HEV_SERVICE", EV);
        }

        private Object can(String name) throws Exception { return Class.forName(CAN).getMethod(name).invoke(can); }

        private void set(Object on, String itf, String name, Class<?>[] t, Object... v) throws Exception {
            CarWriter.log(c, name + Arrays.toString(v).replace('[', '(').replace(']', ')'));
            call(on, itf, name, t, v);
        }

        public void keepPower(boolean on) { keep(c, on); }

        /** only ever true, as the telematics app sends it; it never sends false */
        public void wakeBus() throws Exception {
            Object bcm = service("BCM_SERVICE", BCM);
            Object up = bus(bcm);
            log("body bus supported: " + up);
            Exception first = null;
            try {
                if (Boolean.FALSE.equals(up)) wakeDirect();   // the service would drop it
                else set(bcm, BCM, "requestPreCranking", new Class<?>[] { boolean.class }, true);
            } catch (Exception e) { first = e; }
            // the telematics app's next step in its status refresh: asks the body for the car's status, and isn't
            // dropped. Only ever 1, as that app sends it
            set(bcm, BCM, "requestVehicleStatusReq", new Class<?>[] { byte.class }, (byte) 1);
            if (first != null) throw first;
        }

        /**
         * requestPreCranking(true)'s own message, byte for byte (BCMService.sendCommand: C_PreCrankReq = 7, value 1), without the
         * service's check that the car has already reported in. The stock FindMyVehicle sends it the same way ("BCAN_WAKEUP"). This is
         * the only raw message Kilowatch sends: no arguments, so it can't become another one.
         */
        private void wakeDirect() throws Exception {
            String itf = "com.hkmc.hscan.IHscanMicomService";
            Object s = service("HSCAN_MICOM_SERVICE", itf);
            CarWriter.log(c, "body wake-up request, sent directly");
            Class.forName(itf).getMethod("sendPacket", byte.class, byte.class, byte.class, byte.class, byte.class, byte[].class)
                .invoke(s, (byte) 0xC1, (byte) 0x44, (byte) 0, (byte) 0x44, (byte) 7, new byte[] { 1 });
        }

        public boolean awake() throws Exception {
            if (Boolean.TRUE.equals(bus(service("BCM_SERVICE", BCM)))) return true;
            Snapshot s = read();
            return s != null && !s.asleep;
        }

        public void network(boolean on, int relay) throws Exception {
            if (on) {
                set(can, CAN, "sendIG3RlyMode", new Class<?>[] { byte.class }, (byte) relay);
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
            reason = (Integer) Class.forName("com.hkmc.micom.ISystemService").getMethod("getMicomBootMode").invoke(sys);
            Awake.log(c, "start reason " + reason);
            Awake.log(c, "body bus supported: " + bus(service("BCM_SERVICE", "com.hkmc.bcm.IBCMService")));
        } catch (Throwable ignored) { }
    }

    private static int power = Integer.MIN_VALUE;

    /**
     * The head unit is about to lose power (7 "before system off", then 255). The timer isn't set again then: set 5 s before the
     * cut on 2026-12-22, it never came, and the ones set before that had
     */
    private static boolean goingDown() { return power == 7 || power == 255; }

    /**
     * The power controller's state as it changes, in power.log (read only): it lets the car's bus sleep
     * about 180 s after the car goes off, and after that nothing hears us (notes, "The 180 seconds")
     */
    private static void logPower(Context c) {
        try {
            int now = (Integer) Class.forName("com.hkmc.power.IMicomPowerService").getMethod("getPowerStatus").invoke(service("POWER_SERVICE", "com.hkmc.power.IMicomPowerService"));
            if (now != power) { power = now; Awake.log(c, "power state " + now); }
        } catch (Throwable ignored) { }
    }

    /** the body control service's own flag; it comes from the MICOM's reply on which buses are valid, so it may be false while the car sleeps */
    private static Object bus(Object bcm) throws Exception { return Class.forName("com.hkmc.bcm.IBCMService").getMethod("isSupportMMCAN").invoke(bcm); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }
}
