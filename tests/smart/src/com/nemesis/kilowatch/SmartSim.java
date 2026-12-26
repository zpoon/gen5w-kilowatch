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
        for (Thread x : Thread.getAllStackTraces().keySet()) if (x.isAlive() && (x.getName().equals("kilowatch-smart") || x.getName().equals("kilowatch-fullcharge"))) return true;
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

    /** stopping a charge and starting it again (CarWriter, ChargeSwitch) */
    static void stopStart(Context c, SharedPreferences sp) throws Exception {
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
        SmartCharge.step(c, snap(t + 60000, 45, false)); // unplugged meanwhile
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
        // the arrival line on the Charging page: short only when the car took everything
        check(Monitor.took(Arrays.asList("Charge limits set: AC 80%, DC 80%", "Charging current set: Maximum", "Off-peak hours set", "Battery conditioning on", "Departures set")),
            "arrival: the car took it all");
        check(!Monitor.took(Arrays.asList("Charge limits set: AC 80%, DC 80%", "Sent departures; the car shows Off / Off")) && !Monitor.took(new ArrayList<String>())
            && !Monitor.took(Arrays.asList("The EV service isn't answering: nothing sent.")), "arrival: anything else is spelled out");
        elsewhere(c, sp, t + 3 * D, econ0, dep0);
        asked(c, sp);
        stopStart(c, sp);
        carPower(c, sp);
        offered(c, sp);
        if (fails > 0) System.out.println("\ncommands.log:\n" + fs.read("commands.log"));
        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
