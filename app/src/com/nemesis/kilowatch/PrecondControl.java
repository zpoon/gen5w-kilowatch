package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.Precondition;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The "Precondition" button on the Charging page (core/Precondition decides what and when).
 *
 * Starting is the car's own route conditioning, the request its navigation app makes with a
 * route to a fast charger: a route distance and time left, then the charging-station event.
 * The values and timing are the ones paytondev's Launchpad (gen5w-preconditioning, GPL-3.0,
 * NOTICE.md) sends and has seen the car confirm; the messages behind them were found by the
 * Ioniq5_CAN project (Tyler Harvey, dragz, L1Z3 and others, NOTICE.md): distance 9 km, 18 minutes, station (2, 3);
 * the distance and time again every 5 s to keep it alive; cancel with 2047 km, 1023 minutes
 * and station (0, 0). Reviewed in notes/vehicle-commands.md. The car's battery management
 * decides whether it heats; nothing here heats anything itself.
 *
 * Only with "allow changes" on. Every command goes through CarWriter's reviewed list, one at
 * a time on one worker thread, in order. Start and stop are logged to commands.log. A request
 * of ours is noted in the settings before the start is sent, so if the app is stopped while
 * one runs, the next start of the service cancels it (never starts one).
 */
final class PrecondControl {
    private PrecondControl() {}

    static final Precondition state = new Precondition();
    private static boolean paceRead;   // how long this car's battery takes to warm a degree, from its last warm-ups

    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static boolean recovered;

    /** the car's route-conditioning commands, through CarWriter */
    static final class Route implements Precondition.Starter {
        private final Context c;
        Route(Context c) { this.c = c.getApplicationContext(); }

        private void one(HevSource car, boolean logged, String name, int... v) throws Exception {
            Class<?>[] t = new Class<?>[v.length];
            Object[] a = new Object[v.length];
            for (int i = 0; i < v.length; i++) { t[i] = int.class; a[i] = v[i]; }
            CarWriter.command(c, car, name, logged, t, a);
        }

        private HevSource car() {
            if (!CarWriter.allowed(c)) throw new SecurityException("changing settings is switched off");
            HevSource car = new HevSource();
            if (!car.connect()) throw new IllegalStateException("the EV service isn't answering");
            return car;
        }

        public void start() throws Exception {
            HevSource car = car();
            one(car, true, "setBattCondRouteDis", 9);
            one(car, true, "setBattCondRemainTime", 18);
            sleep(10);   // the navigation app sends the route first, then the station event
            try { one(car, true, "setBattCondEvStation", 2, 3); }
            finally { sleep(130); }   // the service resets the station to 7/7 after 120 ms
        }

        public void keepAlive() throws Exception {
            HevSource car = car();
            one(car, false, "setBattCondRouteDis", 9);
            one(car, false, "setBattCondRemainTime", 18);
        }

        public void stop() throws Exception {
            HevSource car = new HevSource();   // a cancel goes out even with changes switched off since
            if (!car.connect()) throw new IllegalStateException("the EV service isn't answering");
            Exception first = null;
            try { one(car, true, "setBattCondRouteDis", 2047); } catch (Exception e) { first = e; }
            try { one(car, true, "setBattCondRemainTime", 1023); } catch (Exception e) { if (first == null) first = e; }
            try { one(car, true, "setBattCondEvStation", 0, 0); } catch (Exception e) { if (first == null) first = e; }
            sleep(130);
            if (first != null) throw first;
        }

        private static void sleep(long ms) {
            try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
        }
    }

    private static Precondition.Starter starter(Context c) {
        return CarWriter.allowed(c) ? new Route(c) : null;
    }

