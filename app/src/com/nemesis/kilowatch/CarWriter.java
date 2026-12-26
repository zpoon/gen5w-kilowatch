package com.nemesis.kilowatch;

import android.content.Context;

import com.nemesis.kilowatch.core.CarPower;
import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Signals;
import com.nemesis.kilowatch.core.Snapshot;
import com.nemesis.kilowatch.core.Stop;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Sends a plan to the car through its own EV service, the way the car's settings screens
 * do: setTargetSOC, setOBCCurrent, setEconomicChargeTime, setDepartTimeNClimateSet,
 * setBatteryConditioning (Signals.SETTERS; each reviewed in notes/vehicle-commands.md). Off unless the owner
 * switched it on. Every value is range-checked first, each call is logged to
 * commands.log, and the result is read back from the car a few seconds later.
 */
final class CarWriter {
    /** ms the car gets to take a change before it's read back; only the off-car tests shorten it */
    static long readBack = 4000;

    private CarWriter() {}

    static boolean allowed(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("allowChanges", true);
    }

    /** runs on a worker thread; returns one line per change for the screen */
    static List<String> send(Context c, HevSource car, Changes ch) {
        List<String> out = new ArrayList<String>();
        if (!allowed(c)) { out.add("Changing settings is switched off (Settings)."); return out; }
        if (!car.connect()) { out.add("The EV service isn't answering: nothing sent."); return out; }
        ChargePlan to = ch.result;
        try {
            if ((ch.commands & Changes.LIMITS) != 0) {
                int[] l = ch.limitsRaw();
                if (!pct(to.acLimit) || !pct(to.dcLimit)) throw new IllegalArgumentException("limits must be 50–100%");
                call(c, car, "setTargetSOC", new Class<?>[] { int.class, int.class }, l[0], l[1]);
            }
            if ((ch.commands & Changes.CURRENT) != 0) {
                if (to.current < 0 || to.current > 2) throw new IllegalArgumentException("current must be 0–2");
                // a car with one current setting (UNIFICATION_CHARGING_CURRENT 1) takes the first value
                call(c, car, "setOBCCurrent", new Class<?>[] { int.class, int.class }, to.current, to.current);
            }
            if ((ch.commands & Changes.OFFPEAK) != 0) {
                int[] e = to.econArray();
                checkEcon(e);
                call(c, car, "setEconomicChargeTime", new Class<?>[] { int[].class }, (Object) e);
            }
            if ((ch.commands & Changes.CONDITIONING) != 0) {
                if (to.conditioning != 0 && to.conditioning != 1) throw new IllegalArgumentException("battery conditioning must be on or off");
                // the car's EV app sends 2 for on, 1 for off (the values EV_BATTERYCONDITIONING reports)
                call(c, car, "setBatteryConditioning", new Class<?>[] { int.class }, to.conditioning == 1 ? 2 : 1);
            }
            if ((ch.commands & Changes.DEPARTURE) != 0) {
                int[] d = to.departArray();
                checkDepart(d);
                call(c, car, "setDepartTimeNClimateSet", new Class<?>[] { int[].class }, (Object) d);
            }
        } catch (Throwable t) {
            out.add("Stopped: " + HevSource.root(t));
            log(c, "error " + HevSource.root(t));
            return out;
        }

        // read back
        try { Thread.sleep(readBack); } catch (InterruptedException ignored) { }
        Snapshot now = Decoder.decode(car, System.currentTimeMillis());
        ChargePlan got = ChargePlan.fromCar(now);
        if ((ch.commands & Changes.LIMITS) != 0) {
            out.add(got.acLimit == to.acLimit && got.dcLimit == to.dcLimit ? "Charge limits set: AC " + got.acLimit + "%, DC " + got.dcLimit + "%"
                : "Sent charge limits AC " + to.acLimit + "%, DC " + to.dcLimit + "%; the car now shows AC " + got.acLimit + "%, DC " + got.dcLimit + "%");
        }
        if ((ch.commands & Changes.CURRENT) != 0) {
            out.add(got.current == to.current ? "Charging current set: " + ChargePlan.CURRENT[to.current]
                : "Sent charging current " + ChargePlan.CURRENT[to.current] + "; the car shows " + (got.current < 0 ? "nothing yet" : ChargePlan.CURRENT[got.current]));
        }
        if ((ch.commands & Changes.OFFPEAK) != 0) {
            out.add(Arrays.equals(got.weekday, to.weekday) && Arrays.equals(got.weekend, to.weekend) ? "Off-peak hours set"
                : "Sent off-peak hours; the car shows weekdays " + Changes.window(got.weekday) + ", weekends " + Changes.window(got.weekend));
        }
        if ((ch.commands & Changes.CONDITIONING) != 0) {
            out.add(got.conditioning == to.conditioning ? "Battery conditioning " + (to.conditioning == 1 ? "on" : "off")
                : "Sent battery conditioning " + (to.conditioning == 1 ? "on" : "off") + "; the car shows " + (got.conditioning < 0 ? "nothing yet" : got.conditioning == 1 ? "on" : "off"));
        }
        if ((ch.commands & Changes.DEPARTURE) != 0) {
            boolean ok = got.deps[0].same(to.deps[0]) && got.deps[1].same(to.deps[1]);
            out.add(ok ? "Departures set" : "Sent departures; the car shows " + Changes.dep(got.deps[0]) + " / " + Changes.dep(got.deps[1]));
        }
        log(c, "read back: " + out);
        return out;
    }

