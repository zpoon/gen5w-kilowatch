package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;
import com.nemesis.kilowatch.core.*;
import java.util.*;

/** Smart charging over a week of nights against the stand-in car (tests/test_smart.sh). */
public class SmartSim {
    static int fails;
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }
    static final long H = 3600000L, D = 24 * H;

    static Snapshot snap(long t, float soc, boolean plugged) {
        HevSource.f.put("DISPLAY_SOC", Math.round(soc * 2));
        HevSource.f.put("STD_CHA", plugged ? 1 : 0);
        HevSource.f.put("CHG_STS", 0);
        return Decoder.decode(new HevSource(), t);
    }

    private static final long TOOK = 200;   // instead of the 4 s a real car gets

    /** until everything on its way to the car has gone out and been read back */
    static void settle() throws Exception {
        long until = System.nanoTime() + 20000000000L;
        for (int quiet = 0; quiet < 3 && System.nanoTime() < until; quiet = sending() ? 0 : quiet + 1) Thread.sleep(10);
    }

    private static boolean sending() {
        for (Thread x : Thread.getAllStackTraces().keySet()) if (x.isAlive() && (x.getName().equals("kilowatch-fallback") || x.getName().equals("kilowatch-smart") || x.getName().equals("kilowatch-fullcharge"))) return true;
        return false;
    }

    static int[] econ() { return HevSource.g.get("getLastEconomicChargeTime"); }
    static int[] dep() { return HevSource.g.get("getLastDepartTimeNClimateSet"); }

    static void econSet(int... v) { int[] n = econ().clone(); System.arraycopy(v, 0, n, 0, v.length); HevSource.g.put("getLastEconomicChargeTime", n); }

    /** the car's schedules and limits changed in another app (ccNC, the car's own screen) while Smart charging is at work */
    static void elsewhere(Context c, SharedPreferences sp, long t, int[] econ0, int[] dep0) throws Exception {
        sp.edit().putBoolean("smartOn", true).putBoolean("smartEnough", false).putBoolean("smartWarm", false)
            .remove("smartBuffer").remove("smartFloor").remove("smartExtra").apply();
        Monitor.place = "Home";
        HevSource.f.put("TARGET_SOC_SLOW", 160); HevSource.f.put("DATC_OUTSIDE_TEMP", 150);
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        int[] mine = { 23, 0, 7, 0, 23, 0, 7, 0, 0, 0, 0, 0 };
        SmartCharge.step(c, snap(t - H, 45, false));   // unplugged from the last test, and arrived
        settle();
        SmartCharge.step(c, snap(t - H + 31000, 45, true)); SmartCharge.step(c, snap(t - H + 40000, 45, false)); settle();
        SmartCharge.step(c, snap(t - H + 120000, 45, false)); settle();
        check(SmartCharge.pending(sp) == 0, "elsewhere: a clean start");

        // off-peak switched off in ccNC, which sends the hours on screen (ours) with the weekend as 0:00
        HevSource.g.put("getLastEconomicChargeTime", mine.clone());
        SmartCharge.step(c, snap(t, 45, true)); settle();
        SmartCharge.step(c, snap(t + 30000, 45, true));
        int[] ours = econ().clone();
        check(ours[8] == 3 && sp.getBoolean("smartSeen", false), "elsewhere: planned, and the car shows it");
        econSet(ours[0], ours[1], ours[2], ours[3], 0, 0, 0, 0, 0);
        SmartCharge.step(c, snap(t + 60000, 45, true));
        check(!sp.contains("smartHands"), "one reading isn't enough");
        SmartCharge.step(c, snap(t + 75000, 45, true));
        check(sp.getBoolean("smartHands", false) && SmartCharge.active == null && !SmartCharge.holding(c) && SmartCharge.status.contains("changed elsewhere"),
            "switched off elsewhere: Smart charging lets go: " + SmartCharge.status);
        HevSource.sent.clear();
        HevSource.f.put("TARGET_SOC_SLOW", 200);   // and the limit raised: no new plan either
        SmartCharge.step(c, snap(t + 10 * 60000, 45, true)); settle();
        SmartCharge.step(c, snap(t + 12 * 60000, 45, true)); settle();
        check(HevSource.sent.isEmpty() && econ()[8] == 0, "nothing sent the rest of the night: " + HevSource.sent);
        SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
        check(Arrays.equals(econ(), mine), "unplugged: still off, with the owner's own hours back: " + Arrays.toString(econ()));
        check(SmartCharge.pending(sp) == 0 && !sp.contains("smartHands") && !sp.contains("smartSched"), "nothing left");
        HevSource.f.put("TARGET_SOC_SLOW", 160);

        // the hours moved in ccNC: all of it stays
        t += D;
        SmartCharge.step(c, snap(t, 45, true)); settle();
        SmartCharge.step(c, snap(t + 30000, 45, true));
        econSet(1, 0, 5, 0, 0, 0, 0, 0, 2);
        SmartCharge.step(c, snap(t + 60000, 45, true));
        SmartCharge.step(c, snap(t + 75000, 45, true));
        SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
        check(econ()[0] == 1 && econ()[2] == 5 && econ()[8] == 2, "new hours set elsewhere stay: " + Arrays.toString(econ()));
        check(econ()[4] == 23 && econ()[6] == 7 && SmartCharge.pending(sp) == 0, "and the weekend's go back to the owner's");

        // changed just before unplugging: not undone either
        t += D;
        HevSource.g.put("getLastEconomicChargeTime", mine.clone());
        SmartCharge.step(c, snap(t, 45, true)); settle();
        SmartCharge.step(c, snap(t + 30000, 45, true));
        econSet(2, 0, 6, 0, 0, 0, 0, 0, 3);
        SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
        check(econ()[0] == 2 && econ()[2] == 6 && econ()[8] == 3, "changed right before unplugging: stays");

        // the car's own echo of the weekend as 0:00 isn't a change
        t += D;
        HevSource.g.put("getLastEconomicChargeTime", mine.clone());
        SmartCharge.step(c, snap(t, 45, true)); settle();
        ours = econ().clone();
        econSet(ours[0], ours[1], ours[2], ours[3], 0, 0, 0, 0, 3);
        SmartCharge.step(c, snap(t + 30000, 45, true));
        SmartCharge.step(c, snap(t + 60000, 45, true));
        SmartCharge.step(c, snap(t + 90000, 45, true));
        check(!sp.contains("smartHands") && SmartCharge.active != null, "the weekend read back as 0:00: still ours");

        // unplugged while the car's schedules read as nothing but zeros: waits, then puts everything back
        int[] real = econ().clone();
        HevSource.g.put("getLastEconomicChargeTime", new int[12]); HevSource.g.put("getLastDepartTimeNClimateSet", new int[28]);
        HevSource.sent.clear();
        SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
        check(HevSource.sent.isEmpty() && SmartCharge.pending(sp) == SmartCharge.SCHED, "schedules not in yet: nothing sent, nothing forgotten");
        HevSource.g.put("getLastEconomicChargeTime", real); HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        SmartCharge.step(c, snap(t + 13 * H + 90000, 80, false)); settle();
        check(Arrays.equals(econ(), mine) && SmartCharge.pending(sp) == 0, "once they are: the owner's back: " + Arrays.toString(econ()));

        // plugged in with zeros only: no plan is made from them
        t += D;
        HevSource.g.put("getLastEconomicChargeTime", new int[12]); HevSource.g.put("getLastDepartTimeNClimateSet", new int[28]);
        HevSource.sent.clear();
        SmartCharge.step(c, snap(t, 45, true)); settle();
        check(HevSource.sent.isEmpty() && SmartCharge.pending(sp) == 0, "plugged in on zeros: left alone: " + SmartCharge.status);
        HevSource.g.put("getLastEconomicChargeTime", mine.clone()); HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());

        // a stop, then the limit changed elsewhere: unplugging puts back only what's still the stop's
        sp.edit().putInt("stoppedAc", 80).putInt("stoppedDc", 90).putInt("stoppedToAc", 60).putInt("stoppedToDc", 90).apply();
        HevSource.f.put("TARGET_SOC_SLOW", 180); HevSource.f.put("TARGET_SOC_QUICK", 180);
        CarWriter.resume(c, "unplugging after a stop", true);
        check(HevSource.f.get("TARGET_SOC_SLOW") == 180 && !CarWriter.stopped(c), "a limit changed after a stop stays");
        sp.edit().putInt("stoppedAc", 80).putInt("stoppedDc", 90).putInt("stoppedToAc", 60).putInt("stoppedToDc", 90).apply();
        HevSource.f.put("TARGET_SOC_SLOW", 120);
        CarWriter.resume(c, "unplugging after a stop", true);
        check(HevSource.f.get("TARGET_SOC_SLOW") == 160, "a stop nobody touched: the limit goes back");
        HevSource.f.put("TARGET_SOC_QUICK", 160);
    }

    /** the car leaves hours unanswered (an EV6, in the second it's plugged in; its owner's log, 2026-12-29) */
    static void plugIn(Context c, SharedPreferences sp, long t, int[] dep0) throws Exception {
        int[] mine = { 23, 0, 7, 0, 23, 0, 7, 0, 0, 0, 0, 0 }, never = { 31, 7, 31, 7, 31, 7, 31, 7, 0, 0, 0, 0 };
        HevSource.f.put("TARGET_SOC_SLOW", 160); HevSource.f.put("TARGET_SOC_QUICK", 160);
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        SmartCharge.plugWait = 10000;
        for (int[] had : new int[][] { mine, never }) {
            String car = had == mine ? "" : " (a car with no hours ever set)";
            Monitor.place = ""; HevSource.g.put("getLastEconomicChargeTime", had.clone());
            SmartCharge.step(c, snap(t - 60000, 45, false)); settle();
            Monitor.place = "Home"; HevSource.sent.clear();
            SmartCharge.step(c, snap(t, 45, false));
            SmartCharge.step(c, snap(t + 5000, 45, true)); SmartCharge.step(c, snap(t + 10000, 45, true)); settle();
            check(HevSource.sent.isEmpty() && sp.contains("smartPlugAt"), "plugged in: nothing goes out in the first seconds" + car);
            SmartCharge.step(c, snap(t + 15000, 45, true)); settle();
            check(HevSource.sent.size() == 1 && econ()[8] == 3 && !sp.contains("smartPlugAt"), "10 s later it does, once: " + HevSource.sent + car);
            SmartCharge.step(c, snap(t + 45000, 45, true)); settle();
            check(HevSource.sent.size() == 1 && sp.getBoolean("smartSeen", false), "taken: not sent again");
            SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
            check(econ()[8] == 0 && SmartCharge.pending(sp) == 0, "put back at the unplug");

            // left unanswered once: sent again
            t += D; HevSource.g.put("getLastEconomicChargeTime", had.clone()); HevSource.sent.clear(); HevSource.ignore = 1;
            SmartCharge.step(c, snap(t, 45, true)); SmartCharge.step(c, snap(t + 10000, 45, true)); settle();
            check(HevSource.sent.toString().startsWith("[ignored") && econ()[8] == 0, "ignored: " + HevSource.sent + car);
            SmartCharge.step(c, snap(t + 20000, 45, true)); settle();
            check(HevSource.sent.size() == 1, "not at once");
            SmartCharge.step(c, snap(t + 26000, 45, true)); settle(); SmartCharge.step(c, snap(t + 31000, 45, true)); settle();
            check(HevSource.sent.size() == 2 && econ()[8] == 3 && sp.getBoolean("smartSeen", false) && SmartCharge.active != null, "sent again 15 s later, and taken" + car);
            SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();

            // never answered: three times, then the plan is dropped and said so
            t += D; HevSource.g.put("getLastEconomicChargeTime", had.clone()); HevSource.sent.clear(); HevSource.ignore = 99;
            SmartCharge.step(c, snap(t, 45, true));
            for (int i = 2; i < 60; i++) { SmartCharge.step(c, snap(t + i * 5000, 45, true)); settle(); }
            check(HevSource.sent.size() == 3 && SmartCharge.pending(sp) == 0 && SmartCharge.active == null && SmartCharge.tonight(c) == null
                && SmartCharge.status.contains("didn't take"), "never taken: three times, then: " + SmartCharge.status + car);
            HevSource.ignore = 0; HevSource.sent.clear();
            SmartCharge.step(c, snap(t + H, 50, false)); settle(); SmartCharge.step(c, snap(t + H + 60000, 50, true)); SmartCharge.step(c, snap(t + H + 71000, 50, true)); settle();
            check(HevSource.sent.size() == 1 && econ()[8] == 3, "planned again at the next plug-in");
            SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
            t += D;
        }

        // "Skip tonight": the schedule goes back, and the car says "unplugged" for a second as it takes it (an EV6, 2026-12-29): the skip stays
        HevSource.g.put("getLastEconomicChargeTime", mine.clone()); HevSource.sent.clear();
        SmartCharge.step(c, snap(t, 45, true)); SmartCharge.step(c, snap(t + 10000, 45, true)); settle(); SmartCharge.step(c, snap(t + 20000, 45, true));
        check(econ()[8] == 3, "skip: planned first");
        SmartCharge.skip(c); SmartCharge.step(c, snap(t + 200000, 45, true)); settle();
        check(econ()[8] == 0 && HevSource.sent.size() == 2, "skip: the car's own is back");
        SmartCharge.step(c, snap(t + 201000, 45, false)); SmartCharge.step(c, snap(t + 202000, 45, true));
        for (int i = 1; i < 10; i++) { SmartCharge.step(c, snap(t + 202000 + i * 5000, 45, true)); settle(); }
        check(sp.contains("smartSkip") && HevSource.sent.size() == 2, "skip: a second of \"unplugged\" doesn't undo it: " + HevSource.sent);
        SmartCharge.step(c, snap(t + 260000, 45, false)); SmartCharge.step(c, snap(t + 265000, 45, false)); settle();
        check(!sp.contains("smartSkip") && !sp.getBoolean("evPlugged", true), "skip: a real unplug soon after ends it");
        t += D;

        // set by someone else before ours was seen: not sent over it
        HevSource.g.put("getLastEconomicChargeTime", mine.clone()); HevSource.sent.clear(); HevSource.ignore = 1;
        SmartCharge.step(c, snap(t, 45, true)); SmartCharge.step(c, snap(t + 10000, 45, true)); settle();
        econSet(1, 0, 5, 0, 0, 0, 0, 0, 2); HevSource.sent.clear();
        for (int i = 3; i < 30; i++) { SmartCharge.step(c, snap(t + i * 5000, 45, true)); settle(); }
        check(HevSource.sent.isEmpty() && econ()[0] == 1 && econ()[8] == 2, "hours set elsewhere meanwhile: left alone " + HevSource.sent);
        SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
        HevSource.ignore = 0; SmartCharge.plugWait = 0; HevSource.g.put("getLastEconomicChargeTime", mine.clone());
        SmartCharge.step(c, snap(t + 14 * H, 80, false)); settle();
        sp.edit().remove("smartSkip").apply();

        // sent on arriving, before the plug, and unanswered: sent again then too, and nothing more at the plug
        t += D; Monitor.place = ""; SmartCharge.step(c, snap(t - 60000, 45, false)); settle();
        SmartCharge.plugWait = 10000; HevSource.sent.clear(); HevSource.ignore = 1; Monitor.place = "Home";
        for (int i = 0; i < 12; i++) { SmartCharge.step(c, snap(t + i * 5000, 45, false)); settle(); }
        check(HevSource.sent.size() == 2 && econ()[8] == 3, "arriving: sent again before the plug");
        for (int i = 12; i < 24; i++) { SmartCharge.step(c, snap(t + i * 5000, 45, true)); settle(); }
        check(HevSource.sent.size() == 2, "and the plug-in finds it there");
        SmartCharge.step(c, snap(t + 13 * H, 80, false)); settle();
        SmartCharge.plugWait = 0; HevSource.ignore = 0;
    }

    /** a charger away from the owner's places: asked, remembered there and nowhere else, filled in next time (ChargeCost) */
    static void cost(Context c, SharedPreferences sp) throws Exception {
        java.io.File dir = new java.io.File(c.getFilesDir(), "cost"); dir.mkdirs();
        Sessions was = Monitor.sessions; String at = Monitor.place; long t = System.currentTimeMillis();
        Monitor.sessions = new Sessions(new Monitor.FileStore(dir)); Monitor.place = ""; ChargeCost.reload();
        ChargePlan home = new ChargePlan(), other = new ChargePlan(); home.name = "Home"; home.lat = 40; home.lon = -74;
        ChargePlan[] places = { home, other };
        for (int go = 0; go < 2; go++) {
            long t0 = t + go * 10 * H; int from = 60;
            HevSource.f.put("CHG_STS", 0); HevSource.f.put("DISPLAY_SOC", from); for (int i = 3; i > 0; i--) Monitor.sessions.update(Decoder.decode(new HevSource(), t0 - i * 25000));   // a new level is believed at the second reading
            for (int i = 0; i < 6; i++) {
                HevSource.f.put("DISPLAY_SOC", from + i * 4); HevSource.f.put("STD_CHA", 0); HevSource.f.put("FAST_CHARGING", 1); HevSource.f.put("CHG_STS", 1);
                Snapshot s = Decoder.decode(new HevSource(), t0 + i * 60000);
                Monitor.sessions.update(s);
                if (go == 0 && i == 0) { home.lat = Double.NaN; other.lat = 41; other.lon = -74; ChargeCost.step(c, s, null, true, 40.1, -74.1, 10, new ChargePlan[] { home, other }); home.lat = 40; other.lat = other.lon = Double.NaN;
                    check(ChargeCost.ask(c).asking == 0, "cost: Home has no spot: it could be there"); }
                ChargeCost.step(c, s, null, i > 1, 40.1, -74.1, 10, places);
                if (go == 0 && i == 1) check(ChargeCost.open(c) == null, "cost: no position, no question");
                if (i != 2) continue;
                Sessions.Session x = Monitor.sessions.current();
                if (go == 0) {
                    check(ChargeCost.open(c) == x && x.fast() && ChargeCost.remembers(c, x) && !sp.contains("chargers"), "cost: asked, and no position stored yet");
                    ChargeCost.perKwh(c, x, 0.5f);
                    check(ChargeCost.open(c) == null && x.rate == 0.5f && sp.getString("chargers", "").startsWith("40.10000,-74.10000,,0.500,"), "cost: answered: priced and remembered");
                } else check(ChargeCost.open(c) == null && x.rate == 0.5f, "cost: there again: filled in, not asked");
            }
            Monitor.sessions.close();
        }
        float up = 0.48f; for (int i = 0; i < 30; i++) up = ChargeCost.step(up, 0.01f, 1, 0.01f, 1.99f); for (int i = 0; i < 77; i++) up = ChargeCost.step(up, 0.01f, -1, 0.01f, 1.99f);
        check(up == 0.01f && ChargeCost.step(0.01f, 0.01f, -1, 0.01f, 1.99f) == 0.01f && ChargeCost.step(10.61f, 0.5f, 1, 0.5f, 999) == 11 && ChargeCost.step(10.61f, 0.5f, -1, 0.5f, 999) == 10.5f && ChargeCost.step(0.345f, 0.01f, 1, 0.01f, 1.99f) == 0.35f,
            "cost: - and + go by whole steps, without drifting");
        // a total isn't remembered, and "Don't ask again" holds
        ChargeCost.forget(c); check(!sp.contains("chargers"), "cost: forgotten");
        for (int go = 0; go < 2; go++) {
            long t0 = t + (30 + go * 10) * H;
            HevSource.f.put("CHG_STS", 0); HevSource.f.put("DISPLAY_SOC", 60); for (int i = 3; i > 0; i--) Monitor.sessions.update(Decoder.decode(new HevSource(), t0 - i * 25000));
            HevSource.f.put("CHG_STS", 1);
            for (int i = 0; i < 4; i++) {
                HevSource.f.put("DISPLAY_SOC", 60 + i * 4);
                Snapshot s = Decoder.decode(new HevSource(), t0 + i * 60000); Monitor.sessions.update(s); ChargeCost.step(c, s, null, true, 40.1, -74.1, 10, places);
                if (i != 1) continue;
                if (go == 0) { ChargeCost.total(c, ChargeCost.open(c), 9.99f); check(!sp.contains("chargers") && ChargeCost.open(c) == null, "cost: a total is for that charge only"); }
                else { ChargeCost.never(c, ChargeCost.open(c)); }
            }
            Monitor.sessions.close();
        }
        List<Sessions.Session> h = Monitor.sessions.history();
        check(Math.abs(h.get(2).cost - 9.99f) < 0.001 && Float.isNaN(h.get(3).rate) && !ChargeCost.on(c), "cost: in the log as answered: " + h.get(2).cost);
        check(!Backup.keeps("settings", "chargers") && !Backup.keeps("settings", "costState"), "cost: positions of chargers never go into a backup");
        HevSource.f.remove("FAST_CHARGING"); HevSource.f.put("CHG_STS", 0);
        sp.edit().remove("costAsk").remove("costState").apply(); ChargeCost.reload();
        Monitor.sessions = was; Monitor.place = at;
    }

    /** stopping a charge and starting it again (CarWriter, ChargeSwitch) */
    static void stopStart(final Context c, SharedPreferences sp) throws Exception {
        Map<String, Integer> f = HevSource.f;
        Map<String, Integer> was = new HashMap<String, Integer>(f);
        Thread.sleep(1500);   // the preconditioning commands from the last test are still going out
        f.put("STD_CHA", 1); f.put("DISPLAY_SOC", 70); f.put("MICOM_GEAR_P", 1); f.put("TARGET_SOC_SLOW", 160); f.put("TARGET_SOC_QUICK", 180);
        f.remove("FAST_CHARGING"); f.remove("EV_RDY");
        ChargeNow.on(true); HevSource.sent.clear();
        String r = CarWriter.stop(c, "test", true);
        check(HevSource.sent.toString().equals("[charge 1,1,0, charge 0,1,0]") && r.startsWith("Charging stopped at 35%") && CarWriter.cancelled(c) && !CarWriter.limited(c)
            && !sp.getBoolean("cancelSent", false), "stop at 35%: asked, taken back, limits untouched: " + r + " " + HevSource.sent);
        HevSource.sent.clear();
        r = CarWriter.resume(c, "test");
        check(HevSource.sent.toString().equals("[charge 1,0,80]") && r.startsWith("Charging again, to 80%") && !CarWriter.stopped(c), "resume: a start, to the owner's limit: " + r);

        // under way until it's read back, so the button isn't offered while a tap would be lost; over again whatever happened
        ChargeNow.on(true);
        final boolean[] seen = new boolean[2]; final boolean[] end = new boolean[1];
        Thread look = new Thread(new Runnable() { public void run() { while (!end[0]) {
            if (CarWriter.cancelled(c) && CarWriter.doing == CarWriter.STOPPING) seen[0] = true;
            if (CarWriter.cancelled(c) && CarWriter.doing == CarWriter.STARTING) seen[1] = true;
            try { Thread.sleep(1); } catch (InterruptedException e) { return; }
        } } });
        look.start();
        CarWriter.stop(c, "test", true); boolean after = CarWriter.doing == 0 && CarWriter.cancelled(c);
        CarWriter.resume(c, "test"); end[0] = true; look.join();
        check(seen[0] && seen[1] && after && CarWriter.doing == 0, "a stop and a resume are under way until read back");

        ChargeNow.car = ChargeNow.DEAF; HevSource.sent.clear();
        r = CarWriter.stop(c, "test", true);
        check(HevSource.sent.toString().equals("[charge 1,1,0, charge 0,1,0]") && !ChargeNow.cancel && r.contains("didn't stop") && !CarWriter.stopped(c), "not taken at 35%: taken back, and said: " + r);
        f.put("DISPLAY_SOC", 127); HevSource.sent.clear();
        r = CarWriter.stop(c, "test", true);
        check(HevSource.sent.toString().equals("[charge 1,1,0, charge 0,1,0, setTargetSOC 120/255]") && r.startsWith("Limit lowered to 60%") && CarWriter.limited(c) && !CarWriter.cancelled(c), "not taken at 63%: the limit does it: " + r);
        ChargeNow.on(false); HevSource.sent.clear();
        CarWriter.resume(c, "test");
        check(HevSource.sent.toString().equals("[setTargetSOC 160/255]") && !CarWriter.stopped(c), "then resume puts the limits back only");

        ChargeNow.car = ChargeNow.GOES_ON; ChargeNow.on(true); HevSource.sent.clear();
        r = CarWriter.stop(c, "test", true);
        check(r.startsWith("Limit lowered") && !CarWriter.cancelled(c) && f.get("TARGET_SOC_SLOW") == 120, "goes on once the request is gone: the limit does it: " + r);
        CarWriter.resume(c, "test");

        // the service can't be reached: the limit does it, and the release is kept in mind until it goes out
        ChargeNow.car = ChargeNow.GONE; ChargeNow.on(true); HevSource.sent.clear();
        r = CarWriter.stop(c, "test", true);
        check(r.startsWith("Limit lowered") && sp.getBoolean("cancelSent", false), "service gone: " + r);
        CarWriter.resume(c, "test");
        ChargeNow.car = ChargeNow.OBEYS; HevSource.sent.clear();
        CarWriter.releaseLeft(c); Thread.sleep(300);
        check(HevSource.sent.toString().equals("[charge 0,1,0]") && !sp.getBoolean("cancelSent", false), "a request left over is taken back: " + HevSource.sent);
        CarWriter.releaseLeft(c); Thread.sleep(100);
        check(HevSource.sent.size() == 1, "once");

        // unplugged while stopped: over, and nothing sent
        ChargeNow.on(true); CarWriter.stop(c, "test", true); HevSource.sent.clear();
        f.put("STD_CHA", 0);
        CarWriter.resume(c, "unplugging after a stop", true);
        check(HevSource.sent.isEmpty() && !CarWriter.stopped(c), "unplugged while stopped: nothing is sent, no charge at the next plug-in");

        // charging goes on by itself later: the stop is over, and the next one is by the limit, until unplugged
        f.put("STD_CHA", 1); ChargeNow.on(true); CarWriter.stop(c, "test", true); ChargeNow.on(true);
        check(!CarWriter.goesOn(c, Decoder.decode(new HevSource(), 1000)) && CarWriter.goesOn(c, Decoder.decode(new HevSource(), 62000)) && !CarWriter.stopped(c), "charging by itself for a minute: noticed");
        HevSource.sent.clear(); r = CarWriter.stop(c, "test", true);
        check(HevSource.sent.toString().equals("[setTargetSOC 120/255]"), "the next stop by the limit: " + HevSource.sent);
        CarWriter.resume(c, "test");
        f.put("STD_CHA", 0); ChargeNow.on(false); CarWriter.goesOn(c, Decoder.decode(new HevSource(), 70000));
        check(!CarWriter.restarted, "unplugged: the car's own stop again next time");

        // a limit under 50 % set by another app: read right, left alone, and put back by a full charge
        f.put("TARGET_SOC_SLOW", 60); HevSource.sent.clear();
        Snapshot lo = Decoder.decode(new HevSource(), 1);
        check(lo.targetAc == 30, "a 30% limit reads as 30%, not 60%: " + lo.targetAc);
        ChargePlan dcOnly = new ChargePlan(); dcOnly.dcLimit = 80;
        CarWriter.send(c, new HevSource(), Changes.between(ChargePlan.fromCar(lo), dcOnly));
        check(HevSource.sent.toString().equals("[setTargetSOC 255/160]") && f.get("TARGET_SOC_SLOW") == 60, "changing the DC limit leaves it alone: " + HevSource.sent);
        f.put("TARGET_SOC_SLOW", 200); HevSource.sent.clear();
        ChargePlan back = new ChargePlan(); back.acLimit = 30;
        CarWriter.send(c, new HevSource(), Changes.between(ChargePlan.fromCar(Decoder.decode(new HevSource(), 1)), back));
        check(f.get("TARGET_SOC_SLOW") == 60, "and it can be put back: " + HevSource.sent);
        back.acLimit = 10; HevSource.sent.clear();
        CarWriter.send(c, new HevSource(), Changes.between(ChargePlan.fromCar(Decoder.decode(new HevSource(), 1)), back));
        check(HevSource.sent.isEmpty(), "10%: never sent");
        f.put("TARGET_SOC_SLOW", 160); f.put("TARGET_SOC_QUICK", 180);

        // a fast charger, changes off, and the remote switch
        f.put("FAST_CHARGING", 1); f.put("CHG_STS", 1); f.put("DISPLAY_SOC", 150); HevSource.sent.clear();
        CarWriter.stop(c, "test", true);
        check(HevSource.sent.toString().equals("[setTargetSOC 255/140]"), "DC: by its limit only: " + HevSource.sent);
        CarWriter.resume(c, "test");
        f.remove("FAST_CHARGING"); f.put("STD_CHA", 1); ChargeNow.on(true); HevSource.sent.clear();
        sp.edit().putBoolean("remoteStop", false).apply(); CarWriter.stop(c, "test");
        sp.edit().putBoolean("allowChanges", false).apply(); CarWriter.stop(c, "test", true);
        sp.edit().putBoolean("allowChanges", true).apply();
        check(HevSource.sent.isEmpty(), "switched off: nothing sent");
        f.clear(); f.putAll(was);
    }

    /** the V2L limit and Utility Mode as they're sent (CarWriter) */
    static void carPower(Context c, SharedPreferences sp) throws Exception {
        Map<String, Integer> f = HevSource.f;
        HevSource.sent.clear();
        f.put("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", 40); f.put("VCU_UTILMODUSMSTA", 1); f.put("EV_RDY", 1); f.put("MICOM_GEAR_P", 0);
        String r = CarWriter.v2lLimit(c, 30);
        check(HevSource.sent.toString().equals("[setV2XDischrgLimSocVal 60]") && r.equals("V2L stops at 30%"), "V2L limit: sent once, read back: " + r);
        CarWriter.v2lLimit(c, 30);
        check(HevSource.sent.size() == 1, "the same again: not sent");
        for (int bad : new int[] { 10, 25, 90, 0, -20 }) CarWriter.v2lLimit(c, bad);
        check(HevSource.sent.size() == 1, "a limit the car doesn't offer: never sent " + HevSource.sent);
        r = CarWriter.utility(c);
        check(HevSource.sent.size() == 1 && r.contains("Park"), "utility out of Park: nothing sent: " + r);
        f.put("MICOM_GEAR_P", 1);
        sp.edit().putBoolean("allowChanges", false).apply();
        CarWriter.utility(c); CarWriter.v2lLimit(c, 50);
        check(HevSource.sent.size() == 1, "changes off: neither is sent");
        sp.edit().putBoolean("allowChanges", true).apply();
        HevSource.deaf = true;
        r = CarWriter.utility(c);
        check(HevSource.sent.size() == 2 && r.contains("didn't turn it on"), "refused by the car: said: " + r);
        r = CarWriter.utility(c);
        check(HevSource.sent.size() == 3 && r.contains("doesn't show"), "the old refusal isn't taken for a new one: " + r);
        HevSource.deaf = false;
        r = CarWriter.utility(c);
        check(HevSource.sent.get(3).equals("setUtilModeSet 2") && r.contains("is on"), "utility on: " + r);
        r = CarWriter.utility(c);
        check(HevSource.sent.size() == 4 && r.contains("already"), "on already: not sent again: " + r);
        try { CarWriter.command(c, new HevSource(), "setUtilModeSet", false, new Class<?>[] { int.class }, 1); check(false, "utility off was sent"); }
        catch (SecurityException e) { check(HevSource.sent.size() == 4, "any other Utility Mode value: refused"); }
        for (String k : new String[] { "CHRG_V2XDISCHRGLIMSOCVAL_SYNC", "VCU_UTILMODUSMSTA", "VCU_UTILMODWRNMSGSTA", "EV_RDY", "MICOM_GEAR_P" }) f.remove(k);
    }

    static StarKey.Answer ask(Context c, String action, boolean one, boolean on) throws Exception { return StarKey.answer(c, action, one, on); }

    /** what another app's routine asks for (StarKey.answer), and what it's told */
    /** the star keys against the car's mode service: kept over a restart, put back, and those an older version set */
    static void starMod(Context c) {
        String head = "persist.sys.key.custom", wheel = "persist.sys.key.swrccustom";
        java.util.Map<String, String> p = android.os.SystemProperties.P;
        check(StarKey.Mod.of("kilowatch\n", 0) == StarKey.Mod.YES && StarKey.Mod.of("not allowed", 13) == StarKey.Mod.NO && StarKey.Mod.of(null, 1) == StarKey.Mod.UNKNOWN
            && StarKey.Mod.of("root", 0) == StarKey.Mod.UNKNOWN, "HMG-API: which Kilowatch this is, by hmgapid's answer");
        StarKey.Mod.is = StarKey.Mod.YES;
        check(StarKey.asMod(c), "HMG-API: running as the mod");
        boolean every = StarKey.Mod.IDS.length == StarKey.NAMES.length;
        for (int i = 1; i < StarKey.NAMES.length; i++) {
            p.put(head, StarKey.action(i)); p.put(wheel, StarKey.action(i));   // as 0.2.2 left them
            every &= StarKey.Held.todo(c, StarKey.HEAD_NONE, 2) == StarKey.Held.PAGE;   // not the car's page, which would reset it
            StarKey.save(c); com.hkmc.mode.IModeManager.Stub.restart();
            every &= p.get(head).equals("hmgapi.star.kilowatch." + StarKey.Mod.IDS[i]) && p.get(wheel).equals(p.get(head)) && StarKey.shown(false) == i && StarKey.shown(true) == i;
            every &= StarKey.headUnit() == StarKey.OFF && StarKey.Held.todo(c, StarKey.HEAD_NONE, 2) == StarKey.Held.NOTHING;   // the car's page knows this one
        }
        check(every, "HMG-API: a key set by 0.2.2 is handed over with the same choice, and stays over a restart");
        String mod = "";
        try { mod = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(System.getProperty("kw.root"), "kilowatch", "mod.json")), "UTF-8"); } catch (java.io.IOException e) { }
        for (int i = 1; i < StarKey.Mod.IDS.length; i++) every &= mod.replaceAll("\\s+", " ").matches(".*\"id\": \"" + StarKey.Mod.IDS[i] + "\", \"title\": \"[^\"]*\", \"broadcast\": \"" + StarKey.action(i).replace(".", "\\.") + "\".*");
        check(every, "HMG-API: the names are mod.json's own");
        p.put(head, "com.hkmc.intent.action.MAP_SHORTCUT"); StarKey.save(c);
        check(p.get(head).equals("com.hkmc.intent.action.MAP_SHORTCUT"), "HMG-API: the owner's other choice is left alone");
        com.hkmc.mode.IModeManager.Stub.asInterface(null).setCustomKey(StarKey.HEAD_NONE); com.hkmc.mode.IModeManager.Stub.asInterface(null).setKey(5, StarKey.WHEEL_NONE);
        StarKey.Mod.is = StarKey.Mod.NO;
        check(!StarKey.asMod(c), "the NEMESIS package, also with HMG-API on the head unit: sets its own keys");
    }

    /** "Let Kilowatch change charge settings" off with a stop's and a full charge's limits in the car: the owner's go back first */
    static void changesOff(final Context c, SharedPreferences sp, long t) throws Exception {
        Map<String, Integer> f = HevSource.f;
        Monitor.place = "";
        String[] names = { "a full charge", "a stop", "a stop during a full charge", "a full charge during a stop", "a limit changed since a stop" };
        for (int k = 0; k < names.length; k++, t += H) {
            f.put("TARGET_SOC_SLOW", 160); f.put("TARGET_SOC_QUICK", 180);
            sp.edit().putBoolean("allowChanges", true).remove("smartOffAfter").apply();
            FullChargeControl.state = new FullCharge();
            if (k == 1 || k == 3 || k == 4) {
                sp.edit().putInt("stoppedAc", 80).putInt("stoppedDc", 90).putInt("stoppedToAc", 60).putInt("stoppedToDc", 90).apply();
                f.put("TARGET_SOC_SLOW", k == 4 ? 140 : 120);
            }
            if (k == 0 || k == 2 || k == 3) {
                Monitor.latest = snap(t, 65, true); FullChargeControl.once(c); settle();
                if (k == 3) { FullChargeControl.step(c, snap(t, 65, true)); settle(); }
                check(f.get("TARGET_SOC_SLOW") == 200 && f.get("TARGET_SOC_QUICK") == 200, "changes off, " + names[k] + ": the car at 100 %");
            }
            if (k == 2) { sp.edit().putInt("stoppedAc", 100).putInt("stoppedDc", 100).putInt("stoppedToAc", 60).putInt("stoppedToDc", 100).apply(); f.put("TARGET_SOC_SLOW", 120); }
            check(SmartCharge.putBackThenOff(c) && CarWriter.allowed(c), "changes off, " + names[k] + ": waits for the limits");
            FullChargeControl.step(c, snap(t + 1000, 65, true)); settle();
            for (int i = 1; i < 4; i++) { SmartCharge.step(c, snap(t + i * 61000, 65, true)); settle(); }
            check(f.get("TARGET_SOC_SLOW") == (k == 4 ? 140 : 160) && f.get("TARGET_SOC_QUICK") == 180 && !CarWriter.allowed(c) && !CarWriter.stopLeft(c) && !FullChargeControl.left(c),
                "changes off, " + names[k] + ": the owner's back, then off: AC " + f.get("TARGET_SOC_SLOW") / 2 + ", DC " + f.get("TARGET_SOC_QUICK") / 2);
        }
        sp.edit().putBoolean("allowChanges", true).apply();
        // the screen asks about the full charge all the time: it mustn't wait for the car's answer
        FullChargeControl.state = new FullCharge(); f.put("TARGET_SOC_SLOW", 160); f.put("TARGET_SOC_QUICK", 180); Monitor.latest = snap(t, 65, true); FullChargeControl.once(c); settle();
        long was = CarWriter.readBack; CarWriter.readBack = 1500;
        Thread back = new Thread(new Runnable() { public void run() { FullChargeControl.putBack(c); } }); back.start(); Thread.sleep(300);
        long t0 = System.nanoTime(); FullChargeControl.get(c); FullChargeControl.step(c, snap(t, 65, true)); long ms = (System.nanoTime() - t0) / 1000000;
        boolean still = back.isAlive(); back.join(); CarWriter.readBack = was;
        check(still && ms < 500, "changes off: the screen isn't held up while the limits go back (" + ms + " ms)");
        check(f.get("TARGET_SOC_SLOW") == 160 && !FullChargeControl.left(c), "and they're back");

        // the car doesn't answer with its limits: nothing is forgotten, the switch waits
        FullChargeControl.state = new FullCharge();
        f.put("TARGET_SOC_SLOW", 160); Monitor.latest = snap(t, 65, true); FullChargeControl.once(c); settle();
        SmartCharge.putBackThenOff(c);
        Integer ac = f.remove("TARGET_SOC_SLOW");
        SmartCharge.step(c, snap(t + 61000, 65, true)); settle();
        check(CarWriter.allowed(c) && FullChargeControl.left(c), "changes off: the car doesn't say its limits, so nothing is forgotten");
        f.put("TARGET_SOC_SLOW", ac);
        SmartCharge.step(c, snap(t + 130000, 65, true)); settle(); SmartCharge.step(c, snap(t + 131000, 65, true));
        check(f.get("TARGET_SOC_SLOW") == 160 && !CarWriter.allowed(c), "and a minute later it's done");
        sp.edit().putBoolean("allowChanges", true).apply();
        FullChargeControl.state = new FullCharge(); f.put("TARGET_SOC_QUICK", 160); Monitor.place = "Home";
    }

    static void starKeys(Context c) {
        java.util.Map<String, String> p = android.os.SystemProperties.P;
        String wheel = "persist.sys.key.swrccustom";
        StarKey.setWheel(c, StarKey.PRECONDITION); StarKey.setHeadUnit(c, StarKey.PORT);
        check(StarKey.wheel() == StarKey.PRECONDITION && StarKey.headUnit() == StarKey.PORT, "star keys: both set");
        com.hkmc.mode.IModeManager.Stub.restart();
        check(StarKey.wheel() == StarKey.PRECONDITION && StarKey.headUnit() == StarKey.PORT, "star keys: still set after a restart");
        StarKey.setWheel(c, StarKey.OPEN); StarKey.setWheel(c, StarKey.OFF);
        com.hkmc.mode.IModeManager.Stub.restart();
        check(StarKey.WHEEL_NONE.equals(p.get(wheel)), "star keys: off, the wheel's is None again");
        boolean every = StarKey.WORDS.length == StarKey.NAMES.length;
        for (int i = 1; i < StarKey.NAMES.length; i++) {
            StarKey.setWheel(c, i); StarKey.setHeadUnit(c, i); com.hkmc.mode.IModeManager.Stub.restart();
            StarKey.setHold(c, true, i);
            every &= StarKey.wheel() == i && StarKey.headUnit() == i && StarKey.Held.todo(c, StarKey.WHEEL_NONE, 2) == i;
        }
        check(every && StarKey.of("com.nemesis.kilowatch.action.OPEN_ENERGY") == StarKey.ENERGY, "star keys: every choice, on both keys and held");
        StarKey.setHold(c, true, StarKey.OFF); StarKey.setWheel(c, StarKey.OFF); StarKey.setHeadUnit(c, StarKey.PORT);   // as before
        com.hkmc.mode.IModeManager.Stub.asInterface(null).setKey(5, "com.hkmc.intent.action.MAP_SHORTCUT");
        StarKey.setWheel(c, StarKey.PORT); StarKey.setWheel(c, StarKey.PRECONDITION); StarKey.setWheel(c, StarKey.OFF);
        check("com.hkmc.intent.action.MAP_SHORTCUT".equals(p.get(wheel)), "star keys: off, back to the car's own choice");
        p.put(wheel, StarKey.ACTION);   // as an update or 0.2.1 set it: the property only
        StarKey.keep(c); com.hkmc.mode.IModeManager.Stub.restart();
        check(StarKey.wheel() == StarKey.PRECONDITION, "star keys: one set by an older version is saved at the next start of the app");
        check(StarKey.Held.todo(c, StarKey.WHEEL_NONE, 2) == StarKey.Held.PAGE && StarKey.Held.todo(c, StarKey.HEAD_NONE, 2) == StarKey.Held.PAGE, "star keys: held, ours opens Kilowatch's page");
        StarKey.setWheel(c, StarKey.OFF);
        check(StarKey.Held.todo(c, StarKey.WHEEL_NONE, 2) == StarKey.Held.NOTHING, "star keys: held, one that isn't ours is the car's");
        StarKey.setHold(c, true, StarKey.PORT);   // a press stays the car's
        check(StarKey.Held.todo(c, StarKey.WHEEL_NONE, 2) == StarKey.PORT && StarKey.Held.todo(c, StarKey.WHEEL_NONE, 2) == StarKey.PORT, "star keys: a hold does its own");
        check(StarKey.Held.todo(c, StarKey.WHEEL_NONE, 1) == StarKey.Held.NOTHING && StarKey.Held.todo(c, StarKey.ACTION, 2) == StarKey.Held.NOTHING
            && StarKey.Held.todo(c, StarKey.HEAD_NONE, 2) == StarKey.Held.PAGE, "star keys: a short press doesn't, nor the other key");
        StarKey.setHold(c, true, StarKey.OFF);
        StarKey.setHeadUnit(c, StarKey.OFF);
        com.hkmc.mode.IModeManager.Stub.asInterface(null).setKey(5, "com.hkmc.intent.action.MAP_SHORTCUT");
        StarKey.keep(c);
        check("com.hkmc.intent.action.MAP_SHORTCUT".equals(p.get(wheel)) && StarKey.headUnit() == StarKey.OFF, "star keys: the car's own choices are left alone");
    }

    static void asked(Context c, SharedPreferences sp) throws Exception {
        String full = StarKey.ACTION_FULL, warm = StarKey.ACTION;
        check(ask(c, "something.else", true, true) == null, "asked: not one of ours");
        StarKey.Answer r = ask(c, StarKey.ACTION_SKIP, false, true);
        check(r.code == StarKey.DONE && r.say.contains("nothing planned"), "asked to skip with nothing planned: done: " + r.say);
        sp.edit().putBoolean("allowChanges", false).apply();
        r = ask(c, full, true, true);
        check(r.code == StarKey.FAILED && r.say.contains("is off"), "a full charge with changes off: refused: " + r.say);
        sp.edit().putBoolean("allowChanges", true).apply();
        r = ask(c, full, true, false);
        check(r.code == StarKey.DONE && r.say.contains("no full charge"), "cancel with none set: done: " + r.say);
        r = ask(c, full, true, true);
        check(r.code == StarKey.DONE && FullChargeControl.get(c).once, "a full charge: set: " + r.say);
        r = ask(c, full, true, true);
        check(r.code == StarKey.DONE && FullChargeControl.get(c).once && r.say.contains("already"), "asked again: still set, not toggled off: " + r.say);
        r = ask(c, full, true, false);
        check(r.code == StarKey.DONE && !FullChargeControl.get(c).once, "cancelled: " + r.say);

        Monitor.latest = null;
        long t0 = System.nanoTime();
        r = ask(c, warm, false, true);
        check(r.code == StarKey.FAILED && System.nanoTime() - t0 < 2000000000L, "the star key with no reading: told at once: " + r.say);
        new Thread() { public void run() { try { Thread.sleep(1500); } catch (InterruptedException e) { } Snapshot s = snap(System.currentTimeMillis(), 50, false); s.carOn = false; Monitor.latest = s; } }.start();
        r = ask(c, warm, true, true);
        check(r.code == StarKey.FAILED && r.say.contains("READY"), "a routine as the car starts waits for a reading, then says why not: " + r.say);
        r = ask(c, warm, true, false);
        check(r.code == StarKey.DONE, "cancel with nothing running: done: " + r.say);
        Snapshot s = snap(System.currentTimeMillis(), 50, false);
        s.carOn = true; s.conditioning = true; s.condActive = 1; Monitor.latest = s;
        r = ask(c, warm, true, true);
        check(r.code == StarKey.DONE && r.say.contains("already"), "the car already warms it: done: " + r.say);
        r = ask(c, warm, true, false);
        check(r.code == StarKey.FAILED, "someone else's warming isn't cancelled: " + r.say);
        s.condActive = 0; s.battTempC = 5;
        r = ask(c, warm, true, true);
        check(r.code == StarKey.DONE && PrecondControl.state.phase == com.nemesis.kilowatch.core.Precondition.Phase.STARTING, "cold: started: " + r.say);
        r = ask(c, warm, true, false);
        check(r.code == StarKey.DONE && PrecondControl.state.phase == com.nemesis.kilowatch.core.Precondition.Phase.STOPPING, "and cancelled: " + r.say);
        Monitor.latest = null;
    }

    /** what ccNC reads and asks through its SDK (CcncOffer) */
    static void offered(Context c, SharedPreferences sp) throws Exception {
        CcncOffer x = new CcncOffer();
        java.util.List<?> items = (java.util.List<?>) x.call("ccnc.list", null, null).m.get("items");
        java.util.Set<String> ids = new java.util.HashSet<String>();
        boolean good = items.size() == 14;
        for (Object o : items) {   // ccNC's own limits (docs/EXTENSIONS.md)
            android.os.Bundle b = (android.os.Bundle) o;
            good &= ids.add(b.getString("type") + b.getString("id")) && b.getString("id").matches("[A-Za-z0-9_.-]{1,40}") && b.getString("label").length() <= 34
                && (b.getString("not") == null || b.getString("not").length() <= 34);
        }
        check(good, "ccNC: 14 things offered, within its limits");
        Monitor.latest = null;
        android.os.Bundle w = x.call("ccnc.widget", "charge", null);
        check("No reading from the car".equals(w.getString("line2")) && x.call("ccnc.check", "limit", null).m.get("state") == null, "ccNC: no reading: says so, and no guess for a condition");
        Snapshot s = snap(System.currentTimeMillis(), 63, true);
        s.charging = true; s.state = Snapshot.State.AC; s.powerKw = 6.6f; s.minutesLeft = 135; s.targetAc = 80; Monitor.latest = s;
        w = x.call("ccnc.widget", "charge", null);
        check("63%".equals(w.getString("value")) && "Charging to 80%".equals(w.getString("line1")) && "6.6 kW \u00b7 2 h 15 min left".equals(w.getString("line2")) && w.getInt("progress") == 63 && w.getBoolean("on"),
            "ccNC: charging: " + w.m);
        check(!x.call("ccnc.check", "limit", null).getBoolean("state"), "ccNC: the limit isn't reached at 63 of 80 %");
        android.os.Bundle tap = new android.os.Bundle(); tap.putString("button", "full_charge");
        check(x.call("ccnc.tap", "charge", tap).getBoolean("ok") && FullChargeControl.get(c).once && x.call("ccnc.check", "full", null).getBoolean("state"), "ccNC: 100% Once on its widget sets it");
        check(x.call("ccnc.tap", "charge", tap).getBoolean("ok") && !FullChargeControl.get(c).once, "ccNC: and a second tap cancels it");
        android.os.Bundle v = new android.os.Bundle(); v.putInt("value", 1);
        sp.edit().putBoolean("allowChanges", false).apply();
        check(!x.call("ccnc.run", "full_charge", v).getBoolean("ok"), "ccNC: a step with changes off didn't work");
        check(((String[]) x.call("ccnc.widget", "charge", null).m.get("buttons")).length == 0, "ccNC: and the widget has no buttons then");
        sp.edit().putBoolean("allowChanges", true).apply();
        check(!x.call("ccnc.run", "charge_port", v).getBoolean("ok") && !x.call("ccnc.run", "utility", v).getBoolean("ok"), "ccNC: the charge port when the gear can't be read, and what isn't offered: not done");
        s.charging = false; s.plugged = false; s.park = true; s.state = Snapshot.State.UNPLUGGED; s.portDoor = ChargePort.DOOR_OPEN;
        w = x.call("ccnc.widget", "charge", null);
        check(((String[]) w.m.get("buttons")).length == 3 && ((String[]) w.m.get("buttons"))[0].equals("Close Port") && x.call("ccnc.check", "port_open", null).getBoolean("state"), "ccNC: in Park with the door open: closes it");
        s.portDoor = ChargePort.DOOR_CLOSED;
        check(((String[]) x.call("ccnc.widget", "charge", null).m.get("buttons"))[0].equals("Open Port") && !x.call("ccnc.check", "port_open", null).getBoolean("state"), "ccNC: closed: opens it");
        s.park = false;
        for (String q : (String[]) x.call("ccnc.widget", "charge", null).m.get("buttons")) check(!q.endsWith("Port"), "ccNC: out of Park there's no port button");
        w = x.call("ccnc.widget", "energy", null);
        check(w.getString("line2").contains("while the car is on"), "ccNC: energy with the car off: " + w.m);
        s.driveW = 18000; s.climateW = 1500; s.electronicsW = 300; s.heaterW = 0; s.coolW = 0;
        w = x.call("ccnc.widget", "energy", null);
        check("20 kW".equals(w.getString("value")) && "Climate 1.5 kW".equals(w.getString("line2")), "ccNC: energy: " + w.m);
        String[] kw = { "8100", "9.9 kW", "", "8240", "10 kW", "", "118200", "120 kW", "", "-10240", "8.4 kW", "Recovering", "-61800", "60 kW", "Recovering" };
        for (int i = 0; i < kw.length; i += 3) {   // what a narrow tile on Home has room for
            s.driveW = Integer.parseInt(kw[i]);
            w = x.call("ccnc.widget", "energy", null);
            check(kw[i + 1].equals(w.getString("value")) && kw[i + 2].equals(w.getString("line1")), "ccNC: energy, short enough for a tile: " + w.m);
        }
        com.nemesis.kilowatch.core.ChargeEnd e = new com.nemesis.kilowatch.core.ChargeEnd(); e.complete = true;
        android.content.ContentResolver.fired.clear();
        CcncOffer.ended(c, e, true); CcncOffer.ended(c, e, false); Thread.sleep(300);
        check(android.content.ContentResolver.fired.toString().equals("[fire charge_finished]"), "ccNC: a finished charge is a trigger, one stopped by hand isn't: " + android.content.ContentResolver.fired);
        android.os.Binder.caller = 10099; Context.packages = new android.content.pm.PackageManager();
        android.content.pm.PackageManager.packages = new String[] { "com.example.other" };
        boolean refused = false;
        try { x.call("ccnc.list", null, null); } catch (SecurityException q) { refused = true; }
        android.content.pm.PackageManager.packages = new String[] { "dev.ccnc.home" };
        check(refused && x.call("ccnc.list", null, null) != null, "ccNC: its Home may ask, another app is refused");
        Context.packages = null;
        android.os.Binder.caller = android.os.Process.myUid();
        Monitor.latest = null;
    }

    public static void main(String[] a) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        CarWriter.readBack = TOOK;
        SmartCharge.plugWait = 0;
        Context c = new Context();
        SharedPreferences sp = c.getSharedPreferences("settings", 0);
        // the car: limits 80/80, off-peak off (mode 0) with 23:00-7:00 set, departure 1 on (7:30 weekdays, climate), 2 off
        HevSource.f.put("TARGET_SOC_SLOW", 160); HevSource.f.put("TARGET_SOC_QUICK", 160);
        HevSource.f.put("BMS_EVENERGYCAPA", 38700); HevSource.f.put("TRIP_UNIT", 2);
        HevSource.f.put("VCMS_CHGINCURRMODSTA", 1);
        HevSource.g.put("getLastEconomicChargeTime", new int[] { 23, 0, 7, 0, 23, 0, 7, 0, 0, 0, 0, 0 });
        int[] dep0 = { 7, 3, 1, 1, 1, 1, 1, 0, 0, 1, 9, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 20, 1, 0, 0, 22, 1, 0 };
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        int[] econ0 = econ().clone();

        // three weeks at Home: plug in 18:30 at 40 %, leave 7:40 at 80 %, the day out back at 50 % (Fridays 35 %)
        long mon = 1796601600000L;   // Mon 2026-12-07 00:00 UTC
        StringBuilder tb = new StringBuilder();
        Monitor.FileStore fs = new Monitor.FileStore(c.getFilesDir());
        if (a.length == 1 && "departure-loop".equals(a[0])) {
            departureLoop(c, mon + 6 * D + 13 * H + 53 * 60000);
            finish(fs);
            return;
        }
        if (a.length == 1 && "single-window".equals(a[0])) {
            singleWindow(c, mon + 5 * D + 12 * H);
            finish(fs);
            return;
        }
        if (a.length == 1 && "hold-loop".equals(a[0])) {
            holdLoop(c, fs, econ0, mon + 5 * D + 18 * H); // Saturday evening
            finish(fs);
            return;
        }
        for (int d = 0; d < 21; d++) {
            tb.append(new Habits.Event(mon + d * D - 5 * H - 30 * 60000, true, "Home", d % 7 == 5 ? 35 : 50).line()).append('\n');
            tb.append(new Habits.Event(mon + d * D + 7 * H + 40 * 60000, false, "Home", 80).line()).append('\n');
            Sessions.Session x = new Sessions.Session();
            x.kind = "ac"; x.where = "Home"; x.start = mon + d * D - 5 * H; x.end = x.start + 4 * H; x.kwh = 28; x.soc0 = 40; x.soc1 = 80;
            fs.append(Sessions.LOG, x.csv());
        }
        fs.write(Habits.LOG, tb.toString());
        sp.edit().putBoolean("smartOn", true).putBoolean("smartEnough", true).putBoolean("smartWarm", true).putInt("smartWarmBelow", 10).apply();

        // Monday of week 4, 18:00: arrive Home unplugged at 45 %, 2 °C outside
        long t = mon + 21 * D - 6 * H;   // Sunday 18:00 -> departure Monday 7:40
        HevSource.f.put("DATC_OUTSIDE_TEMP", 20);
        Monitor.place = "Home";
        Snapshot s = snap(t, 45, false);
        System.out.println("outside " + s.outsideC + " targetAc " + s.targetAc);
        SmartCharge.step(c, s);
        SmartCharge.step(c, snap(t + 31000, 45, false));
        settle();
        System.out.println("status: " + SmartCharge.status);
        System.out.println("sent: " + HevSource.sent);
        int ac = HevSource.f.get("TARGET_SOC_SLOW") / 2;
        check(ac < 80 && ac >= 50, "limit lowered for tomorrow: " + ac);
        check(econ()[8] == 3, "off-peak only for the night: " + Arrays.toString(econ()));
        check(Arrays.equals(dep(), dep0), "unplugged at 45 %: no warm-up yet (it would run on the battery)");
        check(SmartCharge.status.contains("waits for the plug"), "and it says so: " + SmartCharge.status);

        // plug in 10 min later: the warm-up goes in, nothing else changes
        HevSource.sent.clear();
        SmartCharge.step(c, snap(t + 10 * 60000, 45, true));
        settle();
        int[] d1 = dep();
        check(d1[10 + 9] == 1 && d1[10] == 7 && d1[11] == 4 && d1[24] == 1, "plugged in: warm-up on departure 2 at 7:40 with climate: " + Arrays.toString(d1));
        check(d1[9] == 1 && d1[0] == 7 && d1[1] == 3, "departure 1 untouched");
        check(HevSource.sent.size() == 1 && HevSource.sent.get(0).startsWith("setDepartTimeNClimateSet"), "only the departure sent: " + HevSource.sent);

        // the next morning: unplug at 7:40 -> everything back
        HevSource.sent.clear();
        SmartCharge.step(c, snap(t + 13 * H + 40 * 60000, ac, false));
        settle();
        System.out.println("sent: " + HevSource.sent);
        check(HevSource.f.get("TARGET_SOC_SLOW") == 160, "limit back to 80");
        check(Arrays.equals(Arrays.copyOf(econ(), 9), Arrays.copyOf(econ0, 9)), "off-peak back: " + Arrays.toString(econ()));
        check(Arrays.equals(dep(), dep0), "departures back: " + Arrays.toString(dep()));
        check(SmartCharge.pending(sp) == 0 && !sp.contains("smartBack") && !sp.contains("smartPlace"), "nothing left pending");

        // second night: the owner taps a 100 % preset at night and edits departure 2 in the car: both stay
        t += D;
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        HevSource.f.put("TARGET_SOC_SLOW", 200);
        int[] dd = dep(); dd[10] = 6; dd[11] = 0; HevSource.g.put("getLastDepartTimeNClimateSet", dd);
        HevSource.sent.clear();
        SmartCharge.step(c, snap(t + 13 * H, 90, false));
        settle();
        System.out.println("sent: " + HevSource.sent);
        check(HevSource.f.get("TARGET_SOC_SLOW") == 200, "a limit set by hand overnight stays");
        check(dep()[10] == 6, "a departure changed in the car overnight stays");
        check(econ()[8] == 0, "off-peak still back");
        check(SmartCharge.pending(sp) == 0, "nothing pending");
        HevSource.f.put("TARGET_SOC_SLOW", 160);
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());

        // third night: switching "just enough" off puts only the limit back
        t += D;
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        sp.edit().putBoolean("smartEnough", false).apply();
        SmartCharge.step(c, snap(t + 3 * 60000, 45, true));
        settle();
        check(HevSource.f.get("TARGET_SOC_SLOW") == 160 && econ()[8] == 3, "switch off: limit back, schedule kept");
        sp.edit().putBoolean("smartEnough", true).apply();
        SmartCharge.step(c, snap(t + 13 * H, 70, false));
        settle();
        check(econ()[8] == 0 && SmartCharge.pending(sp) == 0, "unplug: the rest back");

        // fourth night: both departures in use -> no warm-up, the rest still planned
        t += D;
        int[] both = dep0.clone(); both[19] = 1; HevSource.g.put("getLastDepartTimeNClimateSet", both.clone());
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(Arrays.equals(dep(), both), "both departures in use: left alone");
        check(SmartCharge.status.contains("departures are in use"), "and it says so: " + SmartCharge.status);
        SmartCharge.step(c, snap(t + 13 * H, 70, false));
        settle();
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());

        // fifth: a warm night (15 °C): no warm-up
        t += D;
        HevSource.f.put("DATC_OUTSIDE_TEMP", 150);
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(Arrays.equals(dep(), dep0), "15 °C: no warm-up");
        SmartCharge.step(c, snap(t + 13 * H, 70, false));
        settle();
        // sixth: the owner's departure 1 with climate at 7:30 already warms the car: no warm-up of ours
        t += D;
        HevSource.f.put("DATC_OUTSIDE_TEMP", 20);
        int[] own = dep0.clone(); own[20] = 1; for (int i = 2; i < 9; i++) own[i] = 1; HevSource.g.put("getLastDepartTimeNClimateSet", own.clone());
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(Arrays.equals(dep(), own), "the owner's own warm-up at 7:30: left alone");
        SmartCharge.step(c, snap(t + 13 * H, 70, false));
        settle();
        check(SmartCharge.pending(sp) == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 160, "all back at the end");
        // seventh: unplugged while tonight's change is still going out, then still parked at Home
        t += D;
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        SmartCharge.step(c, snap(t, 45, true));          // plans (a thread, about 4 s)
        Thread.sleep(TOOK / 4);
        SmartCharge.step(c, snap(t + 60000, 45, false)); SmartCharge.step(c, snap(t + 65000, 45, false)); // unplugged meanwhile, by two readings
        settle();
        check(SmartCharge.pending(sp) != 0 && sp.getBoolean("smartBack", false), "unplugged mid-send: remembered");
        SmartCharge.step(c, snap(t + 2 * 60000 + 5000, 45, false));   // a later sample, still at Home
        settle();
        check(SmartCharge.pending(sp) == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 160 && econ()[8] == 0 && Arrays.equals(dep(), dep0),
            "and put back on the next sample, still at Home");
        // eighth: plugged in at 20 %, below the 30 % floor: the charge isn't held back (schedule left as it is)
        t += D;
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        SmartCharge.step(c, snap(t, 20, true));
        settle();
        check(econ()[8] == 0 && Arrays.equals(Arrays.copyOf(econ(), 9), Arrays.copyOf(econ0, 9)), "20 %, below the floor: schedule untouched");
        check(SmartCharge.status.contains("below 30%"), "and it says why: " + SmartCharge.status);
        SmartCharge.step(c, snap(t + 13 * H, 70, false));
        settle();
        check(SmartCharge.pending(sp) == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 160, "unplug: all back");

        // ninth: the owner raises the limit to 100 % after tonight was planned: the start moves earlier
        t += D;
        HevSource.f.put("DATC_OUTSIDE_TEMP", 150);   // mild: no warm-up in the way
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        long start0 = SmartCharge.active == null ? -1 : SmartCharge.active.start;
        HevSource.f.put("TARGET_SOC_SLOW", 200);
        SmartCharge.step(c, snap(t + 3 * 60000, 45, true));   // sees 100 % > tonight's limit: schedule back
        settle();
        SmartCharge.step(c, snap(t + 4 * 60000, 45, true));   // and planned again
        settle();
        long start1 = SmartCharge.active == null ? -1 : SmartCharge.active.start;
        check(econ()[8] == 3 && start0 > 0 && start1 > 0 && start1 < start0 && sp.getInt("smartFor", -1) == 100,
            "limit raised to 100 %: planned again, " + (start0 - start1) / 60000 + " min earlier, from " + econ()[0] + ":" + econ()[1] + "0");
        SmartCharge.step(c, snap(t + 13 * H, 100, false));
        settle();
        check(SmartCharge.pending(sp) == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 200 && econ()[8] == 0, "unplug: schedule back, the owner's 100 % stays");
        HevSource.f.put("TARGET_SOC_SLOW", 160);

        // tenth: "Skip tonight": schedule and limit back at once, not planned again this stay
        t += D;
        HevSource.f.put("DATC_OUTSIDE_TEMP", 20);
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(econ()[8] == 3 && dep()[19] == 1, "planned (schedule and warm-up)");
        check(SmartCharge.holding(c), "Skip tonight offered");
        SmartCharge.skip(c);
        check(!SmartCharge.holding(c), "and not again once tapped");
        SmartCharge.step(c, snap(t + 60000, 45, true));
        settle();
        check(econ()[8] == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 160 && dep()[19] == 1 && SmartCharge.active == null,
            "skipped: schedule and limit back, warm-up kept");
        Monitor.place = "";
        SmartCharge.step(c, snap(t + 2 * 60000, 60, true));
        Monitor.place = "Home";
        SmartCharge.step(c, snap(t + 3 * 60000, 60, true));   // "arriving" again (a GPS blip): still skipped
        SmartCharge.step(c, snap(t + 3 * 60000 + 31000, 60, true));
        settle();
        check(econ()[8] == 0, "a blip in the place doesn't plan it again");
        SmartCharge.step(c, snap(t + 13 * H, 80, false));
        settle();
        check(SmartCharge.pending(sp) == 0 && !sp.contains("smartSkip") && Arrays.equals(dep(), dep0), "unplug: warm-up back, skip over");

        // eleventh: a night that ended short (the charger never started): paused at Home until resumed
        t += D;
        HevSource.f.put("DATC_OUTSIDE_TEMP", 150);
        sp.edit().putBoolean("smartEnough", false).apply();   // planned for the owner's 80 %
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(econ()[8] == 3, "planned");
        SmartCharge.step(c, snap(t + 13 * H + 40 * 60000, 46, false));   // unplugged at 7:40 at 46 %: barely charged
        settle();
        check(SmartCharge.paused(c, "Home") != null && SmartCharge.pending(sp) == 0, "ended short: paused at Home, all back");
        t += D;
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(econ()[8] == 0 && SmartCharge.status.contains("paused"), "next night: nothing held back: " + SmartCharge.status);
        SmartCharge.step(c, snap(t + 13 * H, 70, false));
        settle();
        SmartCharge.resume(c, "Home");
        check(SmartCharge.paused(c, "Home") == null, "resumed");
        sp.edit().putBoolean("smartEnough", true).apply();

        // twelfth: switching "allow changes" off while the car waits: everything back first, then off
        t += D;
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(econ()[8] == 3, "planned");
        check(SmartCharge.putBackThenOff(c) && sp.getBoolean("allowChanges", true), "switch-off waits for the put-back");
        SmartCharge.step(c, snap(t + 60000, 45, true));
        settle();
        SmartCharge.step(c, snap(t + 2 * 60000, 45, true));
        check(econ()[8] == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 160 && !sp.getBoolean("allowChanges", true),
            "all back, then changes off");
        sp.edit().putBoolean("allowChanges", true).apply();
        SmartCharge.step(c, snap(t + 13 * H, 70, false));
        settle();

        // thirteenth: at Work (a shared charger) nothing is held back
        t += D;
        StringBuilder wb = new StringBuilder(fs.read(Habits.LOG));
        for (int d = 0; d < 21; d++) {
            wb.append(new Habits.Event(mon + d * D + 9 * H, true, "Work", 40).line()).append('\n');
            wb.append(new Habits.Event(mon + d * D + 17 * H, false, "Work", 80).line()).append('\n');
        }
        fs.write(Habits.LOG, wb.toString());
        sp.edit().putBoolean("smartEnough", false).putBoolean("smartWarm", false).apply();
        Monitor.place = "Work";
        long work = t + 15 * H;   // 9:00 the next day
        SmartCharge.step(c, snap(work - 8 * H, 45, true));   // plugged in at 1:00, leaves 17:00
        settle();
        check(econ()[8] == 0 && SmartCharge.status.contains("at Home only"), "Work: not held back: " + SmartCharge.status);
        // choices from 0.1.0 tighter than what's offered now are lifted to the safe ones; a longer margin stays
        sp.edit().putInt("smartBuffer", 15).putInt("smartExtra", 10).putInt("smartFloor", 20).apply();
        check(SmartCharge.buffer(c) == 30 && SmartCharge.extra(c) == 20 && SmartCharge.floor(c) == 30, "old tight choices: 30 min, +20 %, 30 %");
        sp.edit().putInt("smartBuffer", 60).apply();
        check(SmartCharge.buffer(c) == 60, "an old 60 min margin stays");
        // an overnight charge is under the evening it began (an owner's: Dec 26 10:59 PM to Dec 27 4:03 AM was shown as Dec 27)
        java.util.Calendar cal = java.util.Calendar.getInstance(); cal.set(2026, java.util.Calendar.DECEMBER, 26, 22, 59, 0);
        long began = cal.getTimeInMillis();
        check(Format.span(began, began + 304 * 60000L).equals("Dec 26 \u00b7 10:59 PM \u2013 4:03 AM") && Format.span(began, began + 60 * 3600000L).equals("Dec 26 \u2013 Dec 29"),
            "dates: " + Format.span(began, began + 304 * 60000L) + ", " + Format.span(began, began + 60 * 3600000L));
        // the arrival line on the Charging page: short only when the car took everything
        check(Monitor.took(Arrays.asList("Charge limits set: AC 80%, DC 80%", "Charging current set: 100%", "Off-peak hours set", "Battery Conditioning setting on", "Departures set")),
            "arrival: the car took it all");
        check(!Monitor.took(Arrays.asList("Charge limits set: AC 80%, DC 80%", "Sent departures; the car shows Off / Off")) && !Monitor.took(new ArrayList<String>())
            && !Monitor.took(Arrays.asList("The EV service isn't answering: nothing sent.")), "arrival: anything else is spelled out");
        elsewhere(c, sp, t + 3 * D, econ0, dep0);
        plugIn(c, sp, t + 40 * D, dep0);
        cost(c, sp);
        asked(c, sp);
        StarKey.Mod.is = StarKey.Mod.NO;
        starMod(c);
        starKeys(c);
        changesOff(c, sp, t + 40 * D);
        stopStart(c, sp);
        carPower(c, sp);
        offered(c, sp);
        // The preceding remote-control tests leave both limits at 100%.
        HevSource.f.put("TARGET_SOC_SLOW", 160);
        HevSource.f.put("TARGET_SOC_QUICK", 160);
        sp.edit().putInt("readyMargin", 5).putInt("dayBuffer", 10).apply();
        check(SmartCharge.buffer(c)==5 && SmartCharge.extra(c)==10, "explicit smaller margin and reserve");
        sp.edit().putInt("readyMargin", 60).putInt("dayBuffer", 90).apply();
        check(SmartCharge.buffer(c)==60 && SmartCharge.extra(c)==90, "upper margin and reserve");
        sp.edit().remove("readyMargin").remove("dayBuffer").apply();
        // Schedule mode uses the actual slots, even when Learn has a different prediction.
        t = mon + 35 * D - 6 * H;
        fs.write(Habits.LOG, tb.toString());
        SmartCharge.step(c, snap(t - H, 45, false));
        Monitor.place = "Home";
        sp.edit().putBoolean("smartScheduled", true).putBoolean("smartWarm", true)
            .putBoolean("smartEnough", true).putInt("smartBuffer", 30).apply();
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        HevSource.g.put("getLastEconomicChargeTime", econ0.clone());
        dep()[10] = 6; dep()[12] = 1; dep()[19] = 1;
        int[] bothSlots = dep().clone();
        ChargePlan savedHome = Plans.all(c)[0];
        savedHome.lat = 40; savedHome.lon = -75; Plans.savePlace(c, 0, savedHome);
        int sentBefore = HevSource.sent.size();
        SmartCharge.Forecast forecast = SmartCharge.forecast(c, snap(t,45,false));
        check(forecast.picture != null && forecast.picture.departure == t + 12*H
            && SmartCharge.pending(sp) == 0 && HevSource.sent.size() == sentBefore,
            "unplugged preview uses the earlier slot without programming the car");
        ChargePlan slots = ChargePlan.fromCar(snap(t, 45, true));
        check(DepartureSchedule.next(slots, t + 11 * H + H / 2, TimeZone.getDefault()) == t + 12 * H,
            "a departure in 30 minutes beats the later slot");
        check(DepartureSchedule.next(slots, t + 12 * H, TimeZone.getDefault()) == t + 13 * H + H / 2,
            "after departure use the next slot");
        check(DepartureSchedule.next(slots, t + 5 * D, TimeZone.getDefault()) == DepartureSchedule.NONE, "Friday evening without weekend plans");
        SmartCharge.step(c, snap(t, 45, true));
        settle();
        check(SmartCharge.active != null && SmartCharge.active.departure == t + 12 * H && Arrays.equals(dep(), bothSlots),
            "earlier Monday slot wins, climate untouched");
        check(HevSource.f.get("TARGET_SOC_SLOW") < 160, "scheduled day still uses Just enough");
        dep()[10] = 7;
        SmartCharge.step(c, snap(t + H, 45, true));
        settle();
        SmartCharge.step(c, snap(t + H + 5000, 45, true));
        settle();
        check(SmartCharge.active != null && SmartCharge.active.departure == t + 13 * H, "edit while connected replans");
        SmartCharge.step(c, snap(t + 2 * H, 45, false));
        settle();
        check(Arrays.equals(econ(), econ0) && dep()[10] == 7, "unplug restores schedule and preserves edited slot");
        t += 5 * D;
        econ()[8] = 3;
        HevSource.g.remove("getLastDepartTimeNClimateSet");
        SmartCharge.step(c, snap(t, 45, true));
        check(econ()[8] == 3 && SmartCharge.pending(sp) == 0, "missing departure data never triggers a fallback");
        HevSource.g.put("getLastDepartTimeNClimateSet", dep0.clone());
        SmartCharge.step(c, snap(t + 5000, 45, true));
        settle();
        check(econ()[8] == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 160, "Charge Now bypasses off-peak only");
        SmartCharge.step(c, snap(t + H, 45, false));
        settle();
        check(econ()[8] == 3, "Charge Now restores off-peak only");
        sp.edit().putInt("smartFallback", 2).apply();
        SmartCharge.step(c, snap(t + 2 * H, 45, true));
        settle();
        check(econ()[8] == 0 && HevSource.f.get("TARGET_SOC_SLOW") == 120 && HevSource.f.get("VCMS_CHGINCURRMODSTA") == 2,
            "Battery care fallback applies current and limit");
        HevSource.f.put("TARGET_SOC_SLOW", 180);
        SmartCharge.step(c, snap(t + 3 * H, 45, false));
        settle();
        check(econ()[8] == 3 && HevSource.f.get("TARGET_SOC_SLOW") == 180 && HevSource.f.get("VCMS_CHGINCURRMODSTA") == 1,
            "restore preset while preserving owner's new AC limit");
        HevSource.g.put("getLastEconomicChargeTime", econ0.clone());
        sp.edit().putInt("smartFallback", SmartCharge.HOLD).putInt("smartStopWait", 1)
            .putInt("smartFloor", 40).putBoolean("smartEnough", false).apply();
        Tonight weekend = SmartCharge.forecast(c, snap(t + 4 * H, 35, false)).picture;
        check(weekend != null && weekend.minimum == 40 && weekend.holdUntil == t + 15 * H + H / 2
            && weekend.start < 0 && SmartCharge.pending(sp) == 0, "preview charges to minimum before hold");
        SmartCharge.step(c, snap(t + 4 * H, 35, true));
        check(SmartCharge.pending(sp) == 0, "below floor no hold");
        SmartCharge.step(c, snap(t + 5 * H, 40, true));
        settle();
        long release = sp.getLong("smartRelease", 0);
        check(release == t + 15 * H + H / 2 && econ()[8] == 3
            && Arrays.equals(Arrays.copyOf(econ(), 8), new int[] {9,3,9,4,9,3,9,4}) && SmartCharge.active == null,
            "minimum reached on Friday, temporary schedule until Saturday 09:30");
        Tonight saved = Tonight.decode(sp.getString("smartTonight", ""));
        check(saved != null && saved.minimum == 40 && saved.holdUntil == release
            && saved.departure == weekend.departure, "hold survives a restart");
        int beforeRelease = HevSource.sent.size();
        SmartCharge.step(c, snap(release - 1000, 42, true));
        check(HevSource.sent.size() == beforeRelease, "no premature handoff");
        int[] slotsAtWake = HevSource.g.remove("getLastDepartTimeNClimateSet");
        SmartCharge.step(c, snap(release, 42, true));
        settle();
        check(HevSource.sent.size() == beforeRelease && sp.contains("smartRelease"), "incomplete wake sample keeps the hold");
        HevSource.g.put("getLastDepartTimeNClimateSet", slotsAtWake);
        SmartCharge.step(c, snap(release + 1000, 42, true));
        settle();
        long sunday = release + 24 * H - 600000L;
        check(sp.getLong("smartRelease", 0) == sunday && HevSource.sent.size() == beforeRelease + 1
            && Arrays.equals(Arrays.copyOf(econ(), 8), new int[] {9,2,9,3,9,2,9,3}), "Saturday rolls to Sunday 09:20");
        SmartCharge.step(c, snap(release + 5000, 42, true));
        settle();
        beforeRelease++;
        check(HevSource.sent.size() == beforeRelease, "no repeat within wake");
        SmartCharge.step(c, snap(sunday, 42, true));
        settle();
        check(HevSource.sent.size() == beforeRelease + 1 && !sp.contains("smartRelease")
            && SmartCharge.tonight(c).jit, "one wake replaces temporary window directly");
        SmartCharge.step(c, snap(t + 40 * H + 5000, 42, true));
        settle();
        check(SmartCharge.active != null && SmartCharge.active.departure == t + 61 * H + H / 2,
            "Sunday wake replaces hold with Monday plan");
        SmartCharge.step(c, snap(t + 41 * H, 42, false));
        settle();
        check(Arrays.equals(econ(), econ0), "original window restored after hold");
        Tonight split = SmartCharge.forecast(c, snap(t + 42 * H, 30, false)).picture;
        check(split != null && split.minimum == 40 && split.minimumAt > split.at && split.minimumAt < split.start
            && split.end < split.departure && split.end > split.start, "preview shows two charge legs");
        sp.edit().putInt("smartStopWait", 0).apply();
        check(SmartCharge.forecast(c, snap(t + 42 * H, 30, false)).picture.minimum == 0,
            "Continue Charge preview has no pause");
        sp.edit().putInt("smartStopWait", 1).apply();
        SmartCharge.step(c, snap(t + 42 * H, 30, true));
        check(SmartCharge.active == null && SmartCharge.pending(sp) == 0, "scheduled day charges below minimum");
        SmartCharge.step(c, snap(t + 43 * H, 40, true));
        settle();
        check(SmartCharge.active != null && econ()[8] == 3, "Stop and Wait requests a delayed window at minimum");
        check(SmartCharge.tonight(c).minimum == 40 && SmartCharge.tonight(c).start == SmartCharge.active.start,
            "confirmed Stop and Wait shows actual scheduled start");
        SmartCharge.step(c, snap(t + 44 * H, 41, false));
        settle();
        check(Arrays.equals(econ(), econ0), "unplug after Stop and Wait restores original window");
        SmartCharge.step(c, snap(t + 45 * H, 30, true));
        SmartCharge.skip(c);
        SmartCharge.step(c, snap(t + 46 * H, 40, true));
        check(!sp.contains("smartBelow") && SmartCharge.pending(sp) == 0 && SmartCharge.tonight(c) == null,
            "skip while charging to minimum prevents later stop");
        SmartCharge.step(c, snap(t + 47 * H, 40, false));
        SmartCharge.step(c, snap(t + 48 * H, 32, true));
        HevSource.ignoreHours = true;
        SmartCharge.step(c, snap(t + 49 * H, 41, true));
        settle();
        check(SmartCharge.active == null && SmartCharge.tonight(c) == null && sp.getBoolean("smartBack", false),
            "rejected reschedule never appears as an active wait");
        HevSource.ignoreHours = false;
        SmartCharge.step(c, snap(t + 50 * H, 41, false));
        settle();
        check(SmartCharge.pending(sp) == 0, "failed reschedule clears after restoration");
        SmartCharge.resume(c, "Home");
        sp.edit().putFloat("smartKw", 1f).apply();
        SmartCharge.Forecast tooSlow = SmartCharge.forecast(c, snap(t + 7 * D, 41, false));
        check(tooSlow.picture == null && tooSlow.reason.contains("Too little time"), "slow charger cannot afford a hold");
        sp.edit().putFloat("smartKw", 7.2f).apply();
        dep()[9] = 0;
        SmartCharge.Forecast empty = SmartCharge.forecast(c, snap(t + 7 * D, 42, false));
        check(empty.picture == null && empty.reason.contains("No enabled departure"), "no slot means no indefinite hold");
        dep()[9] = 1;
        SmartCharge.step(c, snap(t + 7 * D, 42, true));
        settle();
        check(SmartCharge.tonight(c) != null && SmartCharge.tonight(c).holdUntil > 0, "hold above minimum without first leg");
        SmartCharge.skip(c);
        SmartCharge.step(c, snap(t + 7 * D + H, 42, true));
        settle();
        check(Arrays.equals(econ(), econ0) && SmartCharge.tonight(c) == null && !sp.contains("smartRelease"),
            "skip cancels hold and restores original window");
        holdLoop(c, fs, econ0, t + 8 * D);
        singleWindow(c, t + 15 * D);
        departureLoop(c, mon + 55 * D + 13 * H + 53 * 60000);
        finish(fs);
    }

    // Dec 27: regular Sunday plug-in for Monday, with a distinct timing report
    // and single-sample losses of STD_CHA about every eight seconds.
    private static void departureLoop(Context c, long t) throws Exception {
        Monitor.place = "Home";
        // Isolate the 6.8 kW fixture from the earlier nights' faster learned rate.
        Sessions previous = Monitor.sessions;
        Monitor.sessions = new Sessions(new Monitor.FileStore(new java.io.File(c.getFilesDir(), "departure-loop")));
        SharedPreferences sp = SmartCharge.prefs(c);
        sp.edit().putBoolean("smartOn", true).putBoolean("smartScheduled", true)
            .putBoolean("smartEnough", false).putInt("smartFloor", 35).putInt("readyMargin", 30)
            .putFloat("smartKw", 7.8f).putInt("smartFallback", SmartCharge.HOLD).apply();
        HevSource.singleWindow = true;
        int[] original = {16,0,9,0,0,0,0,0,0,0,0,0};
        HevSource.g.put("getLastEconomicChargeTime", original.clone());
        HevSource.g.put("getLastDepartTimeNClimateSet", new int[] {
            7,0,1,1,1,1,1,0,0,1,9,0,0,0,0,0,0,1,0,1,1,21,1,1,0,0,0,0});
        HevSource.f.put("TARGET_SOC_SLOW",160);
        HevSource.scheduleReply = new int[]{1,4,40,1,6,50,123,0,1};
        int before = HevSource.sent.size();
        HevSource.f.put("MICOM_GEAR_P", 0);
        SmartCharge.step(c, snap(t-90000,65,false));
        HevSource.f.put("MICOM_GEAR_P", 1);
        SmartCharge.step(c, snap(t-85000,65,false));
        settle();
        check(econ()[8] == 3, "pre-plug schedule saved");
        Monitor.place = "";
        HevSource.f.put("MICOM_GEAR_P", 0);
        SmartCharge.step(c, snap(t-80000,65,false));
        settle();
        check(Arrays.equals(econ(),original) && SmartCharge.pending(sp)==0 && !sp.contains("smartInputs"),
            "leaving without plugging in restores original hours");
        Monitor.place = "Home";
        before = HevSource.sent.size();
        HevSource.f.put("MICOM_GEAR_P", 1);
        SmartCharge.step(c, snap(t-20000,65,false));
        HevSource.f.put("MICOM_GEAR_P", 0);
        SmartCharge.step(c, snap(t-10000,65,false));
        settle();
        check(HevSource.sent.size() == before, "no departure write on parked startup or approach");
        HevSource.f.put("MICOM_GEAR_P", 1);
        Monitor.sendingPlace = true;
        SmartCharge.step(c, snap(t-5000,65,false));
        check(HevSource.sent.size() == before, "Park waits for place settings");
        Monitor.sendingPlace = false;
        SmartCharge.step(c, snap(t-4000,65,false));
        settle();
        check(HevSource.sent.size() == before+1 && econ()[8] == 3 && SmartCharge.active != null,
            "shift to Park schedules while unplugged");
        HevSource.f.remove("MICOM_GEAR_P");
        SmartCharge.step(c, snap(t,65,true));
        settle();
        check(HevSource.sent.size()==before+1, "plug-in keeps the schedule set in Park without rewriting");
        check(Arrays.equals(econ(),new int[]{4,5,9,0,0,0,0,0,3,0,0,0}), "Sunday readback saves 04:50-09:00");
        PlanStatus status = SmartCharge.live(c,snap(t+4100,65,true));
        check(status.waiting && status.hours == PlanStatus.Hours.SAVED && Arrays.equals(status.effective, new int[]{290,400})
            && !sp.getBoolean("smartBack",false), "distinct timing fields are not a rejected write or a confirmed start");
        for (int i=0;i<4;i++) {
            long tick=t+5000+8000*i;
            SmartCharge.step(c,snap(tick,65,false));
            SmartCharge.step(c,snap(tick+1000,65,true));
        }
        settle();
        check(HevSource.sent.size()==before+1 && SmartCharge.active!=null && !sp.contains("smartBack"),
            "four momentary disconnects never restore or reapply the saved plan");
        SmartCharge.step(c,snap(t+60000,65,false));
        SmartCharge.step(c,snap(t+64000,65,false));
        settle();
        check(Arrays.equals(econ(),original) && HevSource.sent.size()==before+2, "real disconnect restores once");

        // At 19:19 the saved window changed, with both timing fields still unset.
        t += 5 * H + 18 * 60000;
        sp.edit().putInt("readyMargin", 15).apply();
        HevSource.scheduleReply = new int[]{7,31,63,7,31,63,111,0,0};
        before = HevSource.sent.size();
        SmartCharge.step(c, snap(t,58.5f,true));
        settle();
        check(HevSource.sent.size() == before + 1 && econ()[8] == 3 && SmartCharge.active != null,
            "scheduled hours saved with a single write");
        HevSource.f.put("CHG_STS", 1);
        Snapshot charging = Decoder.decode(new HevSource(), t+9000);
        check(SmartCharge.live(c,charging).earlyCharge && !SmartCharge.live(c,charging).waiting,
            "saved hours never imply charging has actually paused");
        SmartCharge.step(c,snap(t+180000,59,false));
        settle();
        check(Arrays.equals(econ(),original), "unplug after a single write restores original Off");

        t += 8 * 60000;
        int[] manual = {3,0,9,0,0,0,0,0,3,0,0,0};
        HevSource.g.put("getLastEconomicChargeTime", manual.clone());
        before = HevSource.sent.size();
        SmartCharge.step(c, snap(t,59,true));
        settle();
        Snapshot waiting = snap(t+5000,59,true);
        SmartCharge.step(c,waiting);
        settle();
        status = SmartCharge.live(c,waiting);
        check(Arrays.equals(econ(),new int[]{4,2,9,0,0,0,0,0,3,0,0,0}) && status.waiting
            && status.hours == PlanStatus.Hours.SAVED && !sp.contains("smartBack") && SmartCharge.paused(c,"Home")==null
            && HevSource.sent.size()==before+1, "04:20 saved, unset timing does not roll back to 03:00");
        SmartCharge.step(c,snap(t+180000,59,false));
        settle();
        check(Arrays.equals(econ(), manual), "03:00 restored only at unplug");
        HevSource.g.put("getLastEconomicChargeTime", original.clone());
        sp.edit().putInt("readyMargin", 30).apply();
        t += 180000;

        // Dec 27, 19:11. AC started with hours still Off. Never repeat the write.
        HevSource.startAcInstead = true;
        before = HevSource.sent.size();
        SmartCharge.step(c, snap(t+1000,65,true));
        settle();
        SmartCharge.step(c, snap(t+12000,65,true));
        settle();
        SmartCharge.step(c, snap(t+20000,65,true));
        settle();
        check(HevSource.sent.size() == before+1 && SmartCharge.active == null
            && SmartCharge.paused(c,"Home") != null && Arrays.equals(econ(),original),
            "one ignored write leaves Off alone and pauses without cycling");
        SmartCharge.step(c, snap(t+30000,65,false));
        settle();
        SmartCharge.resume(c,"Home");

        // A genuinely conflicting readback must restore once and stay disarmed.
        HevSource.wrongStart = true;
        t+=120000;
        before=HevSource.sent.size();
        SmartCharge.step(c,snap(t,65,true));
        settle();
        SmartCharge.step(c,snap(t+5000,65,true));
        settle();
        SmartCharge.step(c,snap(t+10000,65,false));
        SmartCharge.step(c,snap(t+11000,65,true));
        SmartCharge.step(c,snap(t+120000,65,true));
        settle();
        check(SmartCharge.paused(c,"Home")!=null && SmartCharge.pending(sp)==0
            && Arrays.equals(econ(), original) && HevSource.sent.size()==before+2,
            "rejected schedule restored once, reconnect cannot re-arm until Resume");
        SmartCharge.resume(c,"Home");
        HevSource.wrongStart = false;
        HevSource.scheduleReply=null;
        SmartCharge.step(c,snap(t+130000,65,true));
        settle();
        check(SmartCharge.active!=null && HevSource.sent.size()==before+3, "Resume explicitly retries once");
        // Monday morning, already inside the owner's 03:00–09:00 window.
        SmartCharge.step(c,snap(t+H,65,false));
        settle();
        long morning = t - t % D + D + 8*H + 46*60000 + 32000;
        ChargePlan home = Plans.all(c)[0];
        home.lat = 40; home.lon = -75; Plans.savePlace(c,0,home);
        HevSource.g.put("getLastEconomicChargeTime", manual.clone());
        HevSource.scheduleReply = new int[]{2,3,10,2,7,10,91,0,0};
        sp.edit().putInt("readyMargin",15).putString("smartPaused:Home","schedule").apply();
        before = HevSource.sent.size();
        Snapshot unplugged = snap(morning-60000,49,false);
        SmartCharge.Forecast paused = SmartCharge.forecast(c,unplugged);
        check(paused.picture == null && paused.reason.contains("paused"), "paused preview explains why there is no delay");
        SmartCharge.resume(c,"Home");
        Tonight preview = SmartCharge.forecast(c,unplugged).picture;
        check(preview != null && preview.jit && HevSource.sent.size()==before, "Resume restores a read-only forecast");
        SmartCharge.step(c,snap(morning,49,true));
        settle();
        Snapshot next = snap(morning+5000,49,true);
        SmartCharge.step(c,next);
        settle();
        status = SmartCharge.live(c,next);
        check(Arrays.equals(econ(),new int[]{3,1,8,4,0,0,0,0,3,0,0,0}) && status.waiting
            && status.hours == PlanStatus.Hours.SAVED && Arrays.equals(status.effective, new int[]{190,430})
            && HevSource.sent.size()==before+1 && SmartCharge.paused(c,"Home")==null,
            "08:46 plug-in keeps 03:10–08:40 with timer 2:03:10 / 2:07:10");
        SmartCharge.step(c,snap(morning+H,49,false));
        settle();
        check(Arrays.equals(econ(),manual), "original 03:00–09:00 returns on unplug");
        // Enable while connected with restrictive hours, then hand off and reclaim.
        long evening = morning + 10*H;
        SmartCharge.setReady(c,false);
        SmartCharge.step(c,snap(evening,49,true));
        settle();
        int[] restrictive = {6,0,7,0,0,0,0,0,3,0,0,0};
        HevSource.g.put("getLastEconomicChargeTime", restrictive.clone());
        SmartCharge.setReady(c,true);
        SmartCharge.step(c,snap(evening+5000,49,true)); settle();
        check(SmartCharge.active!=null && econ()[0]==3, "activation replaces restrictive hours at Home");
        HevSource.g.put("getLastEconomicChargeTime",manual.clone());
        SmartCharge.step(c,snap(evening+20000,49,true));
        Snapshot handed = snap(evening+35000,49,true);
        SmartCharge.step(c,handed);
        before=HevSource.sent.size();
        check(SmartCharge.vehicleHours(c,handed) && SmartCharge.forecast(c,handed).picture.jit,
            "external edit offers a new Home plan");
        SmartCharge.step(c,snap(evening+45000,49,true)); settle();
        check(HevSource.sent.size()==before,"vehicle hours left alone until requested");
        SmartCharge.reapply(c);
        SmartCharge.step(c,snap(evening+50000,49,true)); settle();
        check(SmartCharge.active!=null && HevSource.sent.size()==before+1 && !sp.contains("smartHands"),
            "reapply submits once without restoring old hours first");
        SmartCharge.step(c,snap(evening+H,49,false)); settle();
        check(Arrays.equals(econ(),manual),"reapply restores latest vehicle hours on unplug");
        SmartCharge.step(c,snap(evening+2*H,49,true)); settle();
        check(SmartCharge.active!=null && econ()[0]==3 && econ()[1]==1,"next Home plug-in schedules automatically");
        Monitor.sessions = previous;
    }

    private static void singleWindow(Context c, long h) throws Exception {
        Monitor.place = "Home";
        SharedPreferences sp = SmartCharge.prefs(c);
        sp.edit().putBoolean("smartOn", true).putBoolean("smartScheduled", true)
            .putInt("smartFallback", SmartCharge.HOLD).putFloat("smartKw", 7.2f).apply();
        HevSource.singleWindow = true;
        int[] original = {16,0,9,0,0,0,0,0,0,0,0,0};
        HevSource.g.put("getLastEconomicChargeTime", original.clone());
        dep()[1] = 0; // Monday 07:00, temporary window 09:00–09:10
        ChargePlan want = new ChargePlan(), got = new ChargePlan();
        want.offPeakMode = got.offPeakMode = ChargePlan.MODE_ONLY;
        want.weekday = want.weekend = got.weekday = new int[] {550,560};
        got.weekend = new int[] {0,0};
        check(Changes.offPeakSaid(want, got).equals("Off-peak hours set"), "shared saved window accepted");
        HevSource.g.put("getLastEconomicChargeTime", new int[] {9,1,9,2,0,0,0,0,0,0,0,0});
        got.offPeakMode = 0;
        HevSource.ignoreHours = true;
        check(!Monitor.took(CarWriter.send(c, new HevSource(), Changes.between(got, want))),
            "matching shared hours with mode still Off cannot confirm a hold");
        HevSource.ignoreHours = false;
        got.offPeakMode = ChargePlan.MODE_ONLY;
        HevSource.g.put("getLastEconomicChargeTime", original.clone());
        got.weekend = new int[] {550,570};
        check(Changes.offPeakSaid(want, got).startsWith("Sent"), "conflicting weekend rejected");
        got.weekend = new int[] {0,0};
        want.weekend = new int[] {550,570};
        check(Changes.offPeakSaid(want, got).startsWith("Sent"), "different requested weekend must match exactly");
        int before = HevSource.sent.size();
        SmartCharge.step(c, snap(h - 1000, 47, false));
        SmartCharge.step(c, snap(h, 47, true));
        settle();
        check(!sp.getBoolean("smartBack", false) && SmartCharge.tonight(c) != null,
            "effective 09:00–09:10 hold acknowledged with empty weekend fields");
        SmartCharge.step(c, snap(h + 5000, 47, true));
        settle();
        SmartCharge.step(c, snap(h + 30000, 47, true));
        check(HevSource.sent.size() == before + 1 && econ()[8] == 3 && sp.contains("smartRelease"),
            "no rollback or new hold during steady plug-in");
        SmartCharge.step(c, snap(h + 22 * H, 47, true));
        settle();
        check(SmartCharge.active != null && SmartCharge.tonight(c).jit && !sp.contains("smartRelease"),
            "single window handoff to real charge");
        SmartCharge.skip(c);
        SmartCharge.step(c, snap(h + 22 * H + 5000, 47, true));
        settle();
        check(Arrays.equals(econ(), original) && SmartCharge.pending(sp) == 0,
            "single window restores original hours");
        SmartCharge.step(c, snap(h + 23*H, 47, false));
        SmartCharge.step(c, snap(h + 24*H, 47, true));
        settle();
        Snapshot live = snap(h + 24*H + 5000, 47, true);
        PlanStatus state = SmartCharge.live(c, live);
        check(state.waiting && DashView.titles(live, state)[0].equals("Smart Charging") && DashView.titles(live, state)[1].contains("Waiting until"),
            "live confirmed start shown on Charging");
        Monitor.chargeNotice("old limit",live,true);
        HevSource.f.put("TARGET_SOC_SLOW", 120);
        Snapshot changed = snap(h + 24*H + 10000, 47, true);
        Monitor.expireChargeNotice(changed,true);
        check(Monitor.notice == null && SmartCharge.live(c, changed).limitChanged,
            "changed limit clears old banner and flags mismatch");
        Monitor.notice("other notice");
        Monitor.expireChargeNotice(changed,false);
        check("other notice".equals(Monitor.notice), "unrelated notice survives");
        int sent = HevSource.sent.size();
        int[] manual = {22,0,6,0,0,0,0,0,3,0,0,0};
        HevSource.g.put("getLastEconomicChargeTime", manual.clone());
        SmartCharge.step(c, snap(h + 25*H, 47, true));
        SmartCharge.step(c, snap(h + 26*H, 47, false));
        settle();
        check(Arrays.equals(econ(),manual) && HevSource.sent.size() == sent && SmartCharge.pending(sp) == 0,
            "manual hours survive polling and unplug without corrective writes");
    }

    private static void holdLoop(Context c, Monitor.FileStore fs, int[] econ0, long h) throws Exception {
        // The car can drop its AC indication while changing schedules.
        SharedPreferences sp = c.getSharedPreferences("settings", 0);
        Monitor.place = "Home";
        sp.edit().putBoolean("smartOn", true).putBoolean("smartScheduled", true)
            .putInt("smartFallback", SmartCharge.HOLD).putFloat("smartKw", 7.2f).apply();
        SmartCharge.step(c, snap(h - H, 42, false));
        SmartCharge.step(c, snap(h, 42, true));
        settle();
        check(sp.contains("smartRelease") && econ()[8] == 3, "temporary hold armed before signal loss");
        int writes = HevSource.sent.size();
        String history = fs.read(Habits.LOG);
        for (int i = 1; i <= 3; i++) {
            SmartCharge.step(c, snap(h + i * 10000 - 5000, 42, false));
            settle();
            SmartCharge.step(c, snap(h + i * 10000, 42, true));
            settle();
        }
        check(HevSource.sent.size() == writes && sp.contains("smartRelease"),
            "AC signal flicker during hold sends no new writes, got " + (HevSource.sent.size() - writes));
        check(history.equals(fs.read(Habits.LOG)), "AC flicker never trains false plug events");
        Snapshot missing = snap(h + 35000, 42, false);
        missing.raw.remove("STD_CHA");
        SmartCharge.step(c, missing);
        SmartCharge.step(c, snap(h + 40000, 42, false));
        SmartCharge.step(c, snap(h + 90000, 42, false)); // sleep gap
        SmartCharge.step(c, snap(h + 91000, 42, false));
        SmartCharge.step(c, snap(h + 92000, 42, false));
        check(sp.getBoolean("evPlugged", false) && !sp.contains("smartBack") && HevSource.sent.size() == writes,
            "missing plug flag and sleep gap never confirm unplug");
        SmartCharge.step(c, snap(h + 93000, 42, false));
        settle();
        check(!sp.getBoolean("evPlugged", true) && !sp.contains("smartRelease")
            && Arrays.equals(econ(), econ0) && HevSource.sent.size() == writes + 1, "sustained unplug restores once");
        SmartCharge.step(c, snap(h + 115000, 42, true));
        settle();
        check(HevSource.sent.size() == writes + 2 && sp.contains("smartRelease") && SmartCharge.paused(c, "Home") == null,
            "one quick reconnect after a clean unplug immediately reapplies hold");
        SmartCharge.step(c, snap(h + 120000, 42, false));
        SmartCharge.step(c, snap(h + 125000, 42, false));
        settle();
        SmartCharge.step(c, snap(h + 130000, 42, true));
        settle();
        writes += 2;
        check(HevSource.sent.size() == writes + 1 && SmartCharge.paused(c, "Home") != null,
            "a second rapid re-arm breaks the cycle");
        SmartCharge.step(c, snap(h + H, 42, true));
        check(HevSource.sent.size() == writes + 1 && SmartCharge.pending(sp) == 0, "pause stays latched");
        SmartCharge.resume(c, "Home");
        SmartCharge.step(c, snap(h + H + 5000, 42, true));
        settle();
        check(sp.contains("smartRelease") && HevSource.sent.size() == writes + 2, "Resume explicitly allows the hold");
        SmartCharge.skip(c);
        SmartCharge.step(c, snap(h + H + 10000, 42, false));
        settle();
        check(Arrays.equals(econ(), econ0) && !sp.contains("smartRelease"), "Skip works during uncertain unplug");
    }

    private static void finish(Monitor.FileStore fs) {
        if (fails > 0) System.out.println("\ncommands.log:\n" + fs.read("commands.log"));
        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