    /** the owner tapped the button */
    static synchronized void toggle(Context c, Snapshot s) {
        setup(c);
        char a = state.toggle(s, starter(c), System.currentTimeMillis());
        if (a == 0 && state.phase == Precondition.Phase.OFF && !state.note.isEmpty()) Monitor.notice(state.note);
        // replaces an earlier "why not" (e.g. changes switched off) that would otherwise stay up
        if (a == 's') Monitor.notice("Precondition: asked the car to warm the battery");
        if (a == 'x') Monitor.notice("Precondition: cancelled");
        act(c, a, a == 's' ? "owner, " + how(s) : "owner");
    }

    private static long asked;   // when the last start went out

    /** what the car reads at that moment, for the log: a start it doesn't take has no other trace */
    private static String how(Snapshot s) {
        if (s == null) return "no reading";
        return (s.battTempC == Integer.MIN_VALUE ? "battery temperature not read" : "battery " + s.battTempC + " \u00b0C") + (s.soc >= 0 ? " at " + s.soc + " %" : "")
            + ", setting " + (s.conditioning ? "on" : "off") + ", indicator " + (s.condActive == 1 ? "on" : s.condActive == 0 ? "off" : "not read")
            + (s.heaterW >= 0 ? ", heater " + Math.round(s.heaterW) + " W" : "") + ", head unit up " + android.os.SystemClock.elapsedRealtime() / 1000 + " s";
    }

    /** with every sample (Monitor) */
    static synchronized void step(Context c, Snapshot s) {
        setup(c);
        if (!recovered) {
            recovered = true;
            if (prefs(c).getBoolean("precondOwned", false)) {   // a request of ours from before the app stopped
                CarWriter.log(c, "precondition: cancelling a request left from before the app restarted");
                act(c, 'x', "restart");
                return;
            }
        }
        Precondition.Phase before = state.phase;
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        if (!paceRead) { paceRead = true; state.perC = p.getFloat("warmPerC", state.perC); }
        float pace = state.perC;
        char a = state.step(s, System.currentTimeMillis());
        if (state.perC != pace) p.edit().putFloat("warmPerC", state.perC).apply();
        if (state.phase != before && !state.note.isEmpty()) Monitor.notice(state.note);
        if (before == Precondition.Phase.STARTING && state.phase == Precondition.Phase.ON)
            CarWriter.log(c, "precondition: the car confirmed try " + state.attempt + " after " + (System.currentTimeMillis() - asked) / 1000 + " s, " + how(s));
        else if (state.phase != before && !state.note.isEmpty()) CarWriter.log(c, "precondition: " + state.note + " " + how(s));
        act(c, a, a == 's' ? "try " + state.attempt + " of " + state.tries + ", " + how(s) : "step");
    }

    private static void setup(Context c) {
        String product = product();
        boolean ev6 = product.startsWith("CVEV");
        state.confirmMs = ev6 ? Precondition.CONFIRM_EV6_MS : Precondition.CONFIRM_MS;
        state.tries = ev6 ? Precondition.TRIES_EV6 : Precondition.TRIES;
    }

    /** the head unit's ro.build.product ("CVEV.USA..." on an EV6), "" if it can't be read */
    static String product() {
        try {
            Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "ro.build.product");
            return v instanceof String ? (String) v : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static void act(final Context c, final char what, final String why) {
        if (what == 0) return;
        if (what == 's') asked = System.currentTimeMillis();
        if (what == 's') prefs(c).edit().putBoolean("precondOwned", true).commit();   // before anything is sent
        final Route r = new Route(c);
        worker.execute(new Runnable() {
            public void run() {
                try {
                    if (what == 's') { CarWriter.log(c, "precondition start (" + why + ")"); r.start(); }
                    else if (what == 'k') r.keepAlive();
                    else if (what == 'x') {
                        CarWriter.log(c, "precondition stop (" + why + ")");
                        r.stop();
                        prefs(c).edit().putBoolean("precondOwned", false).apply();
                    }
                } catch (Throwable t) {
                    CarWriter.log(c, "precondition error (" + what + "): " + HevSource.root(t));
                    if (what != 'k') Monitor.notice("Precondition: " + HevSource.root(t));
                }
            }
        });
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }
}