    /** stopping and resuming from the remote page: its own switch, on top of "allow changes" */
    static boolean remoteStopAllowed(Context c) {
        return allowed(c) && c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("remoteStop", false);
    }

    /** true while a remote stop's limits are saved, so the page can offer Resume */
    static boolean stopped(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("stoppedAc", -1) > 0;
    }

    /** from the remote page or the cloud: needs its own switch as well */
    static String stop(Context c, String who) {
        if (!remoteStopAllowed(c)) return "Stopping from the remote page is switched off on the car.";
        return stop(c, who, false);
    }

    /**
     * lowers the limit of the charger in use to stop the charge (Stop); one line for the page.
     * onScreen: the owner tapped Stop on the car's own screen, so "allow changes" is enough.
     */
    static synchronized String stop(Context c, String who, boolean onScreen) {
        if (!allowed(c)) return "Changing settings is switched off: switch it on in Settings.";
        HevSource car = new HevSource();
        if (!car.connect()) return "The EV service isn't answering: nothing sent.";
        Snapshot s = Decoder.decode(car, System.currentTimeMillis());
        String why = Stop.why(s);
        if (why != null) return "Can't stop: " + why + ".";
        ChargePlan now = ChargePlan.fromCar(s);
        Changes ch = Changes.between(now, Stop.plan(s));
        if (ch.none()) return "Nothing to change.";
        if (!stopped(c)) c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putInt("stoppedAc", now.acLimit).putInt("stoppedDc", now.dcLimit)
            .putInt("stoppedToAc", ch.result.acLimit).putInt("stoppedToDc", ch.result.dcLimit).apply();
        log(c, (onScreen ? "stop" : "remote stop") + " by " + who + ": limit to " + (s.fast ? ch.result.dcLimit : ch.result.acLimit) + "%");
        List<String> r = send(c, car, ch);
        return "Limit lowered to " + (s.fast ? ch.result.dcLimit : ch.result.acLimit) + "%, so the car ends the charge. " + join(r);
    }

    /** puts the limits saved by stop() back */
    static synchronized String resume(Context c, String who) { return resume(c, who, false); }

    /**
     * bySelf: nobody asked (the car was unplugged): a limit changed since the stop, in the car's own
     * screen or another app, is someone's choice and stays
     */
    static synchronized String resume(Context c, String who, boolean bySelf) {
        if (!allowed(c)) return "Changing settings is switched off on the car.";
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        int ac = p.getInt("stoppedAc", -1), dc = p.getInt("stoppedDc", -1);
        if (ac <= 0 || dc <= 0) return "Nothing to resume.";
        HevSource car = new HevSource();
        if (!car.connect()) return "The EV service isn't answering: nothing sent.";
        Snapshot s = Decoder.decode(car, System.currentTimeMillis());
        ChargePlan now = ChargePlan.fromCar(s);
        int toAc = p.getInt("stoppedToAc", -1), toDc = p.getInt("stoppedToDc", -1);
        if (bySelf && toAc > 0 && toDc > 0 && now.acLimit > 0 && now.dcLimit > 0 && (now.acLimit != toAc || now.dcLimit != toDc)) {
            if (now.acLimit != toAc) ac = now.acLimit;
            if (now.dcLimit != toDc) dc = now.dcLimit;
            log(c, "a limit was changed since the stop: that one stays");
        }
        Changes ch = Changes.between(now, Stop.resume(ac, dc));
        log(c, "resume by " + who + ": limits back to AC " + ac + "%, DC " + dc + "%");
        List<String> r = ch.none() ? new ArrayList<String>() : send(c, car, ch);
        p.edit().remove("stoppedAc").remove("stoppedDc").remove("stoppedToAc").remove("stoppedToDc").apply();
        return "Limits back to AC " + ac + "%, DC " + dc + "%. " + join(r);
    }

    /** the level V2L stops at, on the owner's tap */
    static synchronized String v2lLimit(Context c, int pct) {
        HevSource car = new HevSource();
        if (!car.connect()) return "The EV service isn't answering: nothing sent.";
        Snapshot s = Decoder.decode(car, System.currentTimeMillis());
        String why = CarPower.limitBlocked(s, allowed(c));
        if (why != null) return why + " Nothing sent.";
        if (s.v2lStopSoc == pct) return "V2L already stops at " + pct + "%.";
        try { call(c, car, "setV2XDischrgLimSocVal", new Class<?>[] { int.class }, pct * 2); }
        catch (Throwable t) { log(c, "error " + HevSource.root(t)); return "Couldn't send it: " + HevSource.root(t); }
        try { Thread.sleep(readBack); } catch (InterruptedException ignored) { }
        String r = CarPower.limitDone(pct, Decoder.decode(car, System.currentTimeMillis()).v2lStopSoc);
        log(c, "read back: " + r);
        return r;
    }

