package com.nemesis.kilowatch;

import android.content.Context;
import android.graphics.Canvas;
import android.view.MotionEvent;

import com.nemesis.kilowatch.core.CarSource;
import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Snapshot;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * Draws every screen off-car (Java2D stand-ins for android.graphics) into PNGs, with a
 * made-up car built from values seen on a real one. tools/preview/run.sh <out dir>.
 */
public final class Preview {
    static final class Car implements CarSource {
        final Map<String, Integer> f = new HashMap<String, Integer>();
        final Map<String, int[]> g = new HashMap<String, int[]>();
        Car set(String k, int v) { f.put(k, v); return this; }
        public Integer flag(String n) { return f.get(n); }
        public int[] group(String n) { return g.get(n); }
    }

    /** READY, with the car's power readings; i: how far into a drive of about 13 miles */
    static Snapshot energy(int kw, int climate, int heat, int i, long t) {
        return Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0).set("STD_CHA", 0).set("EV_RDY", 1)
            .set("HEV_CANDB_GEN", 2).set("MCU_MG1PWRAVNKWVAL", (kw / 3) & 1023).set("MCU_MG2PWRAVNKWVAL", (kw - kw / 3) & 1023)
            .set("DATC_CLMTPWRCNSMPTN_W", climate).set("PWR_OTHER_ECU", 31 + (i * 7) % 5).set("DATC_BATTERYCOMPPWRCON_W", 0).set("XEV_BATHEATPWRMONCON_W", heat)
            .set("MCU_MG1MOTPOWER_WH", i * 8).set("MCU_MG2MOTPOWER_WH", i * 18).set("DATC_CLMTPWRSUM_W", i * 4).set("LDC_LOADPWRSUMVAL", i / 9)
            .set("MCU_MG1GENPOWER_WH", i * 2).set("MCU_MG2GENPOWER_WH", i * 5).set("XEV_BATHEATPWRSUM_WH", 0).set("DATC_BATTERYPOWSUM_WH", 0).set("ODOMETER", 123000 + i * 209 / 125).set("XEV_MIN_BATT_TEMP", 18), t);
    }

    static Car ac() {
        Car c = new Car().set("DISPLAY_SOC", 126).set("TARGET_SOC_SLOW", 160).set("TARGET_SOC_QUICK", 180).set("BMS_EVENERGYCAPA", 38700)
            .set("CHG_STS", 1).set("STD_CHA", 1).set("OBC_ACPWRDIS", 66).set("CHARGING_INTEGRATED_REM_TIME", 135).set("ELECTRIC_DTE", 180)
            .set("DTE_SLOW_CHARGER_SOC", 370).set("TRIP_UNIT", 2).set("EV_RDY", 0).set("VCMS_CHGINCURRMODSTA", 1).set("EV_BATTERYCONDITIONING", 1).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 9)
            .set("VCMS_V2L_EST_DISCHG_RMNTIME", 65535).set("VCU_DTE_V2L_VAL", 65535).set("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", 40).set("VCMS_CHGSTOP_STA", 255);
        c.g.put("getLastEconomicChargeTime", new int[] { 23, 0, 7, 0, 22, 0, 8, 3, 2, 0, 0, 0 });
        c.g.put("getLastDepartTimeNClimateSet", new int[] { 7, 3, 1, 1, 1, 1, 1, 0, 0, 1, 9, 0, 0, 0, 0, 0, 0, 1, 1, 0, 1, 20, 1, 0, 0, 22, 1, 1 });
        return c;
    }

    public static void main(String[] a) {
        try { run(a); } catch (Throwable e) { e.printStackTrace(); System.out.println("FAIL the preview stopped"); System.exit(1); }   // or its other threads keep it waiting for ever
    }

    static void run(String[] a) throws Exception {
        DashView.animations = false;   // each screen drawn once, as it settles
        // KW_HW=1 (kw.hw): draw as the head unit's GPU renderer does (the default on the car): glows as halos
        if (System.getProperty("kw.hw") != null) android.graphics.Canvas.hardware = true;
        File out = new File(a[0]);
        out.mkdirs();
        Context ctx = new Context();
        for (File f : ctx.getFilesDir().listFiles()) f.delete();
        Sessions ss = new Sessions(new Monitor.FileStore(ctx.getFilesDir()));
        Monitor.sessions = ss;
        long now = System.currentTimeMillis(), day = 86400000L, min = 60000;
        // a few past sessions
        // the last field: the odometer in tenths of a mile while it charged (about 3.4 mi/kWh between charges)
        String[][] past = { { "9", "ac", "Home", "1523400" }, { "6", "dc", "", "1525300" }, { "4", "ac", "Home", "1525430" }, { "2", "ac", "Work", "1526630" } };
        for (String[] x : past) {
            long t0 = now - Integer.parseInt(x[0]) * day;
            ss.place = x[2];
            // the one 4 days ago charged at Home from 3:30 PM: free from solar until 5 PM, $0.14 after
            ss.where = ""; ss.whereRate = Float.NaN; ss.whereTou = null;
            if (x[0].equals("4")) {
                java.util.Calendar k = java.util.Calendar.getInstance(); k.setTimeInMillis(t0);
                k.set(java.util.Calendar.HOUR_OF_DAY, 15); k.set(java.util.Calendar.MINUTE, 30); t0 = k.getTimeInMillis();
                com.nemesis.kilowatch.core.TimeOfUse solar = new com.nemesis.kilowatch.core.TimeOfUse();
                solar.on = true; solar.start = 9 * 60; solar.end = 17 * 60; solar.rate = 0;
                ss.where = "Home"; ss.whereRate = 0.14f; ss.whereTou = solar;
            }
            boolean dc = x[1].equals("dc");
            for (int i = 0; i <= (dc ? 30 : 180); i++) {
                Car c = ac().set("DISPLAY_SOC", (dc ? 40 : 90) + i * (dc ? 4 : 1) / 2).set("ODOMETER", Integer.parseInt(x[3]));
                if (dc) c.set("FAST_CHARGING", 1).set("STD_CHA", 0).set("OBC_ACPWRDIS", 0).set("VCRM_QCKCHRGPWR_CUSTOM", (int) (2300 - i * 40));
                ss.update(Decoder.decode(c, t0 + i * min));
            }
            ss.update(Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0), t0 + 200 * min));
        }
        ss.place = "Home";

        DashView v = new DashView(ctx);
        Snapshot s = Decoder.decode(ac(), now);
        Monitor.latest = s;
        for (int i = 0; i < 20; i++) ss.update(Decoder.decode(ac().set("DISPLAY_SOC", 106 + i), now - (20 - i) * min));
        Monitor.latest = Decoder.decode(ac(), now);

        Monitor.lat = 40.7128; Monitor.lon = -74.0060; Monitor.accuracy = 8; Monitor.fixTime = System.currentTimeMillis();
        Monitor.notice("At Home · settings sent");
        v.newsDue = false;   // the What's new card only in its own shot (15)
        shot(v, out, "1-charging"); themed(v, out, "charging"); cars(v, out, "charging");
        // with the car's top bar showing: the view is shorter (the bar's height here is a guess)
        v.height = 637; shot(v, out, "0-with-top-bar"); v.height = 720;
        // fast charging (DC): 231 kW, 38% to an 80% DC limit
        String keep = Monitor.notice;
        Monitor.notice = null;
        Monitor.latest = Decoder.decode(ac().set("FAST_CHARGING", 1).set("STD_CHA", 0).set("OBC_ACPWRDIS", 0)
            .set("VCRM_QCKCHRGPWR_CUSTOM", 2310).set("VCRM_QCHCHRGRMNTIMEVALCUSTOM", 14).set("DISPLAY_SOC", 76)
            .set("TARGET_SOC_QUICK", 160).set("ELECTRIC_DTE", 109).set("DTE_QUICK_CHARGER_SOC", 370).set("XEV_MIN_BATT_TEMP", 31), now);
        Monitor.latest.powerKw = 231; Monitor.latest.powerEstimated = true;   // as Monitor's DcRate would give it
        {   // a fast charge as it comes and goes, a night on AC, and one that has just begun: the power graph
            Sessions keep1 = Monitor.sessions; Snapshot keep2 = Monitor.latest;
            File dir = new File(ctx.getFilesDir(), "graphs"); dir.mkdirs(); for (File f : dir.listFiles()) f.delete();
            Monitor.sessions = new Sessions(new Monitor.FileStore(dir));
            for (int i = 0; i <= 28; i++) {
                double m = i / 2.0; float kw = (float) (m < 1 ? 60 + 150 * m : m < 8 ? 212 + 3 * m : m < 10 ? 236 - 25 * (m - 8) : 186 - 2 * (m - 10));
                Snapshot q = Decoder.decode(ac().set("FAST_CHARGING", 1).set("STD_CHA", 0).set("OBC_ACPWRDIS", 0).set("DISPLAY_SOC", 76 + i * 2).set("TARGET_SOC_QUICK", 160)
                    .set("VCRM_QCHCHRGRMNTIMEVALCUSTOM", 6).set("ELECTRIC_DTE", 109 + i * 2).set("DTE_QUICK_CHARGER_SOC", 370).set("XEV_MIN_BATT_TEMP", 31), now - (28 - i) * 30000L);
                q.powerKw = kw; q.powerEstimated = false; Monitor.sessions.update(q); Monitor.latest = q;
            }
            { float km = Monitor.latest.rangeKm; Monitor.latest.rangeKm = Float.NaN; Monitor.notice("Away from your places \u00b7 nothing to change"); shot(v, out, "11c-fast-charging-no-range"); Monitor.notice = null; Monitor.latest.rangeKm = km; }
            { long k = android.os.SystemClock.now; android.os.SystemClock.now = k / 8000 * 8000 + 1000; shot(v, out, "11b-fast-charging-graph"); android.os.SystemClock.now += 4000; shot(v, out, "11i-range-added"); SmartCharge.showTonight(com.nemesis.kilowatch.core.Tonight.build("Home", now - 3600000L, 38, 80, 65, 77.4f, 10.3f, now + 9 * 3600000L, null, null, java.util.TimeZone.getDefault())); shot(v, out, "11j-charging-with-a-plan"); SmartCharge.showTonight(null); android.os.SystemClock.now = k; }
            if (System.getProperty("kw.anim") != null) { File fr = new File(out, "bar"); fr.mkdirs(); long t0 = android.os.SystemClock.now; for (int i = 0; i < 52; i++) { android.os.SystemClock.now = t0 + i * 50; shot(v, fr, String.format("f%02d", i)); } android.os.SystemClock.now = t0; } v.height = 637; shot(v, out, "tb-fast-charging-graph"); v.height = 720;
            {   // the ccNC checkbox: only with ccNC there, and what a tap does
                android.content.SharedPreferences lq = v.getContext().getSharedPreferences("settings", 0);
                int pg = v.page, sc = v.section; v.page = 3; v.section = 0; v.listY = 0;
                shot(v, out, "8a-settings-without-ccnc"); say("without ccNC: no checkbox", !shows(v, "Look like ccNC"));
                android.content.pm.PackageManager pm = v.getContext().packages; v.getContext().packages = new android.content.pm.PackageManager();
                android.content.pm.PackageManager.ccnc = true; android.os.SystemClock.now += 31000;
                shot(v, out, "8a-settings-ccnc-unread"); say("ccNC there, its theme not read: it says so", shows(v, "ccNC's theme can't be read right now"));
                lq.edit().putString("ccncTheme", "nebula").apply(); v.look(); final int[] told = { 0 }; v.lookChanged = new Runnable() { public void run() { told[0]++; } };
                tapOn(v, "Look like ccNC"); say("unticked: Kilowatch's own look, the window made again", CcncLook.now == null && !CcncLook.wanted(v.getContext()) && told[0] == 1);
                shot(v, out, "8a-settings-ccnc-off"); say("the box is still there to go back", shows(v, "Look like ccNC") && shows(v, "Full screen, with its bars, theme and font"));
                tapOn(v, "Look like ccNC"); say("ticked: ccNC's look again", CcncLook.now != null && told[0] == 2);
                lq.edit().remove("ccncTheme").remove("ccncLook").apply(); CcncLook.show(v.getContext()); v.restyle(); v.lookChanged = null; v.listY = 0; v.page = pg; v.section = sc;
                v.getContext().packages = pm;
                android.content.pm.PackageManager.ccnc = false; android.os.SystemClock.now += 31000;
            }
            {   // the kinds of pop-up (core/Say), each as it comes
                String[][] w = { { "Kilowatch: Charging started again after the stop." }, { "Charge limits set: AC 80%, DC 100%", "Off-peak hours set" }, { "Sent charge limits AC 87%, DC 80%; the car now shows AC 90%, DC 80%" }, { "The EV service isn't answering: nothing sent." } };
                Monitor.said = new Object[] { com.nemesis.kilowatch.core.Say.INFO, w[0][0] }; shot(v, out, "29-pop-info"); say("said while Kilowatch is open: its own pop-up", "Charging started again after the stop.".equals(v.popupTitle) && Monitor.said == null); v.popupTitle = null;
                for (int i = 1; i < 4; i++) { v.show(i == 1 ? "Home" : "Charge limits", java.util.Arrays.asList(w[i]), 5000); shot(v, out, "29-pop-" + (i == 1 ? "done" : i == 2 ? "notice" : "error")); say("pop-up kind " + i, v.popupKind == i); v.popupTitle = null; }
                Monitor.said = new Object[] { com.nemesis.kilowatch.core.Say.NOTICE, "Kilowatch: The Battery Conditioning setting was turned off. You can turn it back on when you park." }; shot(v, out, "29-pop-notice-long"); v.popupTitle = null;
                Monitor.said = new Object[] { com.nemesis.kilowatch.core.Say.INFO, "Kilowatch: Cold battery (43\u00b0F): this charge may be slow. Next time, start preconditioning about 45 minutes before." }; shot(v, out, "31-cold-fast-charge"); v.popupTitle = null;
                Monitor.said = new Object[] { com.nemesis.kilowatch.core.Say.INFO, "Kilowatch: Cold battery (43\u00b0F): this charge may be slow. Next time, turn on the Battery Conditioning setting and precondition first." }; shot(v, out, "31-cold-setting-off"); v.popupTitle = null;
            }
            {   // battery conditioning found off at a start (KeepConditioning)
                long was = Monitor.latest.time; Monitor.latest.time = System.currentTimeMillis();
                Monitor.keep = new com.nemesis.kilowatch.core.KeepConditioning(true); Monitor.keep.open = true;
                shot(v, out, "28-conditioning-off"); tapOn(v, "Yes, leave it off"); draw(v); say("left off: the question is gone", !Monitor.keep.open && !Monitor.keep.wanted);
                Integer bc = Monitor.latest.raw.put("EV_BATTERYCONDITIONING", 2);   // on already: nothing goes out from here
                Monitor.keep.open = true; draw(v); tapOn(v, "Turn it on and keep it on"); say("kept on: the switch is on", ctx.getSharedPreferences("settings", 0).getBoolean("keepConditioning", false) && Monitor.keep.wanted && !Monitor.keep.open);
                ctx.getSharedPreferences("settings", 0).edit().remove("keepConditioning").remove("keepWanted").apply(); Monitor.keep = null; v.popupTitle = null; if (bc == null) Monitor.latest.raw.remove("EV_BATTERYCONDITIONING"); else Monitor.latest.raw.put("EV_BATTERYCONDITIONING", bc); Monitor.latest.time = was;
            }
            {   // the parked car woken again and again (Wakes)
                long was = Monitor.latest.time; Monitor.latest.time = System.currentTimeMillis();
                long n = Monitor.latest.time;
                Monitor.wakes = new com.nemesis.kilowatch.core.Wakes((n - 9 * 3600000L) + ";" + n + ";0;58;1;1;59.0;5.5;");
                shot(v, out, "30-woken"); tapOn(v, "OK"); draw(v); say("woken: seen", Monitor.wakes != null && !Monitor.wakes.open);
                Monitor.wakes = new com.nemesis.kilowatch.core.Wakes((n - 9 * 3600000L) + ";" + n + ";0;58;1;1;NaN;0.0;"); shot(v, out, "30-woken-no-drop"); tapOn(v, "Don't warn me again");
                say("woken: not again", Monitor.wakes == null && !ctx.getSharedPreferences("settings", 0).getBoolean("wakeWarn", true));
                ctx.getSharedPreferences("settings", 0).edit().remove("wakeWarn").remove("wakes").apply(); Monitor.latest.time = was;
            }
            {   // what this charge costs, asked at the charger: the running charge itself, as on a car, so the sheet and the page agree
                Sessions.Session x = Monitor.sessions.current(); long was = Monitor.latest.time;
                Monitor.latest.time = System.currentTimeMillis(); ChargeCost.reload();
                com.nemesis.kilowatch.core.CostAsk q = ChargeCost.ask(v.getContext()); q.asking = q.at = x.start; q.lat = q.lon = 1;
                shot(v, out, "27-cost-ask"); say("the question is there for the charge that's running, a fast one", v.costOf == x && x.fast() && Monitor.latest.state == Snapshot.State.DC);
                tapOn(v, "Per hour"); shot(v, out, "27-cost-hour"); tapOn(v, "Total paid"); shot(v, out, "27-cost-total"); tapOn(v, "Free"); shot(v, out, "27-cost-free"); say("choosing changes nothing yet", Float.isNaN(x.rate) && v.costOf == x);
                tapOn(v, "Save"); say("saved: priced, and gone", x.rate == 0 && x.cost == 0 && v.costOf == null);
                ChargeCost.perKwh(ctx, x, 0.56f); shot(v, out, "27-price-saved");
                tapOn(v, "Price saved \u00b7 $0.56/kWh"); draw(v); say("a saved price opens again to change it", v.costOf == x && v.payRate == 0.56f);
                v.payRate = 0.61f; tapOn(v, "Save"); say("and is saved anew for next time", v.costOf == null && ChargeCost.says(ctx, x).equals("Price saved \u00b7 $0.61/kWh"));
                ChargeCost.perHour(ctx, x, 20); shot(v, out, "27-price-hour"); say("an hour's price is saved too", ChargeCost.says(ctx, x).equals("Price saved \u00b7 $20.00/hour"));
                ChargeCost.total(ctx, x, 12.5f); shot(v, out, "27-price-paid"); Monitor.sessions.price(x.start, Float.NaN, Float.NaN); shot(v, out, "27-price-add");
                ChargeCost.forget(v.getContext()); ChargeCost.reload(); v.costOf = null; Monitor.latest.time = was; Monitor.sessions.price(x.start, Float.NaN, Float.NaN);
            }
            {   // the limit dragged: 80 % is at 148 + 17.2 x 80
                android.content.SharedPreferences sp = ctx.getSharedPreferences("settings", 0); boolean may = sp.getBoolean("allowChanges", true); sp.edit().putBoolean("allowChanges", true).apply();
                float at80 = 1524, z = 17.2f; Snapshot q = Monitor.latest;
                shot(v, null, null); v.onTouchEvent(new MotionEvent(at80 + 9, 620, MotionEvent.ACTION_DOWN));
                v.onTouchEvent(new MotionEvent(at80 + 9 + z * 11, 560, MotionEvent.ACTION_MOVE)); say("dragging the limit: steps of 1", v.limitDrag == 91); shot(v, out, "11d-limit-dragged");
                v.onTouchEvent(new MotionEvent(300, 620, MotionEvent.ACTION_MOVE)); say("never to or under the level now", v.limitDrag == com.nemesis.kilowatch.core.ReadyBy.lowest(Monitor.latest.soc) && v.limitDrag > Monitor.latest.soc); shot(v, out, "11e-limit-dragged-low");
                v.onTouchEvent(new MotionEvent(1919, 620, MotionEvent.ACTION_MOVE)); say("nor over 100", v.limitDrag == 100); shot(v, out, "11f-limit-dragged-full");
                v.onTouchEvent(new MotionEvent(at80 + 9 + 4, 620, MotionEvent.ACTION_MOVE)); v.onTouchEvent(new MotionEvent(at80 + 9 + 30, 620, MotionEvent.ACTION_UP)); boolean rolled = v.limitAsk < 0; v.onTouchEvent(new MotionEvent(at80 + 9, 620, MotionEvent.ACTION_DOWN)); v.onTouchEvent(new MotionEvent(at80 + 9 + 12, 620, MotionEvent.ACTION_MOVE)); v.onTouchEvent(new MotionEvent(at80 + 9 + 12, 620, MotionEvent.ACTION_UP)); say("a resting finger, or one rolling off, changes nothing", rolled && v.limitAsk < 0); say("let go where it was: nothing sent", v.limitDrag < 0 && v.limitAsk < 0 && v.popupTitle == null);
                v.onTouchEvent(new MotionEvent(at80, 620, MotionEvent.ACTION_DOWN)); v.onTouchEvent(new MotionEvent(at80 + z * 10, 620, MotionEvent.ACTION_MOVE)); v.onTouchEvent(new MotionEvent(at80 + z * 10, 620, MotionEvent.ACTION_CANCEL)); say("a cancelled drag sends nothing", v.limitDrag < 0 && v.limitAsk < 0 && v.popupTitle == null);
                v.onTouchEvent(new MotionEvent(at80, 620, MotionEvent.ACTION_DOWN)); Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("STD_CHA", 0), now); shot(v, null, null);
                v.onTouchEvent(new MotionEvent(at80 + z * 10, 620, MotionEvent.ACTION_UP)); say("unplugged under the finger: nothing sent", v.limitDrag < 0 && v.limitAsk < 0 && v.popupTitle == null); Monitor.latest = q;
                { v.limitAsk = 100; v.ask = DashView.LIMIT; shot(v, out, "11j-limit-100"); v.limitAsk = 87; v.ask = DashView.LIMIT; shot(v, out, "11k-limit-87"); v.limitAsk = -1; v.ask = DashView.NONE; }
                sp.edit().putBoolean("allowChanges", false).apply(); shot(v, out, "11g-limit-fixed"); v.onTouchEvent(new MotionEvent(at80, 620, MotionEvent.ACTION_DOWN)); say("changes off: it doesn't move", v.limitDrag < 0); v.onTouchEvent(new MotionEvent(at80, 620, MotionEvent.ACTION_UP)); sp.edit().putBoolean("allowChanges", true).apply();
                shot(v, null, null); v.onTouchEvent(new MotionEvent(at80, 620, MotionEvent.ACTION_DOWN)); v.onTouchEvent(new MotionEvent(at80 + z * 10, 620, MotionEvent.ACTION_MOVE)); v.onTouchEvent(new MotionEvent(at80 + z * 10, 620, MotionEvent.ACTION_UP));
                say("let go at 90: asked, nothing sent", v.limitAsk == 90 && v.popupTitle == null); shot(v, out, "11h-limit-ask"); v.height = 637; v.ask = DashView.LIMIT; v.limitAsk = 90; shot(v, out, "tb-limit-ask"); v.height = 720; v.ask = DashView.LIMIT; v.limitAsk = 90;   // the other looks' pictures drop it, as they have no such bar
                tapOn(v, "Cancel"); say("Cancel: as it was", v.limitAsk < 0 && v.popupTitle == null);
                for (int k = 0; k < 3; k++) {
                    shot(v, null, null); v.onTouchEvent(new MotionEvent(at80, 620, MotionEvent.ACTION_DOWN)); v.onTouchEvent(new MotionEvent(at80 + z * 10, 620, MotionEvent.ACTION_MOVE)); v.onTouchEvent(new MotionEvent(at80 + z * 10, 620, MotionEvent.ACTION_UP));
                    if (k == 0) { android.os.SystemClock.now += 16000; shot(v, null, null); say("not answered for 15 s: as it was", v.limitAsk < 0); }
                    else if (k == 1) { shot(v, null, null); v.page = 1; shot(v, null, null); v.page = 0; shot(v, null, null); say("gone to another page: as it was", v.limitAsk < 0); }
                }
                tapOn(v, "Set to 90%"); say("confirmed: sent once", "Limit 90%".equals(v.popupTitle) && v.limitAsk < 0); Thread.sleep(400); v.popupTitle = null; android.os.SystemClock.now += 13000;
                {   // and between ccNC's bars, where the bar is higher up: 80 % is at 44 + 18.32 x 80
                    CcncLook.Theme t = CcncLook.builtIn("nebula", 0); t.picture = sky(false); CcncLook.use(t); v.restyle(); float c80 = 1509.6f, cz = 18.32f;
                    shot(v, null, null); v.onTouchEvent(new MotionEvent(c80, 552, MotionEvent.ACTION_DOWN)); v.onTouchEvent(new MotionEvent(c80 + cz * 10, 552, MotionEvent.ACTION_MOVE)); boolean on = v.limitDrag == 90;
                    v.onTouchEvent(new MotionEvent(c80 + cz * 10, 552, MotionEvent.ACTION_UP)); say("ccNC look: dragged and asked", on && v.limitAsk == 90 && v.popupTitle == null); shot(v, out, "24-limit-ask");
                    v.back(); say("ccNC look: back leaves it as it was", v.limitAsk < 0 && v.page == 0);
                    CcncLook.use(null); v.restyle();
                }
                {   // on AC: the speed, and a finish time
                    Snapshot fast = Monitor.latest; Monitor.latest = Decoder.decode(ac(), now); Monitor.sessions = keep1; shot(v, null, null);
                    tapOn(v, "100% current \u203a"); say("the kW opens the charging speed", v.ask == DashView.SPEED && v.popupTitle == null); shot(v, out, "1m-speed"); v.ask = DashView.SPEED;
                    tapOn(v, "100%"); say("the one it has: nothing sent", v.ask == DashView.NONE && v.popupTitle == null);
                    tapOn(v, "100% current \u203a"); tapOn(v, "90%"); say("another: sent once", "90% current".equals(v.popupTitle) && v.ask == DashView.NONE); Thread.sleep(400); v.popupTitle = null; android.os.SystemClock.now += 13000;
                    tapOn(v, "Time left"); say("the handle follows at once", v.limitAsk > 63); long first = v.readyAt; say("Time left opens Ready by", v.ask == DashView.TIME && v.popupTitle == null);
                    shot(v, out, "1n-ready-by"); v.ask = DashView.TIME; shot(v, null, null);
                    v.readyAt = Monitor.latest.time + 135 * 60000L; v.limitAsk = 80; shot(v, out, "1p-ready-by-as-it-is"); v.ask = DashView.TIME; shot(v, null, null);
                    int l0 = v.limitAsk; float hx = 148 + 17.2f * l0;
                    v.onTouchEvent(new MotionEvent(hx, 620, MotionEvent.ACTION_DOWN)); v.onTouchEvent(new MotionEvent(hx + 180, 620, MotionEvent.ACTION_MOVE)); say("dragging moves the time, in whole steps", v.readyAt > first && v.readyAt / 60000 % 5 == 0 && v.limitDrag > l0); shot(v, out, "1o-ready-by-dragged"); v.ask = DashView.TIME;
                    v.onTouchEvent(new MotionEvent(hx + 180, 620, MotionEvent.ACTION_UP)); shot(v, null, null); int l1 = v.limitAsk; say("let go: asked, nothing sent", v.ask == DashView.TIME && l1 > l0 && v.popupTitle == null);
                    tapOn(v, "Set to " + l1 + "%"); say("confirmed: that limit, once", ("Limit " + l1 + "%").equals(v.popupTitle)); Thread.sleep(400); v.popupTitle = null; android.os.SystemClock.now += 13000;
                    tapOn(v, "Time left"); android.os.SystemClock.now += 16000; shot(v, null, null); say("Ready by, not answered: gone", v.ask == DashView.NONE);
                    Monitor.latest = fast; tap(v, 1750, 170); say("no speed to choose on DC", v.ask == DashView.NONE);
                    CcncLook.Theme t = CcncLook.builtIn("nebula", 0); t.picture = sky(false); Monitor.latest = Decoder.decode(ac(), now); CcncLook.use(t); v.restyle();
                    tapOn(v, "100% current \u203a"); shot(v, out, "24-speed"); tapOn(v, "Cancel"); tapOn(v, "Time left"); shot(v, out, "24-ready-by"); tapOn(v, "Cancel"); say("ccNC look: both close again", v.ask == DashView.NONE); CcncLook.use(null); v.restyle();
                    Monitor.latest = fast; Monitor.sessions = new Sessions(new Monitor.FileStore(dir));
                }
                sp.edit().putBoolean("allowChanges", may).apply();
            }
            Monitor.latest.derated = true; shot(v, out, "11c-fast-charging-held-back");
            for (File f : dir.listFiles()) f.delete();
            Monitor.sessions = new Sessions(new Monitor.FileStore(dir));
            for (int i = 0; i <= 960; i++) Monitor.sessions.update(Monitor.latest = Decoder.decode(ac().set("DISPLAY_SOC", 40 + i / 8).set("OBC_ACPWRDIS", i > 900 ? 66 - (i - 900) / 2 : 66 + (i * 7 % 3) - 1), now - (960 - i) * 30000L));
            shot(v, out, "1j-charging-all-night");
            for (File f : dir.listFiles()) f.delete();
            Monitor.sessions = new Sessions(new Monitor.FileStore(dir));
            Monitor.sessions.update(Monitor.latest = Decoder.decode(ac(), now)); shot(v, out, "1k-charging-just-begun");
            Monitor.sessions = keep1; Monitor.latest = keep2;
        }
        shot(v, out, "11-fast-charging"); { boolean hw0 = android.graphics.Canvas.hardware; android.graphics.Canvas.hardware = true; shot(v, out, "11-fast-charging-hw"); android.graphics.Canvas.hardware = hw0; }
        // parked on a cold morning, the car conditioning the battery (its indicator on)
        Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0).set("STD_CHA", 0).set("EV_RDY", 1).set("EV_BATTERYCONDITIONING", 2)
            .set("BCM_BATTCONDINDSTA", 1).set("XEV_MIN_BATT_TEMP", 3).set("XEV_BATHEATPWRMONCON_W", 42), now);
        PrecondControl.state.startC = -2; PrecondControl.state.lastC = 3;   // warmed from -2 C to 3 C in 9 minutes
        PrecondControl.state.startAt = 0; PrecondControl.state.lastAt = PrecondControl.state.seenAt = 9 * 60000; PrecondControl.state.firstC = -1; PrecondControl.state.firstAt = 3 * 60000;
        shot(v, out, "12-conditioning"); { boolean hw0 = android.graphics.Canvas.hardware; android.graphics.Canvas.hardware = true; shot(v, out, "12-conditioning-hw"); android.graphics.Canvas.hardware = hw0; }
        if (System.getProperty("kw.anim") != null) {   // frames of the warming animation (tools/preview/run.sh anim)
            File fr = new File(out, "anim");
            fr.mkdirs();
            long t0 = android.os.SystemClock.now;
            for (int i = 0; i < 60; i++) {
                android.os.SystemClock.now = t0 + i * 80;
                shot(v, fr, String.format("f%02d", i));
            }
            android.os.SystemClock.now = t0;
        }
        // parked and READY on a cold morning, conditioning switched on but not running: the button is suggested
        Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0).set("STD_CHA", 0).set("EV_RDY", 1)
            .set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 4), now);
        shot(v, out, "13-cold-suggest");
        // a week of drives, then the Energy page's drive under way
        {
            Monitor.FileStore fs = new Monitor.FileStore(ctx.getFilesDir());
            StringBuilder db = new StringBuilder();
            String[][] w = { { "Home", "Work", "21.4", "18" }, { "Work", "Home", "21.6", "26" }, { "Home", "", "6.2", "31" }, { "", "Home", "6.4", "20" } };
            float odo = 11800, soc = 90;
            for (int i = 0; i < 24; i++) {
                String[] x = w[i % 4]; float km = Float.parseFloat(x[2]); int cl = Integer.parseInt(x[3]) + (i / 4) * 3;
                int m = (int) (km * (150 + (i * 13) % 25)), c0 = (int) (km * cl), e0 = (int) (km * 9), b0 = i % 7 == 6 ? 700 : 0;
                float use = (m + c0 + e0 + b0) / 774f;
                long at = now - (24 - i) * 6 * 3600000L;
                db.append(at).append(',').append(at + (long) (km * 95000)).append(',').append(odo).append(',').append(odo + km).append(',').append(soc).append(',')
                    .append(soc - use).append(',').append(m).append(',').append(c0).append(',').append(e0).append(',').append(b0).append(",").append(6 - i / 3).append(",0.1420,").append(x[0]).append(',').append(x[1]).append(style(km, m, i, i == 23 ? 1 : 0)).append('\n');
                odo += km + 0.0f; soc -= use; if (soc < 30) soc = 90;
            }
            fs.write(com.nemesis.kilowatch.core.Drives.LOG, db.toString());
            Monitor.drives = new com.nemesis.kilowatch.core.Drives(fs);
        }
        // the Energy page: driving, regen, parked and heating the battery, no readings
        v.page = 4; shot(v, out, "16d-energy-no-readings");
        for (int i = 0; i <= 125; i++) {
            double q = i / 125.0;
            int kw = (int) Math.round(i < 8 ? 0 : 17 + 13 * Math.sin(q * 21) + 11 * Math.sin(q * 47 + 1) - (i % 31 < 5 ? 34 : 0));
            if (i > 120) kw = 18;
            Monitor.latest = energy(kw, 62 + (int) (26 * Math.cos(q * 5) + 6 * Math.sin(q * 40)), 0, i, now - (125 - i) * 5000L);
            Monitor.latest.batteryWh = i * 34 / 1000 * 1000;   // the car's own total, in whole kWh
            Monitor.drives.update(Monitor.latest, i < 5 ? "Home" : "", 0.142f);
            Monitor.power.add(Monitor.latest);
            Monitor.ride.update(Monitor.latest, 48.8f);
        }
        shot(v, out, "16-energy"); themed(v, out, "energy"); cars(v, out, "energy"); v.height = 637; shot(v, out, "tb-energy"); v.height = 720;
        { boolean hw0 = android.graphics.Canvas.hardware; android.graphics.Canvas.hardware = true; shot(v, out, "16-energy-hw"); android.graphics.Canvas.hardware = hw0; }
        {   // a tap on the chart: this drive, then its efficiency, and back; and the range when it won't be reached
            com.nemesis.kilowatch.core.Ride plain = Monitor.ride; Monitor.ride = new com.nemesis.kilowatch.core.Ride();
            double wh = 0, gone = 0;   // town, a hill down, the highway, town again: 13 mi in 32 minutes
            for (int i = 0; i <= 384; i++) {
                double q = i / 384.0, kmh = q < 0.25 ? 28 : q < 0.32 ? 45 : q < 0.7 ? 62 : 24, kw = 1.9 + (q < 0.25 ? 6 : q < 0.32 ? -9 : q < 0.7 ? 10 + 5 * Math.sin(q * 60) : 2.6) + (kmh < 40 ? 4 * Math.sin(i * 0.23) : 0) + (i < 40 ? 2.5 : 0);
                Snapshot one = energy(18, 62, 0, 125, now - (384 - i) * 5000L);
                one.odoKm = (float) (Math.floor((12000 + gone) * 10) / 10); one.driveWh = new float[] { (float) wh * 0.75f, (float) (wh * 0.05 + i), i * 0.4f, 0, (float) wh * 0.1f };
                Monitor.ride.update(one, 48.8f); gone += kmh / 720; wh += kw / 0.72;
            }
            tap(v, 1500, 640); say("a tap on the chart goes on to the drive", DashView.energyView == 1); shot(v, out, "16j-energy-this-drive"); themed(v, out, "energy-drive");
            tap(v, 400, 640); shot(v, out, "16k-energy-efficiency"); themed(v, out, "energy-efficiency");
            { Snapshot mi = Monitor.latest; Monitor.latest = energy(18, 75, 0, 125, now); Monitor.latest.driveWh = mi.driveWh; Monitor.latest.miles = false; shot(v, out, "16k-energy-efficiency-km"); Monitor.latest = mi; }
            Monitor.ride.atRate = 252; shot(v, out, "16l-energy-range"); themed(v, out, "energy-range"); Monitor.ride.atRate = Float.NaN;
            tap(v, 400, 640); say("and back to the last ten minutes", DashView.energyView == 0);
            com.nemesis.kilowatch.core.Ride was = Monitor.ride; Monitor.ride = new com.nemesis.kilowatch.core.Ride(); DashView.energyView = 1; shot(v, out, "16m-energy-drive-starting"); DashView.energyView = 0; Monitor.ride = plain;
        }
        {   // creeping about in a car park, then parked: frames 0, 3, 6 and 12 s apart must show the same past (a car's video, 2026-12-24)
            com.nemesis.kilowatch.core.Power keepPower = new com.nemesis.kilowatch.core.Power();
            java.util.Random rnd = new java.util.Random(5);
            for (int i = 0; i <= 492; i++) {
                int kw = i > 40 && i < 130 ? (rnd.nextInt(5) == 0 ? 8 + rnd.nextInt(18) : rnd.nextInt(8) == 0 ? -9 : 0) : 0;
                keepPower.add(Monitor.latest = energy(kw, 27 + i / 40, 0, 125, now + i * 1000L));
                if (i == 480 || i == 483 || i == 486 || i == 492) { { com.nemesis.kilowatch.core.Power was = Monitor.power; Monitor.power = keepPower; shot(v, out, "16e-energy-parked-" + (i - 480)); Monitor.power = was; } }
            }
        }
        {   // the first two miles: what it used, no mi/kWh yet
            com.nemesis.kilowatch.core.Drives keepD = Monitor.drives, d = Monitor.drives = new com.nemesis.kilowatch.core.Drives(new Monitor.FileStore(new java.io.File(ctx.getFilesDir(), "first")));
            float at1 = 0, from = Float.NaN;
            for (int i = 0; i <= 40; i++) {
                Monitor.latest = energy(18, 62, 0, i, now + i * 5000L); d.update(Monitor.latest, "", 0.142f);
                android.graphics.Audit.start(); v.onDraw(new Canvas(new BufferedImage(v.width, v.height, BufferedImage.TYPE_INT_ARGB)));
                boolean eff = android.graphics.Audit.where("mi/kWh") != null;
                if (!eff) at1 = d.km() / 1.609344f; else if (Float.isNaN(from)) from = d.km() / 1.609344f;
                if (!eff && at1 > 1.7f) shot(v, out, "16n-energy-first-miles");
            }
            say("mi/kWh from 2 miles: none at " + at1 + ", there at " + from, at1 < 2 && at1 > 1.7f && from >= 2 && from < 2.3f);
            Monitor.drives = keepD;
        }
        {   // Kilowatch came in during the drive: no distance, and why; with nothing logged yet, and with a usual to go by
            com.nemesis.kilowatch.core.Drives keepD = Monitor.drives, d = new com.nemesis.kilowatch.core.Drives(new Monitor.FileStore(new java.io.File(ctx.getFilesDir(), "none")));
            Monitor.latest = energy(0, 62, 0, 125, now); d.update(Monitor.latest, "", 0.142f);
            if (!d.joined()) System.out.println("FAIL joined");
            Monitor.drives = d; shot(v, out, "16h-energy-joined"); v.height = 637; shot(v, out, "tb-energy-joined"); v.height = 720; themed(v, out, "energy-joined"); Monitor.drives = keepD;
        }
        Monitor.latest = energy(-150, 62, 0, 125, now); shot(v, out, "16b-energy-regen-hard");
        say("power with its direction, never a minus nothing", Format.signed(-32.46f, 1).equals("\u221232.5") && Format.signed(-0.04f, 1).equals("0.0") && Format.signed(-0.05f, 1).equals("\u22120.1") && Format.signed(0.04f, 1).equals("0.0") && Format.signed(-1, 0).equals("\u22121") && Format.signed(7.25f, 1).equals("7.3") && Format.signed(Float.NaN, 1).equals(Format.DASH));
        Monitor.latest = energy(-34, 62, 0, 125, now); shot(v, out, "16b-energy-regen");
        Monitor.latest = energy(0, 62, 38, 125, now); shot(v, out, "16c-energy-parked");
        { long k = android.os.SystemClock.now; Monitor.latest = Decoder.decode(ac(), now); shot(v, out, "16f-energy-charging"); android.os.SystemClock.now += 800; shot(v, out, "16g-energy-charging-later"); android.os.SystemClock.now = k; }
        v.page = 0;
        // parked in P, not plugged in: the charge port button under the car
        Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0).set("STD_CHA", 0)
            .set("MICOM_GEAR_P", 1), now);
        shot(v, out, "14-parked-charge-port"); cars(v, out, "parked");
        // the last session card opens that session's page; Back returns to the Charging page
        tap(v, 1676, 570); shot(v, out, "14b-last-session-opened");
        tap(v, 240, 656); System.out.println("back from the last session: page " + v.page + (v.session == null ? ", closed" : ", still open"));
        Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0).set("STD_CHA", 0)
            .set("MICOM_GEAR_P", 1).set("BCM_CDM_STATE", 1), now);
        shot(v, out, "14b-charge-port-open");
        Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0).set("STD_CHA", 0)
            .set("MICOM_GEAR_P", 0).set("BCM_CDM_STATE", 1), now);
        shot(v, out, "14c-charge-port-open-not-in-park");
        say("release notes: this version's, or the list for a test build", WhatsNew.link("0.2.3").endsWith("/releases/tag/v0.2.3") && WhatsNew.link("0.2.3-beta.365").endsWith("/releases") && WhatsNew.link("?").endsWith("/releases"));
        v.newsVersion = "0.2.3-beta.367"; v.newsDue = true; shot(v, out, "15b-whats-new-beta"); v.newsQr = null; v.newsVersion = "0.2.3"; shot(v, out, "15-whats-new"); v.newsDue = false; v.newsVersion = null; v.newsQr = null;
        Monitor.latest = Decoder.decode(ac(), now);
        Monitor.notice = keep;
        v.page = 1; shot(v, out, "2-plan");
        {   // V2L and Utility Mode
            Snapshot before = Monitor.latest, pw = Decoder.decode(ac().set("STD_CHA", 0).set("CHG_STS", 0).set("EV_RDY", 1).set("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", 40).set("VCU_UTILMODUSMSTA", 1).set("MICOM_GEAR_P", 1), System.currentTimeMillis());
            Monitor.latest = pw;
            tapOn(v, "V2L and Utility Mode"); say("the Plan page's V2L button opens its sheet", v.powerOpen); shot(v, out, "2i-power"); v.height = 637; shot(v, out, "tb-power"); v.height = 720;
            for (int i = 0; i < 9; i++) tap(v, 1216, 206); shot(v, out, "2j-power-limit-above-level");
            tap(v, 1355, 532); say("Utility Mode: one tap sends nothing", v.powerOpen); shot(v, out, "2k-power-utility-sure");
            tap(v, 1375, 624); say("Done closes it", !v.powerOpen);
            pw.utilityState = 2; pw.utility = true; v.powerOpen = true; shot(v, out, "2l-power-utility-on"); v.powerOpen = false;
            v.page = 0; shot(v, out, "1h-utility-mode"); v.page = 1;
            pw.utilityState = 0; pw.utility = false; pw.v2lStopSoc = -1; v.powerOpen = true; shot(v, out, "2m-power-not-reported"); v.powerOpen = false;
            Monitor.latest = before;
        }
        // the car's own limits, tapped where they're shown
        v.page = 1; tapOn(v, "Charge limits"); say("a tap on the limits opens them", v.presetIdx > 90); tap(v, 1040, 268); shot(v, out, "2n-limits-now");
        say("one step up", v.presetEdit.dcLimit == Math.min(100, com.nemesis.kilowatch.core.ChargePlan.fromCar(Monitor.latest).dcLimit + 1)); tapOn(v, "Cancel"); say("Cancel leaves them", v.presetIdx < 0);
        // a quick preset edited: its sheet, then the card with the owner's values
        v.presetIdx = 2; v.presetEdit = Plans.preset(ctx, 2).copy();
        v.presetEdit.name = "Long stay"; v.presetEdit.acLimit = 70; v.presetEdit.current = 1;
        shot(v, out, "2f-preset-edit");
        Plans.savePreset(ctx, 2, v.presetEdit); v.presetIdx = -1;
        shot(v, out, "2g-plan-preset-edited");
        Plans.resetPreset(ctx, 2);
        // a preset sent: the popup with what the car took (as CarWriter.send reads it back)
        java.util.List<String> took = new java.util.ArrayList<String>();
        took.add("Charge limits set: AC 90%, DC 80%.");
        took.add("Charging current set: 100%.");
        v.show("Road trip", took, 5000);
        shot(v, out, "3-sent-popup");
        v.popupTitle = null;
        v.page = 1; tapOn(v, "Edit"); shot(v, out, "2h-plan-edit-mode");   // Edit: presets and places open to change
        tapOn(v, "Home"); v.planEdit = false; shot(v, out, "4-places");   // Home, in edit mode
        tap(v, 1200, 300);   // off-peak hours: its sheet
        shot(v, out, "5f-off-peak-as-the-car");
        tap(v, 1432, 214); tap(v, 1050, 464);   // set them here, off-peak only
        shot(v, out, "5e-off-peak-sheet");
        tap(v, 1380, 578); tap(v, 1200, 420);   // Done; departures
        tap(v, 1432, 172); shot(v, out, "5g-departures-sheet");
        tap(v, 1380, 620); shot(v, out, "5-places-editing");
        {   // the spot: saved, an older position, and none
            double la = v.edit.lat, lo = v.edit.lon; long ft = Monitor.fixTime; String g = Monitor.gps;
            v.edit.lat = 41; v.edit.lon = -72; shot(v, out, "5k-spot-saved"); v.edit.lat = la; v.edit.lon = lo;
            Monitor.fixTime = System.currentTimeMillis() - 9 * 60000; shot(v, out, "5l-spot-old-position");
            Monitor.fixTime = 0; Monitor.gps = "waiting for a fix"; shot(v, out, "5m-spot-no-gps");
            Monitor.gps = "SecurityException: not allowed to use the location provider"; shot(v, out, "5n-spot-gps-error");
            Monitor.fixTime = ft; Monitor.gps = g;
        }
        // several places of the owner's own, with costs: Work is free, a friend's place
        int pw = Plans.add(ctx), pf = Plans.add(ctx), pg = Plans.add(ctx);
        com.nemesis.kilowatch.core.ChargePlan w = Plans.place(ctx, 1); w.rate = 0; Plans.savePlace(ctx, 1, w);
        w = Plans.place(ctx, pw); w.name = "Mom's house"; w.rate = 0.21f; w.acLimit = 90; Plans.savePlace(ctx, pw, w);
        w = Plans.place(ctx, pf); w.name = "Gym"; w.rate = 0.35f; Plans.savePlace(ctx, pf, w);
        w = Plans.place(ctx, pg); w.name = "Cabin"; Plans.savePlace(ctx, pg, w);
        w = Plans.place(ctx, 0); w.rate = 0.14f; Plans.savePlace(ctx, 0, w);
        tap(v, 300, 116 + 1 * 62 + 28);   // Work in the list
        shot(v, out, "5b-places-many");
        {   // as many as there can be: six rows, the last one turns the page
            int had = Plans.count(v.getContext());
            while (Plans.add(v.getContext()) >= 0) { }
            shot(v, out, "5i-places-most"); tap(v, 340, 454); shot(v, out, "5j-places-most-next");
            say("the places list turns the page", v.targets().size() > 6);
            while (Plans.count(v.getContext()) > had) Plans.delete(v.getContext(), had - 1);
        }
        // Home's cost: $0.14/kWh, free 9 AM-5 PM every day (solar)
        w = Plans.place(ctx, 0); w.tou.on = true; w.tou.start = 9 * 60; w.tou.end = 17 * 60; w.tou.rate = 0; Plans.savePlace(ctx, 0, w);
        tap(v, 300, 116 + 20);   // Home
        shot(v, out, "5c-home-cost");
        v.costEdit = true; shot(v, out, "5d-cost-sheet"); v.costEdit = false;
        {   // the hours typed for the cost, used to charge in
            ChargePlan was = v.edit; v.edit = was.copy(); v.edit.rate = 0.31f; com.nemesis.kilowatch.core.TimeOfUse q = v.edit.tou; q.more.clear(); q.on = true; q.start = 60; q.end = 300; q.rate = 0.09f;
            q.days = new boolean[] { true, true, true, true, true, false, false }; v.edit.weekday = new int[] { 1380, 420 }; v.edit.weekend = new int[] { 1380, 420 };
            v.placeSheet = 1; shot(v, out, "5s-cheapest-hours"); tapOn(v, "Use the cheapest hours"); say("cheapest hours: taken from the cost", v.edit.weekday[0] == 60 && v.edit.weekend[1] == 300);
            shot(v, out, "5t-cheapest-hours-used"); v.placeSheet = 0; v.edit = was;
        }
        {   // other prices in winter: switched on, the dates, and back to one price
            ChargePlan place0 = v.edit; v.edit = place0.copy(); v.costEdit = true;
            tapOn(v, "Different in winter"); shot(v, out, "5k-cost-dates");
            say("seasons: on, both as they were", v.edit.winter.on && v.edit.winter.rate == place0.rate && v.edit.winter.tou.encode().equals(place0.tou.encode()));
            tapOn(v, "Winter"); v.edit.winter.rate = 0.11f; v.edit.winter.tou.on = false; shot(v, out, "5l-cost-winter"); tapOn(v, "Summer"); shot(v, out, "5m-cost-summer");
            v.costEdit = false; shot(v, out, "5n-place-seasons"); v.costEdit = true;
            boolean cold = v.edit.winter.at(System.currentTimeMillis());
            tapOn(v, "Holidays"); shot(v, out, "5o-holidays-off"); v.edit.tou.holidays = v.edit.winter.tou.holidays = com.nemesis.kilowatch.core.Holidays.US_USUAL; shot(v, out, "5p-holidays");
            tapOn(v, "Juneteenth"); say("holidays: ticked in both seasons", v.edit.tou.holidays == (com.nemesis.kilowatch.core.Holidays.US_USUAL | 16) && v.edit.winter.tou.holidays == v.edit.tou.holidays);
            tapOn(v, "Canada"); shot(v, out, "5r-holidays-canada"); say("holidays: Canada's", v.edit.tou.holidays == com.nemesis.kilowatch.core.Holidays.CA_USUAL); tapOn(v, "US");
            tapOn(v, "Done"); say("holidays: back to the times", !v.holidaysOpen && v.costEdit); shot(v, out, "5q-cost-holidays");
            tapOn(v, "Dates"); tapOn(v, "Same all year"); say("seasons: off, today's prices stay", !v.edit.winter.on && v.edit.rate == (cold ? 0.11f : place0.rate) && v.costTab == 0);
            v.costEdit = false; v.edit = place0;
        }
        {   // a plan with a usual rate and five others, shown and put back
            com.nemesis.kilowatch.core.TimeOfUse one = v.edit.tou.copy(), t = v.edit.tou;
            int[][] h = { { 990, 1290, 45 }, { 1290, 1410, 25 }, { 1410, 330, 8 }, { 330, 450, 12 }, { 450, 510, 21 } };
            for (int[] x : h) { com.nemesis.kilowatch.core.TimeOfUse y = t.add(); y.start = x[0]; y.end = x[1]; y.rate = x[2] / 100f; }
            v.costEdit = true; v.touIdx = 1; shot(v, out, "5h-cost-sheet-times"); v.costEdit = false; v.touIdx = 0;
            shot(v, out, "5i-place-times");
            v.edit.tou = one;
        }
        v.editing = false;
        v.page = 1; shot(v, out, "2d-plan-many-places");
        v.page = 2; shot(v, out, "6-history");
        tap(v, 900, 72); shot(v, out, "17-drives"); tap(v, 1200, 150); shot(v, out, "17b-drive"); v.height = 637; shot(v, out, "tb-drive"); v.height = 720;
        tap(v, 1790, 68); shot(v, out, "17d-driving"); v.height = 637; shot(v, out, "tb-driving"); v.height = 720;
        tap(v, 1640, 68); tap(v, 240, 656); tap(v, 1780, 72); shot(v, out, "17c-drives-older"); tap(v, 760, 72);
        ChargePlan editWas = v.edit;
        // near misses, held steppers, and a sheet keeping taps off what's under it
        v.page = 1; v.planEdit = false; tap(v, 1793, 361); say("a tap 11 px under Edit opens edit mode", v.planEdit); v.planEdit = false;
        tap(v, 1793, 282); say("and one above it", v.planEdit);
        v.planEdit = true; tapOn(v, "Home"); v.planEdit = false; shot(v, null, null);
        int ac = v.edit.acLimit;
        v.onTouchEvent(new MotionEvent(694, 188, MotionEvent.ACTION_DOWN));
        for (int i = 0; i < 10; i++) { v.posted.run(); shot(v, null, null); }
        v.onTouchEvent(new MotionEvent(694, 188, MotionEvent.ACTION_UP));
        say("held: 10 steps, none more on letting go", v.edit.acLimit == Math.max(50, ac - 10) && v.posted == null);
        tap(v, 694, 188); say("tapped: one step", v.edit.acLimit == Math.max(50, ac - 11));
        tap(v, 1200, 300); String was = v.edit.name; int lim = v.edit.acLimit; tap(v, 694, 188); say("a sheet keeps taps off the page under it", v.edit.acLimit == lim);
        v.editing = false; v.placeSheet = 0; v.edit = editWas; v.page = 3; v.section = 2;
        boolean remWas = v.getContext().getSharedPreferences("settings", 0).getBoolean("plugReminder", false);
        tapOn(v, "Plug-in reminder"); say("a switch's whole row works", v.getContext().getSharedPreferences("settings", 0).getBoolean("plugReminder", false) != remWas);
        tapOn(v, "Plug-in reminder"); v.section = 0; v.page = 2;
        tap(v, 1200, 150); shot(v, out, "7-session");
        v.session = null; tap(v, 1200, 208); shot(v, out, "7b-session-time-of-use");
        v.session = null;
        // six months of earlier charges with the odometer and outside temperature: the efficiency chart
        {
            Monitor.FileStore fs = new Monitor.FileStore(ctx.getFilesDir());
            String all = fs.read(Sessions.LOG);
            fs.delete(Sessions.LOG);
            float odo = 13000 * 1.609344f;
            float[] outs = { 24, 16, 9, 3, -2 };          // Jul ... Nov, °C
            float[] miKwh = { 3.9f, 3.8f, 3.5f, 3.1f, 2.8f };
            java.util.Calendar k = java.util.Calendar.getInstance();
            k.add(java.util.Calendar.MONTH, -5);
            for (int mth = 0; mth < 5; mth++) {
                for (int n = 0; n < 4; n++) {
                    k.set(java.util.Calendar.DAY_OF_MONTH, 3 + n * 7);
                    Sessions.Session x = new Sessions.Session();
                    x.start = k.getTimeInMillis(); x.end = x.start + 3 * 3600000L; x.kind = "ac";
                    x.soc0 = 40; x.soc1 = 80; x.kwh = 31; x.wallKwh = 35.6f; x.cost = 4.9f; x.where = "Home";
                    x.odoKm = odo; x.outC = outs[mth] + (n % 2 == 0 ? 1.5f : -1.5f);
                    fs.append(Sessions.LOG, x.csv());
                    odo += 40 / 100f * Decoder.DEFAULT_CAPACITY_KWH * miKwh[mth] * 1.609344f;   // 80 % -> 40 % again
                }
                k.add(java.util.Calendar.MONTH, 1);
            }
            if (all != null) fs.write(Sessions.LOG, fs.read(Sessions.LOG) + all);
            Monitor.sessions.reload();   // written from outside
            tap(v, 460, 404); shot(v, out, "6b-history-efficiency");
            tap(v, 370, 404);
        }
        v.page = 3;
        ctx.getSharedPreferences("settings", 0).edit().putBoolean("allowChanges", true).putBoolean("remote", true).putString("pin", "482193")
            .putBoolean("mqtt", true).putString("mqttHost", "192.168.1.20").putString("cloudToken", "t").putString("cloudUrl", "http://192.168.1.20:8080").apply();
        // Stop charging, with changes allowed: the button, then the popup after it
        {
            int savedPage = v.page;
            v.page = 0;
            Monitor.latest = Decoder.decode(ac().set("DISPLAY_SOC", 126), now);
            shot(v, out, "1b-stop-charging");
            java.util.List<String> st = new java.util.ArrayList<String>();
            st.add("Limit lowered to 60%, so the car ends the charge. Charge limits set: AC 60%, DC 80%.");
            st.add("Your limits go back when you unplug, or with “Put limits back”.");
            v.show("Stopping the charge", st, 5000);
            shot(v, out, "1c-stop-popup");
            v.popupTitle = null;
            // stopped with the car's own request: Resume first, on the Plan page too
            ctx.getSharedPreferences("settings", 0).edit().putBoolean("stoppedNow", true).apply();
            Monitor.latest = Decoder.decode(ac().set("DISPLAY_SOC", 126).set("CHG_STS", 0).set("OBC_ACPWRDIS", 0), now);
            shot(v, out, "1g-stopped");
            CarWriter.doing = CarWriter.STOPPING; shot(v, out, "1q-stopping"); v.page = 1; shot(v, out, "1r-stopping-plan"); v.page = 0; CarWriter.doing = CarWriter.STARTING; shot(v, out, "1s-starting"); CarWriter.doing = 0;
            v.page = 1; shot(v, out, "1h-stopped-plan"); v.page = 0;
            java.util.List<String> dn = new java.util.ArrayList<String>();
            dn.add("Charging stopped at 63%. Your limits stay as they are.");
            v.show("Stopping the charge", dn, 5000); shot(v, out, "1i-stopped-popup"); v.popupTitle = null;
            ctx.getSharedPreferences("settings", 0).edit().putBoolean("stoppedNow", false).apply();
            v.page = savedPage;
        }
        Cloud.state = "connected"; Cloud.lastSent = System.currentTimeMillis();
        String[] sec = { "changes", "smart-charging", "keys-and-pop-ups", "rates", "remote-access", "backup", "help" };
        for (int i = 0; i < sec.length; i++) { v.section = i; shot(v, out, "8" + (char) ('a' + i) + "-settings-" + sec[i]); if (i == 0) themed(v, out, "settings"); }
        lists(v, out, "8z-list-"); v.page = 3;
        v.section = 2;
        tapOn(v, "When a charge ends");
        say("the charge-end pop-up can be switched off", !ctx.getSharedPreferences("settings", 0).getBoolean("chargeEndPopup", true));
        ctx.getSharedPreferences("settings", 0).edit().remove("chargeEndPopup").apply();
        tapOn(v, "Open at Home");
        say("parking launch toggles independently of plug-in", ctx.getSharedPreferences("settings", 0).getBoolean("openAtHome", false)
            && !ctx.getSharedPreferences("settings", 0).getBoolean("openOnPlug", false));
        draw(v); // The missing-spot warning can wrap to a second line.
        v.listY = v.listMax;
        shot(v, out, "8c4-open-at-home");
        v.go(3); v.section = 2;
        tapOn(v, "Open at Home");
        say("parking launch switches back off", !ctx.getSharedPreferences("settings", 0).getBoolean("openAtHome", false));
        com.nemesis.kilowatch.core.PackSize.health = 93; v.section = 3; Monitor.latest = Decoder.decode(ac(), now); shot(v, out, "8d1-battery-health");
        ctx.getSharedPreferences("settings", 0).edit().putFloat("packOwn", 65f).apply(); shot(v, out, "8d2-battery-own-size");
        { Monitor.FileStore ps = new Monitor.FileStore(ctx.getFilesDir()); ps.write("pack.csv", "80.0,51.0,22,18,98\n66.5,48.0,14,9,98\n"); Monitor.pack = new com.nemesis.kilowatch.core.PackMeasure(ps); shot(v, out, "8d3-battery-by-drives"); Monitor.pack = null; ps.delete("pack.csv"); }
        ctx.getSharedPreferences("settings", 0).edit().remove("packOwn").apply(); com.nemesis.kilowatch.core.PackSize.health = 0;
        String[] rem = { "phone", "home-assistant", "server" };
        v.section = 4;
        ctx.getSharedPreferences("settings", 0).edit().putString("mqttUser", "kilowatch").putString("mqttPass", "x").apply();
        HomeAssistant.state = "connected"; HomeAssistant.lastSent = now; HomeAssistant.lastCount = com.nemesis.kilowatch.core.Mqtt.SENSORS.length;
        for (int i = 0; i < rem.length; i++) { v.remotePage = i + 1; shot(v, out, "8e" + (i + 1) + "-remote-" + rem[i]); }
        v.remotePage = 0;
        ctx.getSharedPreferences("settings", 0).edit().putBoolean("plugReminder", true).apply();
        v.section = 2; shot(v, out, "8c1-plug-in-reminder-no-spot");
        ctx.getSharedPreferences("settings", 0).edit().putBoolean("plugReminder", false).apply();
        // a head unit key change the car's key service never answered (#36), and a wheel change on its way
        StarKey.headPending = new StarKey.Pending(StarKey.PORT, System.currentTimeMillis() - 10000);
        StarKey.wheelPending = new StarKey.Pending(StarKey.PRECONDITION, System.currentTimeMillis());
        v.section = 2; shot(v, out, "8c2-star-keys-not-answering");
        StarKey.headPending = null; StarKey.wheelPending = null;
        // the wheel key's root service didn't answer (#36)
        StarKey.wheelSaid = "No answer. Restart the head unit, then try again.";
        StarKey.wheelSaidAt = System.currentTimeMillis();
        shot(v, out, "8c3-star-keys-wheel-no-answer");
        StarKey.wheelSaid = null;
        ctx.getSharedPreferences("settings", 0).edit().putInt("headHold", StarKey.PORT).putInt("wheelHold", StarKey.PRECONDITION).apply();
        shot(v, out, "8c4-star-keys-held");
        v.menuSub = 2; shot(v, out, "8c5-star-key-press-and-hold"); v.menuSub = 0;
        StarKey.Mod.is = StarKey.Mod.YES; shot(v, out, "8c6-star-keys-hmg-api"); v.menuSub = 1; shot(v, out, "8c7-star-key-hmg-api"); v.menuSub = 0; StarKey.Mod.is = StarKey.Mod.UNKNOWN;
        ctx.getSharedPreferences("settings", 0).edit().remove("headHold").remove("wheelHold").apply();
        // Smart charging after three weeks at Home: leaves 7:40 on weekdays, 9:30 at weekends; tonight's plan
        {
            Monitor.FileStore fs = new Monitor.FileStore(ctx.getFilesDir());
            java.util.Calendar k = java.util.Calendar.getInstance();
            StringBuilder tb = new StringBuilder();
            // before Smart charging: three months of nights, every third one charged to 100 % and left there
            for (int d = 110; d > 21; d--) {
                k.setTimeInMillis(System.currentTimeMillis()); k.add(java.util.Calendar.DAY_OF_MONTH, -d);
                k.set(java.util.Calendar.HOUR_OF_DAY, 7); k.set(java.util.Calendar.MINUTE, 30);
                long o = k.getTimeInMillis();
                tb.append(new com.nemesis.kilowatch.core.Habits.Event(o - 13 * 3600000L, true, "Home", 45).line()).append('\n');
                tb.append(new com.nemesis.kilowatch.core.Habits.Event(o, false, "Home", d % 3 == 0 ? 100 : 80).line()).append('\n');
            }
            for (int d = 21; d >= 1; d--) {
                k.setTimeInMillis(System.currentTimeMillis()); k.add(java.util.Calendar.DAY_OF_MONTH, -d);
                int dow = (k.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
                k.set(java.util.Calendar.HOUR_OF_DAY, dow < 5 ? 7 : 9); k.set(java.util.Calendar.MINUTE, dow < 5 ? 40 : 30);
                long out1 = k.getTimeInMillis();
                tb.append(new com.nemesis.kilowatch.core.Habits.Event(out1 - 13 * 3600000L, true, "Home", 38).line()).append('\n');
                tb.append(new com.nemesis.kilowatch.core.Habits.Event(out1, false, "Home", 80).line()).append('\n');
                tb.append(new com.nemesis.kilowatch.core.Habits.Event(out1 + 9 * 3600000L, true, "Work", 62 - d % 5).line()).append('\n');
                tb.append(new com.nemesis.kilowatch.core.Habits.Event(out1 + 10 * 3600000L, false, "Work", 62 - d % 5).line()).append('\n');
            }
            fs.write(com.nemesis.kilowatch.core.Habits.LOG, tb.toString());
            ctx.getSharedPreferences("settings", 0).edit().putBoolean("smartOn", true).apply();
            v.learned = null;
            v.section = 1; shot(v, out, "8b1-smart-charging-one");
            ctx.getSharedPreferences("settings", 0).edit().putBoolean("allowChanges", false).apply();
            shot(v, out, "8b5-smart-charging-changes-off");
            ctx.getSharedPreferences("settings", 0).edit().putBoolean("allowChanges", true).apply();
            com.nemesis.kilowatch.core.ChargePlan homeWas = Plans.all(ctx)[0], home = Plans.all(ctx)[0];
            home.lat = 40; home.lon = -75; home.radius = 100; Plans.savePlace(ctx, 0, home);
            ctx.getSharedPreferences("settings", 0).edit().putBoolean("smartEnough", true).putBoolean("smartWarm", true).apply();
            v.page = 2; DashView.chart = 2; shot(v, out, "6c-history-care"); DashView.chart = 0; v.page = 3;
            com.nemesis.kilowatch.core.JustInTime.Plan jp = new com.nemesis.kilowatch.core.JustInTime.Plan();
            k.setTimeInMillis(System.currentTimeMillis()); k.add(java.util.Calendar.DAY_OF_MONTH, 1);
            k.set(java.util.Calendar.HOUR_OF_DAY, 7); k.set(java.util.Calendar.MINUTE, 40);
            k.set(java.util.Calendar.SECOND, 0); k.set(java.util.Calendar.MILLISECOND, 0);
            jp.departure = k.getTimeInMillis(); jp.ready = jp.departure - 30 * 60000L; jp.startMin = 2 * 60 + 10; jp.endMin = 9 * 60 + 40;
            SmartCharge.active = jp;
            v.learned = null;
            v.section = 1; shot(v, out, "8b2-smart-charging-learned");
            // tonight as a picture: plugged in 6:40 PM at 38 %, just enough 65 %, just in time, warmed to 72 °F
            k.setTimeInMillis(System.currentTimeMillis()); k.set(java.util.Calendar.HOUR_OF_DAY, 18); k.set(java.util.Calendar.MINUTE, 40);
            long plugAt = k.getTimeInMillis();
            jp.start = jp.departure - 150 * 60000L;
            com.nemesis.kilowatch.core.Tonight tn = com.nemesis.kilowatch.core.Tonight.build("Home", plugAt, 38, 80, 65, 77.4f, 10.3f,
                jp.departure, null, jp, java.util.TimeZone.getDefault());
            tn.warm = true; tn.warmTemp = 16;
            SmartCharge.showTonight(tn);
            k.setTimeInMillis(jp.start);
            jp.startMin = (k.get(java.util.Calendar.HOUR_OF_DAY) * 60 + k.get(java.util.Calendar.MINUTE)) / 10 * 10;
            v.page = 3; v.section = 1; v.learned = null; shot(v, out, "8b3-smart-charging-tonight");
            android.content.SharedPreferences schedulePrefs = ctx.getSharedPreferences("settings", 0);
            schedulePrefs.edit().putBoolean("smartScheduled", true).putInt("smartFallback", SmartCharge.HOLD)
                .putInt("smartStopWait", 1).putInt("smartFloor", 40).putInt("readyMargin", 30).apply();
            Snapshot beforeSchedule = Monitor.latest;
            Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("DISPLAY_SOC", 76).set("OBC_ACPWRDIS", 0), plugAt);
            v.listY = 0; shot(v, out, "8s1-ready");
            String priorPlace = Monitor.place;
            Monitor.place = SmartCharge.home(ctx);
            schedulePrefs.edit().putBoolean("smartHands",true).putString("smartPlace",Monitor.place).apply();
            Car changedHours = ac().set("CHG_STS",0).set("OBC_ACPWRDIS",0).set("DISPLAY_SOC",98);
            changedHours.g.put("getLastEconomicChargeTime",new int[]{3,0,9,0,0,0,0,0,3,0,0,0});
            java.util.Arrays.fill(changedHours.g.get("getLastDepartTimeNClimateSet"),2,9,1);
            Snapshot beforeEdit = Monitor.latest;
            Monitor.latest = Decoder.decode(changedHours,plugAt);
            SmartCharge.active = null; SmartCharge.showTonight(null);
            shot(v,out,"8s6-vehicle-hours");
            v.tonightOpen = true; shot(v,out,"8s7-reapply"); v.tonightOpen = false;
            schedulePrefs.edit().remove("smartHands").remove("smartPlace").apply();
            Monitor.place = priorPlace; Monitor.latest = beforeEdit;
            SmartCharge.active = jp; SmartCharge.showTonight(tn);
            v.listY = 480; shot(v, out, "8s2-schedule");
            v.profileOpen = true; shot(v, out, "8s3-profiles"); v.profileOpen = false;
            v.listY = 950; shot(v, out, "8s4-buffer");
            v.listY = 1350; shot(v, out, "8s5-learned");
            v.listY = 0; v.page = 0;
            Monitor.latest = Decoder.decode(ac(), plugAt);
            shot(v, out, "1s1-charging");
            Monitor.latest = Decoder.decode(ac().set("STD_CHA", 0).set("CHG_STS", 0).set("OBC_ACPWRDIS", 0), plugAt);
            shot(v, out, "1s2-unplugged");
            Car parked = ac().set("STD_CHA", 0).set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("DISPLAY_SOC", 76);
            parked.g.put("getLastEconomicChargeTime", new int[]{3,0,9,0,0,0,0,0,0,0,0,0});
            boolean warming = tn.warm;
            tn.warm = false;
            v.tonightOpen = true;
            Monitor.latest = Decoder.decode(parked, plugAt);
            shot(v, out, "park-unset");
            parked.g.put("getLastEconomicChargeTime", new int[]{jp.startMin/60,jp.startMin%60/10,jp.endMin/60,jp.endMin%60/10,0,0,0,0,3,0,0,0});
            Monitor.latest = Decoder.decode(parked, plugAt);
            shot(v, out, "park-set");
            parked.g.remove("getLastEconomicChargeTime");
            Monitor.latest = Decoder.decode(parked, plugAt);
            shot(v, out, "park-unknown");
            tn.warm = warming;
            v.tonightOpen = false;
            Car sample = ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("DISPLAY_SOC", 76);
            sample.g.put("getLastEconomicChargeTime", new int[] {9,0,9,1,9,0,9,1,3,0,0,0});
            Monitor.latest = Decoder.decode(sample, plugAt);
            SmartCharge.active = null;
            SmartCharge.showTonight(com.nemesis.kilowatch.core.Tonight.hold("Home", plugAt, 38, 80,
                jp.departure + 48 * 3600000L - 40 * 60000L, java.util.TimeZone.getDefault()));
            v.tonightOpen = true; shot(v, out, "1s3-hold");
            sample.set("TARGET_SOC_SLOW", 130);
            sample.g.put("getLastEconomicChargeTime", new int[] {jp.startMin/60,jp.startMin%60/10,9,4,jp.startMin/60,jp.startMin%60/10,9,4,3,0,0,0});
            Monitor.latest = Decoder.decode(sample, plugAt);
            SmartCharge.active = jp;
            SmartCharge.showTonight(tn);
            com.nemesis.kilowatch.core.Tonight split = com.nemesis.kilowatch.core.Tonight.decode(tn.encode());
            split.warm = false;
            split.projectStop(40, 77.4f, 30, null, false, java.util.TimeZone.getDefault());
            SmartCharge.showTonight(split);
            shot(v, out, "1s4-stop");
            SmartCharge.showTonight(tn);
            v.tonightOpen = false;
            Monitor.latest = beforeSchedule; v.page = 3;
            schedulePrefs.edit().remove("smartScheduled").remove("smartFallback").remove("smartStopWait")
                .remove("smartFloor").remove("readyMargin").apply();
            // a night that ended short: paused at Home, with Resume
            ctx.getSharedPreferences("settings", 0).edit().putString("smartPaused:Home", System.currentTimeMillis() + ",58,80").apply();
            v.learned = null; shot(v, out, "8b4-smart-charging-paused");
            ctx.getSharedPreferences("settings", 0).edit().remove("smartPaused:Home").apply();
            v.page = 0;
            Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0), now);
            shot(v, out, "1d-smart-charging-waiting");
            v.tonightOpen = true; shot(v, out, "1e-tonight-plan"); themed(v, out, "tonight");
            // a night the battery already covers: no charge, the car's own off-peak 11 PM-7 AM
            com.nemesis.kilowatch.core.Tonight t2 = com.nemesis.kilowatch.core.Tonight.build("Home", plugAt, 72, 80, 55, 77.4f, Float.NaN,
                jp.departure, new int[] { 23 * 60, 7 * 60 }, null, java.util.TimeZone.getDefault());
            SmartCharge.showTonight(t2);
            shot(v, out, "1f-tonight-no-charge");
            v.tonightOpen = false; SmartCharge.showTonight(null);
            v.page = 3;
            SmartCharge.active = null;
            ctx.getSharedPreferences("settings", 0).edit().putBoolean("smartOn", false).putBoolean("smartEnough", false).putBoolean("smartWarm", false).apply();
            Plans.savePlace(ctx, 0, homeWas);
            fs.write(com.nemesis.kilowatch.core.Habits.LOG, "");
        }
        v.section = 0;
        v.height = 637; shot(v, out, "0d-settings-with-top-bar"); v.height = 720;
        // full charges on the Plan page: 100% once under way (limits 80/90 to go back to), monthly on
        long fcDay = com.nemesis.kilowatch.core.FullCharge.DAY;
        com.nemesis.kilowatch.core.FullCharge fc = new com.nemesis.kilowatch.core.FullCharge();
        fc.monthly = true; fc.lastFull = System.currentTimeMillis() - 18 * fcDay;
        fc.once = true; fc.kind = com.nemesis.kilowatch.core.FullCharge.ONCE; fc.prevAc = 80; fc.prevDc = 90; fc.confirmed = true;
        FullChargeControl.state = fc;
        Monitor.latest = Decoder.decode(ac().set("TARGET_SOC_SLOW", 200).set("TARGET_SOC_QUICK", 200), now);
        Monitor.notice = null;
        v.page = 1; shot(v, out, "2b-plan-100-once");
        // the monthly one under way (AC only)
        fc = new com.nemesis.kilowatch.core.FullCharge();
        fc.monthly = true; fc.lastFull = System.currentTimeMillis() - 31 * fcDay;
        fc.kind = com.nemesis.kilowatch.core.FullCharge.MONTHLY; fc.prevAc = 80; fc.prevDc = 90; fc.confirmed = true;
        FullChargeControl.state = fc;
        Monitor.latest = Decoder.decode(ac().set("TARGET_SOC_SLOW", 200), now);
        shot(v, out, "2c-plan-monthly");
        // monthly due, but Home has free hours and it's outside them: it waits
        fc = new com.nemesis.kilowatch.core.FullCharge();
        fc.monthly = true; fc.lastFull = System.currentTimeMillis() - 31 * fcDay; fc.anyCheap = true; fc.cheapHere = null;
        FullChargeControl.state = fc;
        Monitor.latest = Decoder.decode(ac(), now);
        shot(v, out, "2e-plan-monthly-waits");
        FullChargeControl.state = new com.nemesis.kilowatch.core.FullCharge();
        Monitor.latest = Decoder.decode(ac(), now);

        Monitor.awaySession = ss.history().get(0);
        v.page = 0; shot(v, out, "10-away");
        // every page with the car's top bar showing (a shorter, so wider, view)
        Sessions.Session awayWas = Monitor.awaySession; Monitor.awaySession = null;
        v.height = 637;
        v.page = 1; shot(v, out, "tb-plan");
        v.page = 2; v.session = null; shot(v, out, "tb-history");
        v.page = 1; v.editing = true; shot(v, out, "tb-places-editing"); v.editing = false;
        v.page = 2; v.session = ss.history().get(ss.history().size() - 1); shot(v, out, "tb-session"); v.session = null;
        v.page = 3; v.section = 4; v.remotePage = 2; shot(v, out, "tb-settings-home-assistant");
        v.remotePage = 1; shot(v, out, "tb-settings-remote");
        v.remotePage = 0; shot(v, out, "tb-remote-access");
        v.section = 0; v.height = 720; Monitor.awaySession = awayWas;
        // a screen change half way through its slide and fade, and the press shade
        Monitor.awaySession = null;
        DashView.animations = true;
        v.page = 0; shot(v, null, null);
        android.os.SystemClock.now += 10000;
        v.page = 2; shot(v, null, null);
        android.os.SystemClock.now += 70; shot(v, out, "0b-transition");
        android.os.SystemClock.now += 1000;
        v.onTouchEvent(new MotionEvent(52 * 1, 158, MotionEvent.ACTION_DOWN)); shot(v, out, "0c-pressed");
        smooth(v, out, now);
        { Snapshot was24 = Monitor.latest; v.page = 0; DashView.animations = false;
            for (int soc : new int[] { 0, 20, 50, 79, 100 }) { Monitor.latest = Decoder.decode(ac(), now); Monitor.latest.soc = soc; shot(v, out, "24-level-" + soc); }
            Monitor.latest = was24; DashView.animations = true; }
        DashView.animations = false;
        // home from anywhere
        v.page = 3; v.section = 2; tap(v, 52, 54); say("the bolt goes home", v.page == 0 && !v.pixelMode);
        for (int i = 0; i < 3; i++) android.os.SystemClock.now += 1000;
        // the bolt, seven times
        {   // what a charge costs, changed from its page
            Sessions.Session x = ss.history().get(0); int pg27 = v.page;
            v.page = 2; v.session = x; v.costOf = x; shot(v, out, "27-cost-change");
            ChargeCost.reload(); v.costOf = null; v.page = pg27;
        }
        v.page = 0; v.editing = false; v.session = null; v.drive = null; v.tonightOpen = false; Monitor.awaySession = null;
        Monitor.latest = Decoder.decode(ac(), now);
        for (int i = 0; i < 6; i++) tap(v, 52, 54);
        say("six taps on the bolt do nothing", !v.pixelMode);
        tap(v, 52, 54); say("the seventh does", v.pixelMode);
        shot(v, out, "18-pixels-on"); v.popupTitle = null;
        shot(v, out, "18a-pixels-charging");
        v.page = 4; { Snapshot was18 = Monitor.latest; Monitor.latest = energy(0, 62, 0, 125, now); Monitor.latest.park = true; shot(v, out, "18b-pixels-energy"); Monitor.latest = was18; } v.page = 1; shot(v, out, "18c-pixels-plan");
        v.page = 2; v.showDrives = true; shot(v, out, "18d-pixels-drives"); v.page = 3; v.section = 1; shot(v, out, "18e-pixels-settings");
        v.section = 2; shot(v, out, "18f-pixels-keys"); v.section = 4; v.remotePage = 1; shot(v, out, "18g-pixels-phone"); v.remotePage = 0; v.section = 1;
        { Snapshot was18 = Monitor.latest; v.page = 0; Monitor.latest = Decoder.decode(ac().set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("STD_CHA", 0).set("MICOM_GEAR_P", 1), now); shot(v, out, "18h-pixels-parked");
          v.page = 2; v.drive = Monitor.drives.history().get(0); shot(v, out, "18i-pixels-drive"); v.drive = null; v.showDrives = false; shot(v, out, "18j-pixels-charges"); v.page = 1; v.editing = true; v.edit = Plans.place(ctx, 0); shot(v, out, "18k-pixels-places"); v.editing = false; Monitor.latest = was18; }
        v.page = 0; v.height = 637; shot(v, out, "tb-pixels"); v.height = 720;
        // the car, tapped: the race
        Monitor.latest.time = System.currentTimeMillis();
        tap(v, 980, 400); say("a tap on the pixel car opens the race", v.race != null);
        shot(v, out, "19-race-ready");
        tap(v, 960, 518); say("Start starts it", v.race.phase == com.nemesis.kilowatch.core.Racer.RUN);
        com.nemesis.kilowatch.core.Racer g = v.race;
        v.onTouchEvent(new MotionEvent(900, 600, MotionEvent.ACTION_DOWN)); say("a finger on the bottom lane steers there", g.to == 3);
        v.onTouchEvent(new MotionEvent(900, 300, MotionEvent.ACTION_MOVE)); say("sliding it up steers back", g.to == 0 || g.to == 1);
        for (int i = 0; i < 150; i++) { android.os.SystemClock.now += 16; if (i % 40 == 0) g.steer(i / 40); shot(v, null, null); }
        shot(v, out, "19a-race");
        for (int i = 0; i < 700 && g.phase == com.nemesis.kilowatch.core.Racer.RUN; i++) { android.os.SystemClock.now += 16; Monitor.latest.time = System.currentTimeMillis(); if (i % 30 == 0) g.steer(i / 30 % 4); shot(v, null, null); if (i == 400) shot(v, out, "19b-race"); }
        v.height = 637; shot(v, out, "tb-race"); v.height = 720;
        for (int i = 0; i < 9000 && g.phase == com.nemesis.kilowatch.core.Racer.RUN; i++) { android.os.SystemClock.now += 16; Monitor.latest.time = System.currentTimeMillis(); shot(v, null, null); }
        android.os.SystemClock.now += 1000;
        shot(v, out, "19c-race-over");
        tap(v, 960, 518); say("Race again", v.race != g && v.race.phase == com.nemesis.kilowatch.core.Racer.RUN);
        tap(v, 1790, 50); say("Leave goes back", v.race == null);
        tap(v, 980, 400); boolean raced = v.race != null, parked = Monitor.latest.park, on = Monitor.latest.carOn;
        Monitor.latest.park = false; Monitor.latest.carOn = true; shot(v, null, null);
        say("shifting out of Park ends it", raced && v.race == null);
        Monitor.latest.park = parked; Monitor.latest.carOn = on;
        tap(v, 980, 400); raced = v.race != null; Monitor.latest.time -= 20000; shot(v, null, null);
        say("so does no reading for 10 s", raced && v.race == null);
        Monitor.latest.time += 20000;
        for (int i = 0; i < 7; i++) tap(v, 52, 54);
        say("and seven more take it back", !v.pixelMode);
        Monitor.latest = energy(20, 40, 0, 5, now); Monitor.latest.park = false;
        for (int i = 0; i < 8; i++) tap(v, 52, 54);
        say("not while driving", !v.pixelMode);
        trips(v, out, ctx, now);
        // Help and privacy: the drive log
        {
            v.pixelMode = false; v.page = 3; v.section = 6; v.remotePage = 0; v.popupTitle = null; Monitor.latest = Decoder.decode(ac(), now);
            int had = Monitor.drives.history().size();
            { android.content.SharedPreferences sp = ctx.getSharedPreferences("settings", 0); String tk = sp.getString("cloudToken", ""); sp.edit().putString("cloudToken", "").apply(); v.section = 5; shot(v, out, "23-backup"); sp.edit().putString("cloudToken", tk).apply(); } v.height = 637; shot(v, out, "tb-backup"); v.height = 720;
            { android.content.SharedPreferences sp = ctx.getSharedPreferences("settings", 0); String tk = sp.getString("cloudToken", ""); boolean ok = sp.getBoolean("odoKm", false);
                sp.edit().putString("cloudToken", "x").putString("cloudUrl", "http://192.168.1.20:8080").putLong("cloudBackupAt", now - 5 * 3600000L).putBoolean("odoKm", true).apply();
                Backups.said = "Added 12 charges and 41 drives. Places and settings are back."; shot(v, out, "23b-backup-server");
                Cloud.backupState = "Your server is an older version: update it for drives and backups."; shot(v, out, "23c-backup-old-server"); Cloud.backupState = "";
                Backups.foundOn = "USB drive"; Backups.found = Backups.make(ctx); shot(v, out, "23d-restore"); Backups.found.needs = "9.9.9"; ctx.packages = new android.content.pm.PackageManager(); shot(v, out, "23e-restore-newer"); ctx.packages = null; Backups.found.needs = ""; v.height = 637; shot(v, out, "tb-restore"); v.height = 720;
                tap(v, 559, 534); say("Cancel leaves everything", Backups.found == null);
                sp.edit().putString("cloudToken", tk).putBoolean("odoKm", ok).remove("cloudBackupAt").apply(); Backups.said = null; }
            v.section = 6;
            tapOn(v, "Support Kilowatch"); say("Support opens", v.supportOpen); shot(v, out, "20c-support"); v.height = 637; shot(v, out, "tb-support"); v.height = 720;
            tap(v, 1375, 612); say("and closes", !v.supportOpen);
            tapOn(v, "Delete drives"); say("Delete drives asks first", had > 0 && Monitor.drives.history().size() == had);
            shot(v, out, "20-help-delete-drives");
            android.os.SystemClock.now += 7000;
            tapOn(v, "Delete drives"); say("and forgets the question after a while", Monitor.drives.history().size() == had);
            tapOn(v, "Tap again to delete"); say("tapped twice, they're gone", Monitor.drives.history().isEmpty());
            v.popupTitle = null;
            tapOn(v, "Keep a drive log"); say("the drive log switches off", !ctx.getSharedPreferences("settings", 0).getBoolean("driveLog", true));
            tapOn(v, "Include my drives"); shot(v, out, "20b-help-drives-off-and-exported");
            tapOn(v, "Keep a drive log");
        }
        // anything, anywhere
        {
            Snapshot drv = energy(20, 40, 0, 60, now), regen = energy(-40, 40, 10, 90, now), pk = energy(0, 62, 0, 125, now), none = new Snapshot(), dc = Decoder.decode(ac().set("FAST_CHARGING", 1).set("OBC_ACPWRDIS", 0).set("STD_CHA", 0), now);
            pk.park = true;
            Snapshot free = Decoder.decode(ac().set("CHG_STS", 0).set("STD_CHA", 0).set("OBC_ACPWRDIS", 0).set("MICOM_GEAR_P", 1), now);
            Snapshot[] all = { Decoder.decode(ac(), now), Decoder.decode(ac(), now), dc, drv, regen, pk, none, free };
            for (int k = 0; k < 4; k++) Monkey.run(v, all, 2500, 100 + k);
            // a car that leaves readings out, or sends nonsense
            java.util.Random rnd = new java.util.Random(7);
            Snapshot[] wild = new Snapshot[300];
            for (int k = 0; k < wild.length; k++) {
                Car c = ac();
                if (k % 3 == 1) c.set("FAST_CHARGING", 1).set("OBC_ACPWRDIS", 0).set("STD_CHA", 0);
                if (k % 3 == 2) c.set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("STD_CHA", rnd.nextInt(2)).set("EV_RDY", rnd.nextInt(3)).set("MICOM_GEAR_P", 1);
                for (String n : new java.util.ArrayList<String>(c.f.keySet())) {
                    int q = rnd.nextInt(10);
                    if (q < 2) c.f.remove(n); else if (q == 2) c.set(n, new int[] { 0, 1, 255, 1023, 65535, -1, 32767 }[rnd.nextInt(7)]);
                }
                for (String n : new java.util.ArrayList<String>(c.g.keySet())) {
                    int q = rnd.nextInt(6);
                    if (q == 0) c.g.remove(n); else if (q == 1) c.g.put(n, new int[c.g.get(n).length]); else if (q == 2) { int[] z = c.g.get(n).clone(); for (int i = 0; i < z.length; i++) z[i] = rnd.nextInt(256); c.g.put(n, z); }
                }
                wild[k] = Decoder.decode(c, now);
            }
            for (int k = 0; k < 4; k++) Monkey.run(v, wild, 2500, 200 + k);
        }
        saved();
        System.out.println("wrote " + out);
        System.exit(0);   // the random taps switch on the remote page's server and the like
    }

    static void say(String what, boolean ok) { System.out.println((ok ? "TAP ok   " : "AUDIT TAP FAIL ") + what); }

    /** a tap on what has this text on it, wherever it is; in a settings list, scrolled to first */
    /** is this text on the screen */
    static boolean shows(DashView v, String text) {
        android.graphics.Audit.start();
        v.onDraw(new Canvas(new BufferedImage(v.width, v.height, BufferedImage.TYPE_INT_ARGB)));
        return android.graphics.Audit.where(text) != null;
    }

    static void tapOn(DashView v, String text) {
        draw(v);
        for (float y = v.listY = 0; ; y += 200) {
            android.graphics.Audit.start();
            v.onDraw(new Canvas(new BufferedImage(v.width, v.height, BufferedImage.TYPE_INT_ARGB)));
            float[] at = android.graphics.Audit.where(text);
            if (at != null && v.page == 3 && y < v.listMax && at[1] > v.height * 0.85f) at = null;   // half off the list: scroll on
            if (at != null) { v.onTouchEvent(new MotionEvent(at[0], at[1])); return; }
            if (v.page != 3 || y >= v.listMax) break;
            v.listY = y + 200;
        }
        say("\"" + text + "\" is there to tap", false);
    }

    static void tap(DashView v, float x, float y) {
        shot(v, null, null);   // hit targets come from the last frame
        v.onTouchEvent(new MotionEvent(x, y));
    }

    static int audit;

    /** tap targets: 56 px or more each way as drawn (a press counts out to DashView.TOUCH), and none over another */
    static void taps(DashView v, String name) {
        java.util.List<float[]> q = v.targets();
        for (int i = 0; i < q.size(); i++) {
            float[] a = q.get(i);
            float w = a[2] - a[0], h = a[3] - a[1];
            String at = (int) a[0] + "," + (int) a[1] + " " + (int) w + "x" + (int) h;
            float min = CcncLook.now != null && !(v.page == 0 || v.page == 1 && !v.editing) ? 47 : 56;   // pages still drawn at 85 % there; a press counts further out (DashView.TOUCH)
            if (w < min || h < min) { System.out.println("AUDIT " + name + ": small target: " + at); audit++; }
            for (int j = 0; j < i; j++) {
                float[] b = q.get(j);
                float ow = Math.min(a[2], b[2]) - Math.max(a[0], b[0]), oh = Math.min(a[3], b[3]) - Math.max(a[1], b[1]);
                boolean inside = a[0] >= b[0] - 8 && a[2] <= b[2] + 8 && a[1] >= b[1] - 8 && a[3] <= b[3] + 8;
                boolean popup = a[1] == 24 && w == 800 || b[1] == 24 && b[2] - b[0] == 800;   // it lies over the page
                if (ow > 4 && oh > 4 && !inside && !popup) { System.out.println("AUDIT " + name + ": targets over each other: " + at + " and " + (int) b[0] + "," + (int) b[1] + " " + (int) (b[2] - b[0]) + "x" + (int) (b[3] - b[1])); audit++; }
            }
        }
    }

    /** the end of a drive's line: energy back and how it was driven; how: 1 fast and hard, -1 gently */
    static String style(float km, int m, int i, int how) {
        double v = (how > 0 ? 22.5 : how < 0 ? 14 : 17) + i % 3 * 0.4;   // m/s that air sees
        return "," + Math.round(m * (how > 0 ? 0.17 : how < 0 ? 0.31 : 0.23 + i % 4 * 0.01)) + ",0," + Math.round(km / (how > 0 ? 62 : 48) * 3600) + ":" + (140 + i * 7 % 90) + ":" + km * 0.99 + ":" + Math.round(v * v * km) + ":"
            + Math.round(km * (how > 0 ? 95 : how < 0 ? 38 : 62)) + ":" + km * 0.31 + ":" + km * (how > 0 ? 0.25 : 0.52) + ":" + (how > 0 ? 7 : i % 3) + ":" + (how > 0 ? 5 : i % 2) + ":" + (6 + i % 5);
    }

    static void trips(DashView v, File out, android.content.Context ctx, long now) throws Exception {
        // regular trips: four weeks, leaving an hour from now each day; the last one cold
        {
            Monitor.FileStore fs = new Monitor.FileStore(ctx.getFilesDir());
            StringBuilder db = new StringBuilder();
            float odo = 9000;
            for (int day = 28; day >= 1; day--) {
                float soc = 80;
                String[][] legs = day % 7 == 3 ? new String[][] { { "Home", "Mom's house", "48" }, { "Mom's house", "Home", "48.4" } } : new String[][] { { "Home", "Work", day == 9 ? "30" : "21.4" }, { "Work", "Home", "21.6" } };
                for (int k = 0; k < 2; k++) {
                    float km = Float.parseFloat(legs[k][2]); long at = now - day * 86400000L + 3600000L + k * 9 * 3600000L;
                    int m = (int) (km * (150 + day * 13 % 25) * (day == 1 && k == 1 ? 1.24 : 1)), c0 = (int) (km * (day == 1 && k == 0 ? 85 : 18 + (28 - day))), e0 = (int) (km * 9), b0 = day % 6 == 0 && k == 0 ? 500 : 0;
                    float use = (m + c0 + e0 + b0) / 774f;
                    db.append(at + "," + (at + (long) (km * 95000)) + "," + odo + "," + (odo + km) + "," + soc + "," + (soc - use) + "," + m + "," + c0 + "," + e0 + "," + b0 + "," + (day == 1 ? -9 : 12 - (28 - day) / 2) + ",0.1420," + legs[k][0] + "," + legs[k][1] + style(km, m, day * 2 + k, day == 1 && k == 1 ? 1 : day == 28 && k == 0 ? -1 : 0) + "\n");
                    odo += km; soc -= use + 0.5f;
                }
            }
            fs.write(com.nemesis.kilowatch.core.Drives.LOG, db.toString());
            Monitor.drives = new com.nemesis.kilowatch.core.Drives(fs);
            v.pixelMode = false; v.page = 0; v.popupTitle = null; Monitor.notice = null; Monitor.awaySession = null;
            String placeWas = Monitor.place; Monitor.place = "Home";
            Snapshot home = Decoder.decode(ac().set("CHG_STS", 0).set("STD_CHA", 0).set("OBC_ACPWRDIS", 0).set("MICOM_GEAR_P", 1), now);
            Monitor.latest = home; shot(v, out, "21-before-leaving");
            float soc = home.soc; home.soc = 21; shot(v, out, "21b-before-leaving-low"); home.soc = soc;
            v.height = 637; shot(v, out, "tb-before-leaving"); v.height = 720;
            v.page = 2; v.session = null; v.drive = null; v.trip = null; shot(v, null, null);
            tap(v, 1068, 72); say("the Trips tab", v.showTrips); shot(v, out, "22-trips");
            tap(v, 1200, 160); say("a trip opens", v.trip != null); shot(v, out, "22b-trip");
            v.height = 637; shot(v, out, "tb-trip"); v.height = 720;
            tap(v, 1800, 400); say("its last drive opens", v.drive != null); shot(v, out, "22c-trip-drive");
            v.drive = Monitor.drives.history().get(Monitor.drives.history().size() - 2); shot(v, out, "22d-drive-cold"); v.drive = Monitor.drives.history().get(0); shot(v, out, "22e-drive-good");
            tap(v, 1790, 68); shot(v, out, "22g-driving-first"); v.drive = Monitor.drives.history().get(Monitor.drives.history().size() - 1); shot(v, out, "22h-driving-hard"); themed(v, out, "driving");
            { Snapshot km = Monitor.latest; boolean mi = km.miles; km.miles = false; shot(v, out, "22i-driving-km"); km.miles = mi; }
            { com.nemesis.kilowatch.core.Style was = v.drive.style; v.drive.style = new com.nemesis.kilowatch.core.Style(); shot(v, out, "22j-driving-none"); v.drive.style = was; }
            tap(v, 1640, 68);
            tap(v, 240, 656); say("Back: the trip again", v.drive == null && v.trip != null);
            v.trip = "Home\nWork"; shot(v, out, "22f-trip-cold");
            tap(v, 240, 656); say("Back: the list", v.trip == null && v.showTrips);
            Monitor.place = placeWas;
        }
    }

    private static final BufferedImage CORNER = new BufferedImage(48, 27, BufferedImage.TYPE_INT_ARGB);

    /** the page worked out, not painted */
    static void draw(DashView v) {
        Canvas.dry = true;
        try { v.onDraw(new Canvas(CORNER)); } finally { Canvas.dry = false; }
    }

    static BufferedImage frame(DashView v) {
        BufferedImage img = new BufferedImage(v.width, v.height, BufferedImage.TYPE_INT_ARGB);
        v.onDraw(new Canvas(img));
        return img;
    }

    private static int off(int a, int b) {
        int m = 0;
        for (int k = 0; k < 24; k += 8) m = Math.max(m, Math.abs((a >> k & 255) - (b >> k & 255)));
        return m;
    }

    /** a switch of screens frame by frame: the rail stands still, the glow comes and goes evenly; and the Energy page's lights never jump */
    private static float thickWant;

    static void smooth(DashView v, File out, long now) throws Exception {
        Snapshot was = Monitor.latest;
        int[][] go = { { 0, 4 }, { 4, 0 }, { 3, 2 }, { 0, 3 } };
        Monitor.latest = energy(12, 62, 0, 125, now);
        for (int[] g : go) {
            v.page = g[0]; v.section = 0; v.session = null; v.drive = null; v.trip = null; frame(v);
            android.os.SystemClock.now += 10000;
            BufferedImage a = frame(v);
            v.page = g[1]; java.util.List<BufferedImage> l = new java.util.ArrayList<BufferedImage>();
            for (int i = 0; i < 18; i++) { l.add(frame(v)); android.os.SystemClock.now += 16; }
            BufferedImage end = l.get(17);
            int rail = 0, jump = 0, px = 1010, py = 466;
            for (BufferedImage f : l) for (int y = 0; y < v.height; y += 3) for (int x = 0; x < 102; x += 3) rail = Math.max(rail, off(f.getRGB(x, y), end.getRGB(x, y)));
            // a bare spot by the middle of the glow; the first frame has only the background there
            if (g[0] == 0 && g[1] == 4) { int last = l.get(0).getRGB(px, py); int first = off(last, end.getRGB(px, py)); for (BufferedImage f : l) { jump = Math.max(jump, off(last, f.getRGB(px, py))); last = f.getRGB(px, py); }
                say("the glow fades with the screen: starts " + first + " off, at most " + jump + " a frame", first >= 8 && jump <= first / 2 + 1); }
            say("the rail stands still from page " + g[0] + " to " + g[1] + " (" + rail + ")", rail == 0);
        }
        v.page = 4; frame(v); android.os.SystemClock.now += 5000; frame(v);
        java.util.Random q = new java.util.Random(4);
        float worst = 0, slow = 0, fast = 0; int kw = 8;
        float[] p = v.dotAt.clone();
        for (int i = 0; i < 2000; i++) {
            if (i % 33 == 0) { kw = i < 1000 ? q.nextInt(90) - 30 : 40; Monitor.latest = energy(kw, 20, 0, 125, now + i); }
            android.os.SystemClock.now += 30; draw(v);   // only where the lights are counts
            for (int k = 0; k < 4; k++) { float d = Math.abs(v.dotAt[k] - p[k]); d = Math.min(d, 1 - d); worst = Math.max(worst, d); if (i > 1300) { if (k == 0) fast += d; if (k == 2) slow += d; } p[k] = v.dotAt[k]; }
        }
        say(String.format(java.util.Locale.US, "the lights move evenly, whatever the reading does: at most %.3f of the way a frame", worst), worst < 0.06f);
        say(String.format(java.util.Locale.US, "and faster where more goes: %.1f times", fast / slow), fast > 3 * slow);
        // from braking to pulling away and back, a new reading a second: a ribbon grows and narrows, it never jumps, and is there before the next
        float most = 0, thick = v.flow.get(0), top = v.axis.get(0), scale = 0; boolean there = true, none = false;
        for (int i = 0; i < 240; i++) {
            if (i % 40 == 0) {
                if (i > 0) there &= Math.abs(Math.abs(v.flow.get(0)) - thickWant) < 0.01f;
                int k = i / 40; Monitor.latest = k % 3 == 2 ? energy(0, 20, 0, 125, now + 9000 + i) : energy(k % 3 == 0 ? -40 : 60, 20, 0, 125, now + 9000 + i);
                float[] w = com.nemesis.kilowatch.core.Power.now(Monitor.latest); float sum = 0; for (float x : w) sum += Math.abs(x);
                thickWant = Math.abs(w[0]) < 10 ? 0 : 62 * Math.abs(w[0]) / sum;
            }
            draw(v);
            most = Math.max(most, Math.abs(v.flow.get(0) - thick)); thick = v.flow.get(0);
            scale = Math.max(scale, Math.abs(v.axis.get(0) - top)); top = v.axis.get(0);
            none |= Math.abs(thick) < 4;
            android.os.SystemClock.now += 25;
        }
        say(String.format(java.util.Locale.US, "a ribbon glides: at most %.1f a frame, through nothing on the way to regen (%s), there within the second (%s)", most, none, there), most < 11 && none && there);
        Monitor.latest = energy(40, 75, 0, 125, now + 50000); draw(v); android.os.SystemClock.now += 900; draw(v);
        Monitor.latest = energy(-9, 75, 38, 125, now + 51000); draw(v);
        for (int ms = 0; ms < 700; ms += 175) { android.os.SystemClock.now += 175; shot(v, out, "16i-energy-glide-" + (ms + 175)); }
        android.os.SystemClock.now += 60000; Monitor.latest = energy(-40, 20, 0, 125, now + 99000); draw(v);
        say("opened again, the ribbons are where they belong at once", v.flow.get(0) < -50 && v.flow.get(8) == 1);
        Monitor.latest = was;
    }

    /** a screen in ccNC's look (CcncLook): its bars, themes, a made-up wallpaper and a wide font standing in for its own; then back */
    /** the same screen as the owner of an EV6 or an Ioniq 6 sees it */
    static void cars(DashView v, File dir, String name) {
        for (String[] m : new String[][] { { "CVEV", "ev6" }, { "CEEV", "ioniq6" } }) {
            DashView.carShown = m[0]; v.carImg = null; v.carTried = false;
            shot(v, dir, "25-" + m[1] + "-" + name);
        }
        DashView.carShown = null; v.carImg = null; v.carTried = false;
        // the owner's colour, on the page and where it's picked
        android.content.SharedPreferences sp = v.getContext().getSharedPreferences("settings", 0);
        for (String[] one : new String[][] { { null, "car_top.png" }, { "CVEV", "car_top_ev6.png" }, { "CEEV", "car_top_ioniq6.png" } }) {
            DashView.carShown = one[0]; v.carImg = null; v.carTried = false;
            for (com.nemesis.kilowatch.core.CarPaint.Paint x : com.nemesis.kilowatch.core.CarPaint.list(one[1])) { sp.edit().putString("carColor", x.id).apply(); shot(v, dir, "26-" + (one[0] == null ? "" : one[0].equals("CVEV") ? "ev6-" : "ioniq6-") + x.id + "-" + name); }
            int was = v.page, sec = v.section; v.page = 3; v.section = 0; v.menuSub = 1; shot(v, dir, "26-colors" + (one[0] == null ? "" : one[0].equals("CVEV") ? "-ev6" : "-ioniq6")); v.page = was; v.section = sec; v.menuSub = 0;
        }
        DashView.carShown = null; v.carImg = null; v.carTried = false;
        int was = v.page, sec = v.section; v.page = 3; v.section = 0; v.menuSub = 1; shot(v, dir, "26-colors");
        sp.edit().remove("carColor").apply(); v.menuSub = 0; shot(v, dir, "26-row"); v.page = was; v.section = sec;
        for (String[] x : new String[][] { { "nebula", "abyss-black" }, { "starfield", "abyss-black" }, { "day", "atlas-white" }, { "day", "abyss-black" } }) {   // hardest to see: black on the night sky, white on a light theme
            CcncLook.Theme t = CcncLook.builtIn(x[0], 0); if (t.wall != null) t.picture = sky(x[0].equals("starfield")); CcncLook.use(t); v.restyle();
            sp.edit().putString("carColor", x[1]).apply(); shot(v, dir, "26-" + x[0] + "-" + x[1] + "-" + name);
        }
        CcncLook.use(null); v.restyle();
        sp.edit().remove("carColor").apply();
    }

    /** every settings list, scrolled to its end */
    static void lists(DashView v, File dir, String name) {
        int[][] all = { { 0, 0, 0 }, { 0, 0, 1 }, { 1, 0, 0 }, { 2, 0, 0 }, { 2, 0, 1 }, { 3, 0, 0 }, { 4, 0, 0 }, { 4, 1, 0 }, { 4, 2, 0 }, { 4, 3, 0 }, { 5, 0, 0 }, { 6, 0, 0 } };
        for (int[] a : all) {
            v.page = 3; v.section = a[0]; v.remotePage = a[1]; v.menuSub = a[2];
            draw(v);
            for (int k = 0; k < 9; k++) {
                shot(v, dir, name + a[0] + a[1] + a[2] + "-" + k);
                if (v.listY >= v.listMax) break;
                v.listY += 420;
            }
        }
        v.section = v.remotePage = v.menuSub = 0;
    }

    static void themed(DashView v, File dir, String name) {
        CcncBar.title = "A song with quite a long title"; CcncBar.artist = "Someone"; CcncBar.at = 90000; CcncBar.length = 200000;
        for (String id : new String[] { "nebula", "starfield", "sunset", "day", "mono", "font" }) {
            CcncLook.Theme t = CcncLook.builtIn(id.equals("font") ? "nebula" : id, 0);
            if (t.wall != null) t.picture = sky(id.equals("starfield"));
            if (id.equals("font")) t.regular = t.semibold = t.numeric = android.graphics.Typeface.of("DejaVu Sans");
            CcncLook.use(t);
            v.restyle();
            shot(v, dir, "24-" + id + "-" + name);
        }
        if (name.equals("settings")) {   // the lists: every one of them to its end, and a finger on one
            CcncLook.Theme t = CcncLook.builtIn("nebula", 0); t.picture = sky(false); CcncLook.use(t); v.restyle();
            lists(v, dir, "24-list-");
            v.section = 6; v.remotePage = v.menuSub = 0; draw(v); v.listY = 0; draw(v);
            boolean open = v.supportOpen, news = v.newsDue;
            v.onTouchEvent(new MotionEvent(900, 240, MotionEvent.ACTION_DOWN));
            for (int y = 230; y >= 100; y -= 10) v.onTouchEvent(new MotionEvent(900, y, MotionEvent.ACTION_MOVE));
            v.onTouchEvent(new MotionEvent(900, 100, MotionEvent.ACTION_UP));
            say("ccNC settings: a drag scrolls and taps nothing", v.listY == 140 && v.supportOpen == open && v.newsDue == news && v.page == 3);
            v.section = 2; draw(v);
            say("ccNC settings: another section starts at the top", v.listY == 0);
            press(v, 900, 120); say("ccNC settings: a row opens its choices", v.menuSub == 1 && v.page == 3);
            draw(v); v.back(); say("ccNC settings: back closes them", v.menuSub == 0 && v.page == 3);
            v.section = 0;
        }
        if (name.equals("charging")) {   // the bottom row works: its tabs, and back out again
            press(v, 959, 670); say("ccNC look: a tab in the bottom row", v.page == 1);
            final DashView w = v;
            v.nav = new CcncBar.Nav() { public void back() { w.back(); } public void home() { } public void media() { } public boolean hasMedia() { return true; } };
            press(v, 82, 675); say("ccNC look: back goes to the Charging page", v.page == 0);
            v.nav = null; v.page = 1;
            say("ccNC look: back closes a page first, then Kilowatch", v.back() && v.page == 0 && !v.back());
            v.page = 3; v.supportOpen = true; shot(v, null, null);
            say("ccNC look: back closes a sheet, not the page", v.back() && !v.supportOpen && v.page == 3);
            v.page = 0;
        }
        CcncLook.use(null);
        v.restyle();
    }

    /** a tap on the screen itself, in its own pixels */
    static void press(DashView v, float x, float y) { tap(v, x, y); }

    /** something like a night sky: dark, with a few brighter clouds and stars */
    static android.graphics.Bitmap sky(boolean violet) {
        BufferedImage b = new BufferedImage(1920, 720, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = b.createGraphics();
        g.setColor(new java.awt.Color(0x05070C)); g.fillRect(0, 0, 1920, 720);
        java.util.Random q = new java.util.Random(5);
        int[][] at = violet ? new int[][] { { 200, 60, 700 }, { 900, 0, 500 }, { 1700, 700, 500 } } : new int[][] { { 620, 60, 420 }, { 820, 300, 480 }, { 1150, 520, 380 } };
        for (int[] c : at) {
            g.setPaint(new java.awt.RadialGradientPaint(c[0], c[1], c[2], new float[] { 0, 1 }, new java.awt.Color[] { new java.awt.Color(violet ? 0xB06A6A9C : 0xB05A7894, true), new java.awt.Color(0, true) }));
            g.fillRect(0, 0, 1920, 720);
        }
        for (int i = 0; i < 160; i++) { int a = 60 + q.nextInt(190); g.setColor(new java.awt.Color(255, 255, 255, a)); int z = 1 + q.nextInt(3); g.fillOval(q.nextInt(1920), q.nextInt(720), z, z); }
        return new android.graphics.Bitmap(b);
    }

    /** the pictures are packed and written beside the drawing, lightly packed: that took as long as drawing them */
    private static final java.util.concurrent.ExecutorService FILES = new java.util.concurrent.ThreadPoolExecutor(2, 2, 0, java.util.concurrent.TimeUnit.SECONDS,
        new java.util.concurrent.ArrayBlockingQueue<Runnable>(8), new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
    private static volatile Exception unsaved;

    private static void save(final BufferedImage img, final File f) {
        FILES.execute(new Runnable() { public void run() {
            try {
                javax.imageio.ImageWriter w = javax.imageio.ImageIO.getImageWritersByFormatName("png").next();
                javax.imageio.ImageWriteParam q = w.getDefaultWriteParam();
                q.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT); q.setCompressionQuality(0.7f);
                f.delete();
                javax.imageio.stream.ImageOutputStream o = javax.imageio.ImageIO.createImageOutputStream(f);
                try { w.setOutput(o); w.write(null, new javax.imageio.IIOImage(img, null, null), q); } finally { o.close(); w.dispose(); }
            } catch (Exception e) { unsaved = e; }
        } });
    }

    private static void saved() throws Exception {
        FILES.shutdown();
        if (!FILES.awaitTermination(120, java.util.concurrent.TimeUnit.SECONDS)) throw new Exception("the pictures aren't written");
        if (unsaved != null) throw unsaved;
    }

    static void shot(DashView v, File dir, String name) {
        if (dir == null) { draw(v); return; }
        BufferedImage img = new BufferedImage(v.width, v.height, BufferedImage.TYPE_INT_ARGB);
        int was = audit;
        android.graphics.Audit.start();
        android.graphics.Audit.onScreen = CcncLook.now != null && v.height == 720;
        v.onDraw(new Canvas(img));
        android.graphics.Audit.onScreen = false;
        if (!name.equals("0b-transition")) taps(v, name);
        if (!name.equals("0b-transition") && !v.pixelMode) for (String x : android.graphics.Audit.check(v.width, v.height)) { System.out.println("AUDIT " + name + ": " + x); audit++; }
        if (SAVE == null || audit > was || SAVE.contains(name)) save(img, new File(dir, name + ".png"));
        // a car's colours have their own dark and light themes (26-day-*, 26-nebula-*)
        if (LOOK == null || name.startsWith("26-") || CcncLook.now != null || v.pixelMode || v.height != 720 || v.width != 1920 || name.startsWith("0")) return;
        boolean atEnd = v.page == 3 && v.listMax > 0 && v.listY >= v.listMax;
        for (String id : LOOK.split(",")) {   // every screen in ccNC's look too, then as it was: the taps that follow use this frame's targets
            CcncLook.Theme l = CcncLook.builtIn(id, 0);
            if (l.wall != null) l.picture = sky(false);
            CcncLook.use(l); v.restyle();
            if (atEnd) { draw(v); v.listY = v.listMax; } // ccNC's bars leave less room for the list
            shot(v, dir, "look-" + id + "-" + name);
        }
        CcncLook.use(null); v.restyle();
        if (atEnd) { draw(v); v.listY = v.listMax; }
        draw(v);   // never on img again: it's still being written
    }

    /** KW_LOOK=nebula,day: every screen in these ccNC themes as well (look-*) */
    private static final String LOOK = System.getProperty("kw.look");

    /** KW_SAVE=main: every screen is still drawn and checked, but only these are saved, and any with an AUDIT line (all of them were 1,000 pictures, 308 MB, a build) */
    private static final java.util.Set<String> SAVE = !"main".equals(System.getProperty("kw.save")) ? null : new java.util.HashSet<String>(java.util.Arrays.asList(
        "0-with-top-bar", "1-charging", "1d-smart-charging-waiting", "1e-tonight-plan", "2-plan", "3-sent-popup", "4-places", "5-places-editing", "6-history", "7-session",
        "8a-settings-changes", "8b3-smart-charging-tonight", "8c-settings-keys-and-pop-ups", "8d-settings-rates", "8e-settings-remote-access", "8f-settings-backup", "8g-settings-help",
        "11-fast-charging", "12-conditioning", "14-parked-charge-port", "28-conditioning-off", "30-woken", "29-pop-info", "29-pop-done", "29-pop-notice", "29-pop-error", "15-whats-new", "27-cost-ask", "27-price-saved", "16-energy", "16j-energy-this-drive", "17-drives", "17b-drive", "17d-driving", "22b-trip", "26-colors",
        "look-nebula-1-charging", "look-nebula-2-plan", "look-nebula-6-history", "look-nebula-8a-settings-changes", "look-nebula-16-energy",
        "look-day-1-charging", "look-day-2-plan", "look-day-6-history", "look-day-8a-settings-changes", "look-day-16-energy"));
}
