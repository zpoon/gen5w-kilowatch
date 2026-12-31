package com.nemesis.kilowatch;

import com.nemesis.kilowatch.core.Level;
import android.content.Context;

import com.nemesis.kilowatch.core.CarPower;
import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.ChargeSwitch;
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
 * do: setTargetSOC, setVCMSCurrent, setEconomicChargeTime, setDepartTimeNClimateSet,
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
                for (int x : l) if (x != Changes.KEEP && !pct(x / 2)) throw new IllegalArgumentException("limits must be " + LOWEST + "–100%");
                call(c, car, "setTargetSOC", new Class<?>[] { int.class, int.class }, l[0], l[1]);
            }
            if ((ch.commands & Changes.CURRENT) != 0) {
                if (to.current < 0 || to.current > 2) throw new IllegalArgumentException("current must be 0–2");
                // as the car's own EV app on a car with a VCMS. The current is only known, so only offered, from that unit's own
                // status (VCMS_CHGINCURRMODSTA); setOBCCurrent is for cars without one, and changed nothing on an Ioniq 5 (2026-12-26)
                call(c, car, "setVCMSCurrent", new Class<?>[] { int.class }, to.current);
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
            out.add(Changes.offPeakSaid(to, got));
        }
        if ((ch.commands & Changes.CONDITIONING) != 0) {
            out.add(got.conditioning == to.conditioning ? "Battery Conditioning setting " + (to.conditioning == 1 ? "on" : "off")
                : "Sent the Battery Conditioning setting: " + (to.conditioning == 1 ? "on" : "off") + "; the car shows " + (got.conditioning < 0 ? "nothing yet" : got.conditioning == 1 ? "on" : "off"));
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

    /** true after a stop, either way, until Resume or unplugging */
    static boolean stopped(Context c) { return limited(c) || cancelled(c); }

    /** stopped with the car's own request (ChargeSwitch): the limits are as they were */
    static boolean cancelled(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("stoppedNow", false);
    }

    /** stopped by lowering a limit: the ones to put back are saved */
    static boolean limited(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("stoppedAc", -1) > 0;
    }

    /** from the remote page or the cloud: needs its own switch as well */
    static String stop(Context c, String who) {
        if (!remoteStopAllowed(c)) return "Stopping from the remote page is switched off on the car.";
        return stop(c, who, false);
    }

    /**
     * Stops the charge: on AC with the car's own request, else (or if that doesn't take) by lowering the limit of the
     * charger in use (Stop). One line for the page.
     * onScreen: the owner tapped Stop on the car's own screen, so "allow changes" is enough.
     */
    static synchronized String stop(Context c, String who, boolean onScreen) {
        doing = STOPPING;
        try { return stopIt(c, who, onScreen); } finally { doing = 0; }
    }

    /** a stop or a resume under way, whoever asked: until it's been read back, the other one can't be asked for */
    static final int STOPPING = 1, STARTING = 2;
    static volatile int doing;

    private static String stopIt(Context c, String who, boolean onScreen) {
        if (!allowed(c)) return "Changing settings is switched off: switch it on in Settings.";
        HevSource car = new HevSource();
        if (!car.connect()) return "The EV service isn't answering: nothing sent.";
        Snapshot s = Decoder.decode(car, System.currentTimeMillis());
        String why = Stop.why(s);
        if (why != null) return "Can't stop: " + why + ".";
        if (ChargeSwitch.canStop(s)) {
            if (!restarted && cancel(c, car, who, onScreen)) return "Charging stopped at " + Level.whole(s.soc) + "%. Your limits stay as they are.";
            s = Decoder.decode(car, System.currentTimeMillis());
            if (ChargeSwitch.known(s) && !s.charging) return "The charge has ended.";
            why = Stop.limitWhy(s);
            if (why != null) return "The car didn't stop charging, and lowering its limit can't: " + why + ".";
        }
        ChargePlan now = ChargePlan.fromCar(s);
        Changes ch = Changes.between(now, Stop.plan(s));
        if (ch.none()) return "Nothing to change.";
        if (!limited(c)) c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putInt("stoppedAc", now.acLimit).putInt("stoppedDc", now.dcLimit)
            .putInt("stoppedToAc", ch.result.acLimit).putInt("stoppedToDc", ch.result.dcLimit).apply();
        log(c, (onScreen ? "stop" : "remote stop") + " by " + who + ": limit to " + (s.fast ? ch.result.dcLimit : ch.result.acLimit) + "%");
        List<String> r = send(c, car, ch);
        return "Limit lowered to " + (s.fast ? ch.result.dcLimit : ch.result.acLimit) + "%, so the car ends the charge. " + join(r);
    }

    private static volatile boolean cancelling;   // cancel() is at it: its request isn't a left-over one
    static volatile boolean restarted;            // charging went on by itself after such a stop: by the limit until unplugged

    /**
     * The car's own stop, as its telematics app does it: the cancel request, the charge seen to end, the request taken back.
     * True once the car has stopped and stays stopped with the request gone.
     */
    private static boolean cancel(Context c, HevSource car, String who, boolean onScreen) {
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        cancelling = true;
        boolean done = false;
        try {
            log(c, (onScreen ? "stop" : "remote stop") + " by " + who);
            p.edit().putBoolean("stoppedNow", true).putBoolean("cancelSent", true).commit();   // before it goes out: whatever happens, it's taken back
            ChargeNow.send(c, ChargeSwitch.CANCEL);
            boolean off = charging(car, false, 16);
            if (off) pause(2);   // as the car's app waits before taking it back
            release(c);
            done = off && !charging(car, true, 4);
            log(c, done ? "the car stopped charging" : off ? "the car went on charging once the request was taken back" : "the car didn't stop charging");
        } catch (Throwable t) {
            log(c, "error " + HevSource.root(t));
            release(c);
        } finally {
            if (!done) p.edit().putBoolean("stoppedNow", false).apply();
            cancelling = false;
        }
        return done;
    }

    /** waits, up to that many times 2 s, for two readings in a row that say it's charging, or not */
    private static boolean charging(HevSource car, boolean want, int tries) {
        for (int i = 0, n = 0; i < tries; i++) {
            pause(1);
            Snapshot s = Decoder.decode(car, System.currentTimeMillis());
            n = ChargeSwitch.known(s) && s.charging == want ? n + 1 : 0;
            if (n == 2) return true;
        }
        return false;
    }

    private static void pause(int n) {
        try { Thread.sleep(readBack / 2 * n); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** takes the cancel request back; kept in mind until that has gone out */
    private static void release(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        try {
            ChargeNow.send(c, ChargeSwitch.RELEASE);
            p.edit().putBoolean("cancelSent", false).commit();
        } catch (Throwable t) { log(c, "error " + HevSource.root(t)); }
    }

    private static long releasedAt;

    /** from Monitor: a request left from before the app was stopped, or one that couldn't be taken back. It's our own, so also with changes off */
    static void releaseLeft(final Context c) {
        if (cancelling || !c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("cancelSent", false)) return;
        long t = android.os.SystemClock.elapsedRealtime();
        if (releasedAt != 0 && t - releasedAt < 60000) return;
        releasedAt = t;
        new Thread(new Runnable() { public void run() {
            synchronized (CarWriter.class) { if (c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("cancelSent", false)) release(c); }
        } }, "kilowatch-release").start();
    }

    private static long goingSince;

    /** from Monitor: true once charging has gone on by itself for a minute after such a stop, which is then over */
    static boolean goesOn(Context c, Snapshot s) {
        if (s.raw.get("STD_CHA") != null && s.soc > 0 && !s.plugged) restarted = false;
        if (cancelling || !s.charging || !cancelled(c)) { goingSince = 0; return false; }
        if (goingSince == 0) goingSince = s.time;
        if (s.time - goingSince < 60000) return false;
        goingSince = 0;
        restarted = true;
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("stoppedNow", false).apply();
        log(c, "charging started again after the stop, not from Kilowatch: until unplugged a stop lowers the limit");
        return true;
    }

    /** after a stop by the car's own request: charging again, up to the owner's limit */
    private static String restart(Context c, HevSource car, String who) {
        Snapshot s = Decoder.decode(car, System.currentTimeMillis());
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        if (ChargeSwitch.known(s) && s.charging) { p.edit().putBoolean("stoppedNow", false).apply(); return "Charging again."; }
        String why = ChargeSwitch.startBlocked(s);
        if (why != null) return "Can't start: " + why + ".";
        int ac = s.targetAc, dc = s.targetDc;
        log(c, "resume by " + who + ": charge to " + ac + "%");
        try { ChargeNow.send(c, ChargeSwitch.start(ac)); }
        catch (Throwable t) { log(c, "error " + HevSource.root(t)); return "Couldn't send it: " + HevSource.root(t); }
        p.edit().putBoolean("cancelSent", false).apply();   // a start clears it too
        boolean on = charging(car, true, 16);
        s = Decoder.decode(car, System.currentTimeMillis());
        String limits = s.targetAc == ac && s.targetDc == dc ? "" : " The car now shows limits of AC " + s.targetAc + "%, DC " + s.targetDc + "%.";
        log(c, "read back: " + (on ? "charging" : "not charging") + ", limits AC " + s.targetAc + "%, DC " + s.targetDc + "%");
        if (!on) return "The car hasn't started charging. Try again, or unplug and plug back in." + limits;
        p.edit().putBoolean("stoppedNow", false).apply();
        return "Charging again, to " + ac + "%." + limits;
    }

    /** undoes a stop: puts saved limits back, and starts the charge again */
    static synchronized String resume(Context c, String who) { return resume(c, who, false); }

    /**
     * bySelf: nobody asked (the car was unplugged): a limit changed since the stop, in the car's own
     * screen or another app, is someone's choice and stays
     */
    static synchronized String resume(Context c, String who, boolean bySelf) {
        doing = STARTING;
        try { return resumeIt(c, who, bySelf); } finally { doing = 0; }
    }

    private static String resumeIt(Context c, String who, boolean bySelf) {
        if (bySelf && cancelled(c)) {   // unplugged: nothing of ours is in the car, and nobody asked for a charge
            c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("stoppedNow", false).apply();
            log(c, "unplugged: the stop is over");
            if (!limited(c)) return "Nothing to put back.";
        }
        if (!allowed(c)) return "Changing settings is switched off on the car.";
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        int ac = p.getInt("stoppedAc", -1), dc = p.getInt("stoppedDc", -1);
        boolean start = cancelled(c);
        if ((ac <= 0 || dc <= 0) && !start) return "Nothing to resume.";
        HevSource car = new HevSource();
        if (!car.connect()) return "The EV service isn't answering: nothing sent.";
        if (ac <= 0 || dc <= 0) return restart(c, car, who);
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
        if (!ch.none() || now.acLimit != ac || now.dcLimit != dc) {   // forgotten only once the car shows them
            now = ChargePlan.fromCar(Decoder.decode(car, System.currentTimeMillis()));
            if (now.acLimit != ac || now.dcLimit != dc) {
                log(c, "the limits from before the stop aren't back yet: kept");
                return "The car hasn't taken AC " + ac + "%, DC " + dc + "% back yet. " + (bySelf ? "Trying again." : "Try Resume again.");
            }
        }
        p.edit().remove("stoppedAc").remove("stoppedDc").remove("stoppedToAc").remove("stoppedToDc").apply();
        return "Limits back to AC " + ac + "%, DC " + dc + "%. " + join(r) + (start ? " " + restart(c, car, who) : "");
    }

    /** anything of a stop still to put back */
    static boolean stopLeft(Context c) {
        return stopped(c) || c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("cancelSent", false);
    }

    /** the limit a stop lowered is what the car has now */
    static boolean stopInCar(Context c, ChargePlan now) {
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        int ac = p.getInt("stoppedAc", -1), dc = p.getInt("stoppedDc", -1), toAc = p.getInt("stoppedToAc", ac), toDc = p.getInt("stoppedToDc", dc);
        return ac > 0 && (toAc != ac && now.acLimit == toAc || toDc != dc && now.dcLimit == toDc);
    }

    /**
     * Changes are going off: a stop's limits back, without starting a charge that was stopped by the car's own request. A limit changed
     * since stays. Forgotten only once the car shows them. fullCharge: one is under way, so other limits in the car may be its own, and
     * the stop's wait for it. On a worker thread (SmartCharge). True when nothing is left.
     */
    static synchronized boolean stopBack(Context c, boolean fullCharge) {
        android.content.SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        if (p.getBoolean("cancelSent", false)) release(c);
        if (p.getBoolean("cancelSent", false)) return false;
        if (cancelled(c)) p.edit().putBoolean("stoppedNow", false).apply();   // nothing of it is in the car
        if (!limited(c)) return true;
        HevSource car = new HevSource();
        if (!car.connect()) return false;
        ChargePlan now = ChargePlan.fromCar(Decoder.decode(car, System.currentTimeMillis()));
        if (now.acLimit <= 0 || now.dcLimit <= 0 || fullCharge && !stopInCar(c, now)) return false;
        int ac = p.getInt("stoppedAc", -1), dc = p.getInt("stoppedDc", -1);
        if (now.acLimit != p.getInt("stoppedToAc", now.acLimit)) ac = now.acLimit;
        if (dc <= 0 || now.dcLimit != p.getInt("stoppedToDc", now.dcLimit)) dc = now.dcLimit;
        Changes ch = Changes.between(now, Stop.resume(ac, dc));
        if (!ch.none()) {
            log(c, "changes are going off: limits from before the stop back, AC " + ac + "%, DC " + dc + "%");
            send(c, car, ch);
            now = ChargePlan.fromCar(Decoder.decode(car, System.currentTimeMillis()));
            if (now.acLimit != ac || now.dcLimit != dc) return false;
        }
        p.edit().remove("stoppedAc").remove("stoppedDc").remove("stoppedToAc").remove("stoppedToDc").apply();
        return true;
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

    /** 50 % is the lowest Kilowatch offers, as the car's screen does; lower only to put back one set by another app */
    private static final int LOWEST = 20;

    private static boolean pct(int p) { return p >= LOWEST && p <= 100; }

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