    /** Utility Mode on, on the owner's two taps; only the car's power button ends it */
    static synchronized String utility(Context c) {
        HevSource car = new HevSource();
        if (!car.connect()) return "The EV service isn't answering: nothing sent.";
        Snapshot s = Decoder.decode(car, System.currentTimeMillis());
        String why = CarPower.utilityBlocked(s, allowed(c));
        if (why != null) return why + " Nothing sent.";
        boolean stale = s.utilityWarn == CarPower.REFUSED;   // left from an earlier try: says nothing about this one until it clears
        try { call(c, car, "setUtilModeSet", new Class<?>[] { int.class }, CarPower.ON); }
        catch (Throwable t) { log(c, "error " + HevSource.root(t)); return "Couldn't send it: " + HevSource.root(t); }
        int warn = 0;
        for (int i = 0; i < 12; i++) {
            try { Thread.sleep(readBack / 8); } catch (InterruptedException e) { break; }
            s = Decoder.decode(car, System.currentTimeMillis());
            if (s.utilityWarn != CarPower.REFUSED) stale = false;
            warn = stale ? 0 : s.utilityWarn;
            if (s.utilityState == CarPower.ON || warn == CarPower.REFUSED) break;
        }
        String r = CarPower.utilityDone(s.utilityState, warn);
        log(c, "read back: utility " + s.utilityState + ", warning " + s.utilityWarn + (stale ? " (old)" : "") + ": " + r);
        return r;
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String x : l) b.append(b.length() > 0 ? " " : "").append(x).append(x.endsWith(".") ? "" : ".");
        return b.toString();
    }

    private static boolean pct(int p) { return p >= 50 && p <= 100; }

    private static void checkEcon(int[] e) {
        if (e == null || e.length != ChargePlan.ECON_LEN) throw new IllegalArgumentException("off-peak: the car's values are missing");
        for (int i = 0; i < 8; i += 2) {
            if (e[i] < 0 || e[i] > 23 || e[i + 1] < 0 || e[i + 1] > 5) throw new IllegalArgumentException("off-peak: time out of range");
        }
        if (e[8] < 0 || e[8] > 3) throw new IllegalArgumentException("off-peak: mode out of range");
    }

    private static void checkDepart(int[] d) {
        if (d == null || d.length != ChargePlan.DEPART_LEN) throw new IllegalArgumentException("departures: the car's values are missing");
        for (int k = 0; k < 2; k++) {
            int b = 10 * k;
            if (d[b] < 0 || d[b] > 23 || d[b + 1] < 0 || d[b + 1] > 5) throw new IllegalArgumentException("departure time out of range");
            for (int i = 2; i <= 9; i++) if (d[b + i] != 0 && d[b + i] != 1) throw new IllegalArgumentException("departure day out of range");
        }
        int[] bits = { 20, 22, 23, 24, 26, 27 };
        for (int i : bits) if (d[i] != 0 && d[i] != 1) throw new IllegalArgumentException("climate setting out of range");
        if (d[21] < 0 || d[21] > 63 || d[25] < 0 || d[25] > 63) throw new IllegalArgumentException("climate temperature out of range");
    }

    private static void call(Context c, HevSource car, String name, Class<?>[] types, Object... args) throws Exception {
        command(c, car, name, true, types, args);
    }

    /**
     * One reviewed setter, for the other writers in this package (PrecondControl's Starter).
     * logged: false for the keep-alive that repeats every few seconds (its start and stop are).
     */
    static void command(Context c, HevSource car, String name, boolean logged, Class<?>[] types, Object... args) throws Exception {
        if (!Arrays.asList(Signals.SETTERS).contains(name)) throw new SecurityException(name + " is not a reviewed setter");
        // last line of defence for the two whose wrong value would matter most
        if (name.equals("setV2XDischrgLimSocVal") && !CarPower.limitRaw((Integer) args[0])) throw new SecurityException("not a V2L limit the car offers");
        if (name.equals("setUtilModeSet") && (Integer) args[0] != CarPower.ON) throw new SecurityException("Utility Mode is only ever switched on");
        if (logged) {
            StringBuilder b = new StringBuilder(name).append('(');
            for (int i = 0; i < args.length; i++) b.append(i > 0 ? ", " : "").append(args[i] instanceof int[] ? Arrays.toString((int[]) args[i]) : String.valueOf(args[i]));
            log(c, b.append(')').toString());
        }
        car.set(name, types, args);
    }

    static void log(Context c, String line) {
        String t = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        new Monitor.FileStore(c.getFilesDir()).append("commands.log", t + " " + line);
    }
}
