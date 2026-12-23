import com.nemesis.kilowatch.core.*;
import com.nemesis.kilowatch.core.MqttTest;
import java.util.*;

/** Off-car tests for the decoder, the state rules and the session log, with a fake car. */
public class CoreTest {
    static int fails;
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }

    static class Fake implements CarSource {
        final Map<String, Integer> f = new HashMap<String, Integer>();
        final List<String> asked = new ArrayList<String>();
        Fake set(String k, int v) { f.put(k, v); return this; }
        public Integer flag(String n) { asked.add(n); return f.get(n); }
        public int[] group(String g) { asked.add(g); return null; }
    }
    static class Mem implements Sessions.Store {
        final Map<String, String> m = new HashMap<String, String>();
        public String read(String n) { return m.get(n); }
        public void write(String n, String t) { m.put(n, t); }
        public void append(String n, String l) { m.put(n, (m.containsKey(n) ? m.get(n) : "") + l + "\n"); }
        public void delete(String n) { m.remove(n); }
    }
    /** what a 2023 Ioniq 5 US 260903 sent while driving (2026-12-07 log); every value here was seen on the car */
    static Fake driving() { return new Fake().set("DISPLAY_SOC", 194).set("TARGET_SOC_SLOW", 200).set("TARGET_SOC_QUICK", 200)
        .set("BMS_EVENERGYCAPA", 38700).set("CHARGE_STATE", 10).set("CHG_STS", 0).set("STD_CHA", 0).set("STD_CHA_120V", 0)
        .set("FAST_CHARGING", 0).set("OBC_CHRGINLETTYP", 255).set("VCMS_CHRGINLETTYP", 5).set("OBC_CHG_FINISHED", 0)
        .set("VCMS_CHGSTOP_STA", 255).set("VCMS_CHGALARM_STA", 0).set("ALRAM_QUCKCHAR_FAIL", 0)
        .set("CHARGING_INTEGRATED_REM_TIME", 0).set("VCRM_QCHCHRGRMNTIMEVALCUSTOM", 9).set("VCRM_QCKCHRGPWR_CUSTOM", 5)
        .set("ELECTRIC_DTE", 270).set("DTE_SLOW_CHARGER_SOC", 460).set("DTE_QUICK_CHARGER_SOC", 460).set("TRIP_UNIT", 2)
        .set("EV_RDY", 1).set("VCU_RDY", 1).set("VCMS_RDY", 1).set("VCMS_V2LMODE", 1)
        .set("VCMS_V2L_EST_DISCHG_RMNTIME", 65535).set("VCU_DTE_V2L_VAL", 65535).set("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", 40)
        .set("VCMS_PWRDIS", 32767).set("OBC_ACPWRDIS", 0).set("EV_BATTERYCONDITIONING", 2).set("DATC_CLMTPWRCNSMPTN_W", 38)
        .set("LDC_LOADPWRSUMVAL", 1); }
    /** the same car a minute into Level 2 AC charging (same log, 17:13:36) */
    static Fake realAc() { return driving().set("DISPLAY_SOC", 191).set("ELECTRIC_DTE", 265).set("EV_RDY", 0)
        .set("STD_CHA", 1).set("CHG_STS", 1).set("VCMS_CHGALARM_STA", 8).set("OBC_ACPWRDIS", 66)
        .set("CHARGING_INTEGRATED_REM_TIME", 45); }
    /** plugged in at a 52 % battery, 80 % AC limit, charging */
    /** fast charging (DC), as the preview's fast-charging screen */
    static Fake dc() { return ac().set("FAST_CHARGING", 1).set("STD_CHA", 0).set("OBC_ACPWRDIS", 0).set("CHG_STS", 1); }

    static Fake ac() { return realAc().set("DISPLAY_SOC", 104).set("TARGET_SOC_SLOW", 160).set("TARGET_SOC_QUICK", 180)
        .set("ELECTRIC_DTE", 158); }
    static Fake notCharging(Fake f) { return f.set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0); }
    /** charging over and the cable out: ends a session (a pause while plugged in doesn't) */
    static Fake unplugged(Fake f) { return notCharging(f).set("STD_CHA", 0).set("STD_CHA_120V", 0).set("FAST_CHARGING", 0); }

    // a made-up car: off-peak 11 PM - 7 AM weekdays, 10 PM - 8:30 AM weekends; departure 1 7:30 weekdays with climate
    static final int[] ECON = { 23, 0, 7, 0, 22, 0, 8, 3, 1, 0, 0, 0 };
    static final int[] DEP = { 7, 3, 1, 1, 1, 1, 1, 0, 0, 1, 9, 0, 0, 0, 0, 0, 0, 1, 1, 0, 1, 20, 1, 0, 0, 22, 1, 1 };
    static Snapshot carWithPlan() {
        Fake f = driving().set("VCMS_CHGINCURRMODSTA", 1);
        Snapshot s = Decoder.decode(f, 0);
        s.groups.put("getLastEconomicChargeTime", ECON.clone());
        s.groups.put("getLastDepartTimeNClimateSet", DEP.clone());
        return s;
    }

    static void plans() {
        ChargePlan car = ChargePlan.fromCar(carWithPlan());
        check(car.acLimit == 100 && car.dcLimit == 100 && car.current == 0, "plan: limits 100/100, current Maximum (raw 1)");
        check(car.weekday[0] == 23 * 60 && car.weekday[1] == 7 * 60 && car.weekend[1] == 8 * 60 + 30, "plan: off-peak hours, 10-minute steps");
        check(car.offPeakMode == 1, "plan: off-peak mode kept raw");
        check(car.deps[0].on && car.deps[0].minutes == 7 * 60 + 30 && "Weekdays".equals(car.deps[0].days()) && car.deps[0].climate,
            "plan: departure 1 7:30 AM weekdays with climate");
        check(!car.deps[1].on && "Weekends".equals(car.deps[1].days()) && car.deps[1].defrost, "plan: departure 2 off, weekends, defrost");
        check(java.util.Arrays.equals(car.econArray(), java.util.Arrays.copyOf(ECON, 9)), "plan: unchanged off-peak gives back the car's 9 values");
        check(java.util.Arrays.equals(car.departArray(), DEP), "plan: unchanged departures give back the car's 28 values");

        ChargePlan want = new ChargePlan();
        want.name = "Daily";
        want.acLimit = 83;
        Changes ch = Changes.between(car, want);
        check(ch.commands == Changes.LIMITS && ch.list.size() == 1 && "100%".equals(ch.list.get(0).from) && "83%".equals(ch.list.get(0).to),
            "changes: only the AC limit, 100% -> 83%");
        check(ch.limitsRaw()[0] == 166 && ch.limitsRaw()[1] == 200, "changes: limits sent as half steps, DC kept (166, 200)");

        want = new ChargePlan();
        want.weekday = new int[] { 22 * 60 + 10, 6 * 60 };
        ChargePlan.Departure d = new ChargePlan.Departure();
        d.set = true; d.on = true; d.minutes = 8 * 60 + 50; d.days = new boolean[] { true, true, true, true, true, true, true }; d.climate = false; d.defrost = true;
        want.deps[1] = d;
        ch = Changes.between(car, want);
        check(ch.commands == (Changes.OFFPEAK | Changes.DEPARTURE), "changes: off-peak and departure only");
        int[] e = ch.result.econArray();
        check(e[0] == 22 && e[1] == 1 && e[2] == 6 && e[3] == 0 && e[4] == 22 && e[8] == 1, "changes: off-peak 10:10 PM - 6 AM, weekend and mode kept");
        int[] dp = ch.result.departArray();
        check(dp[10] == 8 && dp[11] == 5 && dp[12] == 1 && dp[18] == 1 && dp[19] == 1 && dp[24] == 0 && dp[27] == 1, "changes: departure 2 at 8:50, every day, on, defrost");
        check(dp[25] == 22 && dp[26] == 1 && dp[21] == 20 && dp[0] == 7, "changes: climate temperatures and departure 1 kept as read");

        ChargePlan same = new ChargePlan();
        same.acLimit = 100; same.current = 0;
        check(Changes.between(car, same).none(), "changes: a plan the car already has sends nothing");

        check(car.conditioning == 1, "plan: battery conditioning on (raw 2)");
        want = new ChargePlan();
        want.conditioning = 0;
        ch = Changes.between(car, want);
        check(ch.commands == Changes.CONDITIONING && "On".equals(ch.list.get(0).from) && "Off".equals(ch.list.get(0).to),
            "changes: conditioning only, On -> Off");
        Fake nc = driving(); nc.set("EV_BATTERYCONDITIONING", 0);
        ch = Changes.between(ChargePlan.fromCar(Decoder.decode(nc, 0)), want);
        check(ch.none() && ch.skipped.size() == 1, "changes: conditioning not sent while the car reports no value (0)");

        Snapshot bare = Decoder.decode(driving(), 0);
        ChargePlan noGroups = ChargePlan.fromCar(bare);
        want = new ChargePlan();
        want.weekday = new int[] { 0, 60 };
        want.current = 1;
        ch = Changes.between(noGroups, want);
        check(ch.none() && ch.skipped.size() == 2, "changes: nothing sent for settings the car hasn't reported");

        ChargePlan back = ChargePlan.decode(ch.result.with(want).encode());
        check(back != null && back.weekday[1] == 60 && back.current == 1, "plan: saved and read back");
        want = car.copy(); want.name = "Home";
        ChargePlan b2 = ChargePlan.decode(want.encode());
        check(b2 != null && b2.deps[0].same(car.deps[0]) && b2.deps[1].same(car.deps[1]) && "Home".equals(b2.name), "plan: departures saved and read back");
    }

    static void geofence() {
        ChargePlan home = new ChargePlan(), work = new ChargePlan(), away = new ChargePlan();
        home.name = "Home"; home.lat = 40.7128; home.lon = -74.0060; home.radius = 150;
        work.name = "Work"; work.lat = 40.7580; work.lon = -73.9855; work.radius = 200;
        away.name = "Anywhere else";
        ChargePlan[] pl = { home, work, away };
        double m = Geofence.meters(40.7128, -74.0060, 40.7580, -73.9855);
        check(Math.abs(m - 5300) < 150, "geofence: distance ~5.3 km (" + (int) m + " m)");
        Geofence g = new Geofence();
        check(g.update(40.80, -74.10, 10, false, pl) == -1 && g.at == -1, "geofence: far away, nothing");
        check(g.update(40.7129, -74.0061, 10, false, pl) == 0 && g.at == 0, "geofence: arriving home sends Home");
        check(g.update(40.7130, -74.0062, 10, false, pl) == -1, "geofence: once per arrival");
        check(g.update(40.7129, -74.0061, 10, true, pl) == -1, "geofence: plugging in after the arrival sends nothing more");
        check(g.update(40.7139, -74.0060, 10, false, pl) == -1 && g.at == 0, "geofence: 120 m out, still home (no flapping)");
        check(g.update(40.7146, -74.0060, 10, false, pl) == -1 && g.at == 0, "geofence: 200 m, inside the exit margin");
        check(g.update(40.7160, -74.0060, 10, false, pl) == -1 && g.at == -1, "geofence: 355 m, left home");
        check(g.update(40.7128, -74.0060, 400, false, pl) == -1, "geofence: a fix worse than the radius doesn't count");
        check(g.update(40.80, -74.10, 10, true, pl) == 2, "geofence: plugged in away from every spot sends Anywhere else");
        check(g.update(40.80, -74.10, 10, true, pl) == -1, "geofence: ... once");
        Geofence n = new Geofence();
        check(n.update(40.7129, -74.0061, 400, true, pl) == -1, "geofence: plugged in with a fix too rough to rule out home sends nothing");
        check(n.update(40.7129, -74.0061, 400, false, pl) == -1 && n.update(40.7146, -74.0060, 10, true, pl) == -1,
            "geofence: plugged in 200 m from home, inside the exit margin, isn't clearly away");
        ChargePlan[] none = { new ChargePlan(), new ChargePlan(), new ChargePlan() };
        check(!Geofence.awayArmed(none) && new Geofence().update(40.80, -74.10, 10, true, none) == -1,
            "geofence: with no spot saved, Anywhere else is never sent (it once overwrote 100% at home)");
        check(Geofence.awayArmed(pl), "geofence: with a spot saved, Anywhere else is armed");
        Geofence r = new Geofence(0, false);
        check(r.update(40.7128, -74.0060, 10, false, pl) == -1 && r.at == 0, "geofence: starting the car where it was parked isn't an arrival");
        ChargePlan back = ChargePlan.decode(home.encode());
        check(back != null && Math.abs(back.lat - 40.7128) < 1e-9 && back.radius == 150, "geofence: spot saved with the place");
        check(ChargePlan.decode(away.encode()) != null && Double.isNaN(ChargePlan.decode(away.encode()).lat), "geofence: no spot stays no spot");
    }

    static void stops() {
        Snapshot s = Decoder.decode(realAc().set("DISPLAY_SOC", 127).set("TARGET_SOC_SLOW", 160), 0);   // 63.5 %, AC limit 80
        ChargePlan p = Stop.plan(s);
        check(p != null && p.acLimit == 60 && p.dcLimit == -1, "stop: AC limit to 60% at 63.5%, DC left alone");
        Changes ch = Changes.between(ChargePlan.fromCar(s), p);
        check(ch.commands == Changes.LIMITS && ch.limitsRaw()[0] == 120 && ch.limitsRaw()[1] == 200, "stop: one setTargetSOC (120, 200)");
        check(Stop.plan(Decoder.decode(realAc().set("DISPLAY_SOC", 96), 0)) == null
            && Stop.why(Decoder.decode(realAc().set("DISPLAY_SOC", 96), 0)).contains("below 50%"), "stop: refused below 50% (the lowest limit)");
        check(Stop.plan(Decoder.decode(driving(), 0)) == null && Stop.why(Decoder.decode(driving(), 0)).contains("isn't charging"), "stop: refused when not charging");
        Snapshot dc = Decoder.decode(realAc().set("FAST_CHARGING", 1).set("DISPLAY_SOC", 150).set("TARGET_SOC_QUICK", 180), 0);
        p = Stop.plan(dc);
        check(p != null && p.dcLimit == 70 && p.acLimit == -1, "stop: on DC, the DC limit (75% -> 70%)");
        ch = Changes.between(ChargePlan.fromCar(s), Stop.resume(80, 100));
        check(ch.none(), "resume: nothing to send when the limits are already back");
    }

    static void fullCharges() {
        long now = 100L * FullCharge.DAY;
        Snapshot at = Decoder.decode(ac(), now);                    // 52 %, limits AC 80 / DC 90, charging on AC
        Snapshot up = Decoder.decode(ac().set("TARGET_SOC_SLOW", 200).set("TARGET_SOC_QUICK", 200), now);
        Snapshot full = Decoder.decode(notCharging(ac()).set("DISPLAY_SOC", 200).set("TARGET_SOC_SLOW", 200).set("TARGET_SOC_QUICK", 200), now);

        FullCharge f = new FullCharge();
        check(f.step(at, now, false) == null && !f.active(), "full: nothing asked, nothing sent");
        f.once = true;
        ChargePlan p = f.step(at, now, false);
        check(p != null && p.acLimit == 100 && p.dcLimit == 100 && f.prevAc == 80 && f.prevDc == 90 && f.kind == FullCharge.ONCE,
            "full, once: both limits to 100%, 80/90 kept to go back to");
        Changes ch = Changes.between(ChargePlan.fromCar(at), p);
        check(ch.commands == Changes.LIMITS && ch.limitsRaw()[0] == 200 && ch.limitsRaw()[1] == 200, "full, once: one setTargetSOC (200, 200)");
        check(f.step(at, now + 1000, false) == null && f.active() && !f.confirmed, "full: waits while the car still shows the old limit");
        check(f.step(up, now + 5000, false) == null && f.confirmed, "full: the car took 100%");
        Snapshot unplugged = Decoder.decode(driving().set("TARGET_SOC_SLOW", 200).set("TARGET_SOC_QUICK", 200).set("DISPLAY_SOC", 150), now);
        check(f.step(unplugged, now + FullCharge.DAY, false) == null && f.active(), "full: stays through unplugging and a drive until full");
        p = f.step(full, now + 2 * FullCharge.DAY, false);
        check(p != null && p.acLimit == 80 && p.dcLimit == 90 && !f.active() && !f.once && f.lastFull == now + 2 * FullCharge.DAY,
            "full: at 100% the limits go back to 80/90, once is done, the full charge noted");
        check(f.step(full, now + 2 * FullCharge.DAY + 5000, false) == null, "full: nothing more after it's done");

        // changed by hand after the car took 100%: leave it
        f = new FullCharge(); f.once = true;
        f.step(at, now, false); f.step(up, now + 5000, false);
        Snapshot hand = Decoder.decode(ac().set("TARGET_SOC_SLOW", 180).set("TARGET_SOC_QUICK", 200), now);
        check(f.step(hand, now + 10000, false) == null && !f.active() && !f.once && f.note.contains("by hand"), "full: a limit changed by hand stops it, nothing sent");
        // a remote stop lowers the limit: not a cancel
        f = new FullCharge(); f.once = true;
        f.step(at, now, false); f.step(up, now + 5000, false);
        Snapshot stopped = Decoder.decode(ac().set("TARGET_SOC_SLOW", 100).set("TARGET_SOC_QUICK", 200), now);
        check(f.step(stopped, now + 10000, true) == null && f.active(), "full: a remote stop isn't a cancel");
        // the car never shows 100%
        f = new FullCharge(); f.once = true;
        f.step(at, now, false);
        check(f.step(at, now + FullCharge.CONFIRM_MS + 1000, false) == null && !f.active() && f.note.contains("didn't take"), "full: given up if the car never takes 100%");

        // monthly: AC only, due 30 days after the last full charge
        f = new FullCharge(); f.monthly = true; f.lastFull = now - 10 * FullCharge.DAY;
        check(f.step(at, now, false) == null && f.nextDue() == now + 20 * FullCharge.DAY, "monthly: not due 10 days after a full charge");
        p = f.step(at, now + 20 * FullCharge.DAY, false);
        check(p != null && p.acLimit == 100 && p.dcLimit == -1 && f.kind == FullCharge.MONTHLY, "monthly: due after 30 days, AC limit only");
        ch = Changes.between(ChargePlan.fromCar(at), p);
        check(ch.limitsRaw()[0] == 200 && ch.limitsRaw()[1] == 180, "monthly: DC limit left at 90%");
        ChargePlan home = new ChargePlan(); home.name = "Home"; home.acLimit = 70; home.dcLimit = 80;
        ChargePlan kept = f.keep(home);
        check(kept.acLimit == 100 && kept.dcLimit == 80 && f.prevAc == 70 && home.acLimit == 70, "monthly: a place on arrival keeps 100% and becomes the limit to go back to");
        f.once = true;
        p = f.step(Decoder.decode(ac().set("TARGET_SOC_SLOW", 200), now), now + 20 * FullCharge.DAY + 1000, false);
        check(p != null && p.dcLimit == 100 && f.kind == FullCharge.ONCE && f.prevDc == 90, "monthly: 100% once asked meanwhile adds the DC limit");
        check(new FullCharge().nextDue() == -1, "monthly: off, never due");
        FullCharge none = new FullCharge(); none.monthly = true;
        check(none.due(now), "monthly: no full charge known, due now");

        // free hours somewhere: the monthly one waits for them, and goes back outside them
        TimeOfUse solar = new TimeOfUse(); solar.on = true; solar.start = 9 * 60; solar.end = 17 * 60;
        f = new FullCharge(); f.monthly = true; f.anyCheap = true; f.cheapHere = null;
        check(f.step(at, at(0, 12, 0), false) == null && !f.active(), "monthly + free hours: not at that place, waits");
        f.cheapHere = solar;
        check(f.step(at, at(0, 8, 0), false) == null && !f.active(), "monthly + free hours: at home before 9 AM, waits");
        p = f.step(at, at(0, 10, 0), false);
        check(p != null && p.acLimit == 100 && f.kind == FullCharge.MONTHLY, "monthly + free hours: at home at 10 AM, AC limit to 100%");
        f.step(Decoder.decode(ac().set("TARGET_SOC_SLOW", 200), now), at(0, 10, 1), false);
        p = f.step(Decoder.decode(ac().set("TARGET_SOC_SLOW", 200), now), at(0, 17, 5), false);
        check(p != null && p.acLimit == 80 && !f.active() && f.due(at(0, 17, 5)) && f.note.contains("outside the free hours"),
            "monthly + free hours: at 5 PM not full yet, back to 80% and still due");
        p = f.step(at, at(1, 9, 30), false);
        check(p != null && p.acLimit == 100, "monthly + free hours: raised again the next morning");
        f = new FullCharge(); f.once = true; f.anyCheap = true;
        check(f.step(at, at(0, 20, 0), false) != null && f.kind == FullCharge.ONCE, "100% once never waits for free hours");

        // cancelled by hand: limits back now, counts as the month's
        f = new FullCharge(); f.monthly = true;
        f.step(at, now, false);
        p = f.cancel(now + 1000);
        check(p != null && p.acLimit == 80 && !f.active() && f.skipped == now + 1000 && !f.due(now + 2000), "monthly: cancel puts 80% back, next one in 30 days");

        // saved and read back
        f = new FullCharge(); f.monthly = true; f.once = true;
        f.step(at, now, false);
        FullCharge g = FullCharge.decode(f.encode());
        check(g.monthly && g.once && g.kind == FullCharge.ONCE && g.prevAc == 80 && g.prevDc == 90 && g.raisedAt == now, "full: saved and read back");
        check(!FullCharge.decode("junk").active() && !FullCharge.decode(null).monthly, "full: a bad saved line is ignored");
        check(FullCharge.full(full) && !FullCharge.full(at), "full: 100% read as full, 52% not");
    }

    static void status() {
        Snapshot s = Decoder.decode(realAc(), 0);
        String j = StatusJson.of(s, null, null);
        check(j.contains("\"state\":\"ac\"") && j.contains("\"power_kw\":6.6") && j.contains("\"range\":265.0") && j.contains("\"range_unit\":\"mi\""),
            "status json: state, power, range in miles");
        check(!j.contains("VCMS") && !j.contains("PCID"), "status json: no raw signals");
        j = StatusJson.of(Decoder.decode(driving(), 0), null, null);
        check(j.contains("\"power_kw\":null") && j.contains("\"minutes_left\":null") && j.endsWith("}"), "status json: unknowns are null");
        check(j.contains("\"battery_temp_c\":null") && j.contains("\"conditioning\":null"), "status json: no battery temperature or indicator yet: null");

        Snapshot bc = Decoder.decode(driving().set("BCM_BATTCONDINDSTA", 1).set("XEV_MIN_BATT_TEMP", -5)
            .set("XEV_BATHEATPWRMONCON_W", 4200), 0);
        check(bc.condActive == 1 && bc.battTempC == -5 && bc.heaterW == 4200f, "conditioning: indicator on, battery -5 C, heating 4.2 kW");
        j = StatusJson.of(bc, null, null);
        check(j.contains("\"battery_temp_c\":-5.0") && j.contains("\"conditioning\":true"), "status json: battery temperature and conditioning");
        StatusJson.Extra x = new StatusJson.Extra();
        x.place = "Home"; x.precondition = "on"; x.fullCharge = "monthly"; x.fullChargeBack = "AC 80%";
        x.monthKwh = 120.4f; x.monthCost = 9.5f; x.monthFreeKwh = 40f;
        j = StatusJson.of(bc, null, null, x);
        check(j.contains("\"place\":\"Home\"") && j.contains("\"precondition\":\"on\"") && j.contains("\"full_charge\":\"monthly\"")
            && j.contains("\"full_charge_back\":\"AC 80%\"") && j.contains("\"month_free_kwh\":40.0") && j.contains("\"odometer\":") && j.contains("\"outside_temp_c\":") && j.contains("\"efficiency_unit\":") && j.endsWith("}"),
            "status json: place, preconditioning, full charge and the month");
        j = StatusJson.of(bc, null, null, new StatusJson.Extra());
        check(j.contains("\"full_charge\":\"none\"") && !j.contains("precondition") && j.contains("\"month_kwh\":null"), "status json: nothing under way");
        bc = Decoder.decode(driving().set("BCM_BATTCONDINDSTA", 7).set("XEV_MIN_BATT_TEMP", 99), 0);
        check(bc.condActive == -1 && bc.battTempC == Integer.MIN_VALUE, "conditioning: unknown indicator and 99 C taken as no reading");

        // the Precondition switch
        Precondition pc = new Precondition();
        Precondition.Starter st = new Precondition.Starter() {
            public void start() { } public void keepAlive() { } public void stop() { } };
        Snapshot cold = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 2), 0);
        check(pc.toggle(cold, null, 0) == 0 && pc.phase == Precondition.Phase.OFF && pc.note.contains("change charge settings"),
            "precondition: changes not allowed (no starter), nothing sent, says why");
        pc = new Precondition();
        check(pc.toggle(cold, st, 0) == 's' && pc.shownOn(cold), "precondition: cold, setting on, car on: start");
        check(pc.step(cold, 60000) == 'k' && pc.phase == Precondition.Phase.STARTING, "precondition: waiting for the car, keep alive");
        Snapshot warming = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 1).set("XEV_MIN_BATT_TEMP", 2), 0);
        check(pc.step(warming, 70000) == 'k' && pc.phase == Precondition.Phase.ON, "precondition: the car confirms: on");
        check(pc.step(cold, 900000) == 'x' && pc.phase == Precondition.Phase.OFF, "precondition: the car stops: off, stop sent");
        pc = new Precondition();
        pc.toggle(cold, st, 0);
        check(pc.step(cold, Precondition.CONFIRM_MS + 1) == 'x' && pc.phase == Precondition.Phase.STOPPING, "precondition: no confirmation in 2 minutes: cancel");
        check(new Precondition().suggest(cold) && new Precondition().status(cold, 0).startsWith("Cold battery"), "precondition: suggested on a cold battery, car on");
        Snapshot mild = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 15), 0);
        check(!new Precondition().suggest(mild), "precondition: not suggested at 15 C");
        pc = new Precondition();
        pc.toggle(cold, st, 0);
        check(!pc.suggest(cold), "precondition: not suggested while it runs");
        check(pc.step(cold, 1000) == 0 && pc.step(cold, 4999) == 0 && pc.step(cold, 5000) == 'k' && pc.step(cold, 6000) == 0,
            "precondition: kept alive every 5 s, not with every 1 s sample");
        Snapshot parked = Decoder.decode(driving().set("EV_RDY", 0).set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 1).set("XEV_MIN_BATT_TEMP", 2), 0);
        check(pc.step(parked, 7000) == 'x' && pc.phase == Precondition.Phase.STOPPING && pc.note.contains("switched off"),
            "precondition: the car switched off (not READY): cancel");
        pc = new Precondition();
        pc.toggle(cold, st, 0);
        Snapshot settingOff = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 1).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 2), 0);
        check(pc.step(settingOff, 3000) == 'x' && pc.note.contains("turned off"), "precondition: the setting turned off: cancel");
        pc = new Precondition(); pc.confirmMs = Precondition.CONFIRM_EV6_MS;
        pc.toggle(cold, st, 0);
        check(pc.step(cold, Precondition.CONFIRM_MS + 5000) == 'k' && pc.step(cold, Precondition.CONFIRM_EV6_MS + 1) == 'x', "precondition: an EV6 gets five minutes");
        pc = new Precondition();
        pc.toggle(cold, st, 0);
        check(pc.toggle(warming, st, 9000) == 'x' && pc.phase == Precondition.Phase.STOPPING, "precondition: switched off by the owner: cancel");
        Snapshot warm = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 24), 0);
        check(new Precondition().toggle(warm, st, 0) == 0, "precondition: battery already warm: nothing sent");
        Snapshot off = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 1).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 2), 0);
        check(new Precondition().toggle(off, st, 0) == 0, "precondition: setting off: nothing sent");
        check(new Precondition().shownOn(warming), "precondition: switch shows on while the car conditions on its own");
        check(new Precondition().offered(cold), "precondition: offered while driving");
        Snapshot acOff = Decoder.decode(ac(), 0);
        check(acOff.charging && !acOff.carOn && !new Precondition().offered(acOff), "precondition: not offered while AC charging with the car off");
        Precondition mine = new Precondition(); mine.phase = Precondition.Phase.ON;
        check(mine.offered(acOff), "precondition: still offered while our own request runs, so it can be stopped");
        pc = new Precondition();
        pc.step(warming, 0);
        check(pc.progress(warming) == 0f && pc.minutesLeft() == -1, "precondition: warming from 2 C: bar empty, no estimate yet");
        Snapshot w6 = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 1).set("XEV_MIN_BATT_TEMP", 6), 0);
        pc.step(w6, 8 * 60000);
        check(Math.abs(pc.progress(w6) - 4 / 19f) < 0.001 && pc.minutesLeft() == 30, "precondition: 2 -> 6 C in 8 min: 21% there, about 30 min left");
    }

    static void mqtt() {
        byte[] c = MqttTest.connect("kw", "u", "p");
        check(c[0] == 0x10 && c[1] == c.length - 2 && c[8] == 4 && c[9] == (byte) 0xC2, "mqtt: CONNECT with user and password, clean session");
        byte[] p = MqttTest.publish("kilowatch/status", "{}", true);
        check(p[0] == 0x31 && p[1] == 2 + 16 + 2, "mqtt: retained PUBLISH");
        byte[] big = MqttTest.publish("t", new String(new char[200]).replace('\0', 'x'), false);
        check(big[0] == 0x30 && (big[1] & 0xff) == (203 % 128 | 0x80) && big[2] == 1, "mqtt: length over 127 in two bytes");
        String d = Mqtt.discovery("kilowatch", Mqtt.SENSORS[0], "mi");
        check(d.contains("\"unique_id\":\"kilowatch_battery\"") && d.contains("value_json.battery"), "mqtt: Home Assistant discovery");
        for (String[] x : Mqtt.SENSORS) if (x[0].equals("month_kwh")) check(Mqtt.discovery("kilowatch", x, "mi").contains("\"state_class\":\"total_increasing\""), "mqtt: this month's energy for the Energy dashboard");
    }

    static void samples() {
        Mem m = new Mem();
        Sessions t = new Sessions(m);
        long sec = 1000;
        for (int i = 0; i <= 120; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i / 10), i * 5 * sec));
        Sessions.Session e = t.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 112), 121 * 5 * sec));
        java.util.List<float[]> sm = t.samples(e);
        check(sm.size() == 21 && Math.abs(sm.get(0)[2] - 6.6f) < 0.01 && sm.get(20)[0] == 10f, "samples: one every 30 s with power, 10 minutes");
        m = new Mem();
        Sessions t2 = new Sessions(m);
        t2.update(Decoder.decode(realAc(), 0));
        Sessions.Session tiny = t2.close();
        check(tiny == null && !m.m.containsKey("samples-0.csv"), "samples: dropped with a session too short to log");
    }

    static void placeRates() {
        ChargePlan w = new ChargePlan(); w.name = "Work"; w.acLimit = 70; w.rate = 0f;
        ChargePlan back = ChargePlan.decode(w.encode());
        check(back != null && back.rate == 0f && back.acLimit == 70, "place cost: free saved and read back");
        ChargePlan none = ChargePlan.decode(new ChargePlan().encode());
        check(none != null && Float.isNaN(none.rate), "place cost: none saved as none");
        ChargePlan old = ChargePlan.decode("Home|80|80|0|||0,-1,0,0,0,0|0,-1,0,0,0,0|40.1,-74.2,150");
        check(old != null && Float.isNaN(old.rate) && old.radius == 150, "place cost: a place saved before costs reads with none");
        check(Float.isNaN(w.copy().rate) == false && w.copy().rate == 0f, "place cost: kept by copy");

        Mem m = new Mem();
        Sessions t = new Sessions(m);
        t.homeRate = 0.17f;
        t.where = "Work"; t.whereRate = 0f;
        long sec = 1000;
        for (int i = 0; i <= 60; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i), i * 60 * sec));
        Sessions.Session e = t.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 160), 61 * 60 * sec));
        check(e != null && e.kwh > 1 && e.cost == 0f && "Work".equals(e.where), "place cost: a session at a free place costs nothing");
        Sessions.Session r = Sessions.Session.parse(e.csv());
        check(r != null && "Work".equals(r.where) && r.rate == 0f, "place cost: where and cost saved with the session");
        t.where = "Home"; t.whereRate = 0.12f;
        for (int i = 0; i <= 20; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i), (100 + i) * 60 * sec));
        e = t.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 120), 121 * 60 * sec));
        check(e != null && Math.abs(e.cost - e.kwh * 0.12f) < 0.001, "place cost: the place's own rate, not the AC rate");
        t.where = ""; t.whereRate = Float.NaN;
        for (int i = 0; i <= 20; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i), (200 + i) * 60 * sec));
        e = t.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 120), 221 * 60 * sec));
        check(e != null && Math.abs(e.cost - e.kwh * 0.17f) < 0.001 && Float.isNaN(e.rate), "place cost: no place, the AC rate");
        Sessions.Session oldS = Sessions.Session.parse("1,2,ac,50.0,60.0,7.74,1.32,,0,Daily");
        check(oldS != null && "".equals(oldS.where) && Float.isNaN(oldS.rate), "place cost: an older log line reads with no place");

        // a geofence over many places: the nearest spot that the car is in
        ChargePlan[] places = new ChargePlan[6];
        for (int i = 0; i < 6; i++) { places[i] = new ChargePlan(); places[i].name = "P" + i; }
        places[3].lat = 40.0; places[3].lon = -74.0;
        places[4].lat = 40.01; places[4].lon = -74.0;
        Geofence g = new Geofence();
        check(g.update(40.0101, -74.0, 10, false, places) == 4 && g.at == 4, "places: the fifth of six places found by its spot");
    }

    /** ms for a local time on Monday 2026-12-14 + days */
    static long at(int day, int h, int m) {
        Calendar c = Calendar.getInstance();
        c.clear(); c.set(2026, Calendar.DECEMBER, 14 + day, h, m, 0);
        return c.getTimeInMillis();
    }

    static void tempUnit() {
        Snapshot a = Decoder.decode(driving().set("TRIP_UNIT", 2).set("DATC_TEMP_UNIT", 1), 0);
        check(!a.fahrenheit && a.tempUnitFrom.equals("car"), "temperature unit: the car's own °C wins over miles");
        Snapshot b = Decoder.decode(driving().set("TRIP_UNIT", 1).set("DATC_TEMP_UNIT", 0).set("HU_REGION_US", 1), 0);
        check(b.fahrenheit && b.tempUnitFrom.equals("region"), "temperature unit: no valid setting, a US unit is °F");
        Snapshot c = Decoder.decode(driving().set("TRIP_UNIT", 2), 0);
        check(c.fahrenheit && c.tempUnitFrom.equals("distance"), "temperature unit: nothing else known, miles means °F");
        check(StatusJson.of(a, null, null).contains("\"temp_unit\":\"C\""), "temperature unit: in the status for the phone page");
    }

    static void offPeakMode() {
        check("Prioritize off-peak".equals(ChargePlan.modeName(2)) && "Off-peak only".equals(ChargePlan.modeName(3)) && "Off".equals(ChargePlan.modeName(0)),
            "off-peak option: decoded as the car's EV app uses it");
        Snapshot sn = carWithPlan();
        int[] econ = ECON.clone(); econ[8] = 2;
        sn.groups.put("getLastEconomicChargeTime", econ);
        ChargePlan car = ChargePlan.fromCar(sn);
        ChargePlan want = new ChargePlan(); want.offPeakMode = 3;
        Changes ch = Changes.between(car, want);
        check(ch.commands == Changes.OFFPEAK && ch.result.econArray()[8] == 3 && ch.list.get(0).to.equals("Off-peak only"),
            "off-peak option: Prioritize to Only, sent with the car's windows");
        econ = ECON.clone(); econ[8] = 0; sn.groups.put("getLastEconomicChargeTime", econ);
        car = ChargePlan.fromCar(sn);
        check(Changes.between(car, want).none(), "off-peak option: never switched on from off (that value isn't known)");
        ChargePlan back = ChargePlan.decode(want.encode());
        check(back != null && back.offPeakMode == 3, "off-peak option: saved with a place");
    }

    static void pauses() {
        long min = 60000;
        Mem m = new Mem();
        Sessions t = new Sessions(m);
        // solar: charges 30 min, a cloud stops it for 20 min while plugged in, charges 30 min more
        for (int i = 0; i <= 30; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i / 3), i * min));
        Sessions.Session e = null;
        for (int i = 31; i <= 50; i++) if (e == null) e = t.update(Decoder.decode(notCharging(realAc()).set("DISPLAY_SOC", 110), i * min));
        check(e == null && t.current() != null, "pause: 20 minutes stopped while plugged in, still one session");
        for (int i = 51; i <= 80; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 110 + (i - 51) / 3), i * min));
        e = t.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 120), 81 * min));
        check(e != null && e.start == 0 && e.end == 80 * min && e.soc0 == 50f && e.soc1 == 59.5f, "pause: logged as one session from the first start to the last charge");
        // a pause longer than an hour ends it at the last time it charged
        for (int i = 100; i <= 110; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 120 + (i - 100)), i * min));
        e = t.update(Decoder.decode(notCharging(realAc()).set("DISPLAY_SOC", 130), 150 * min));
        check(e == null, "pause: 40 minutes, still open");
        e = t.update(Decoder.decode(notCharging(realAc()).set("DISPLAY_SOC", 130), 171 * min));
        check(e != null && e.end == 110 * min, "pause: over an hour, ended at the last charge");
        // AC then DC is two sessions
        for (int i = 200; i <= 210; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 130 + (i - 200)), i * min));
        e = t.update(Decoder.decode(realAc().set("FAST_CHARGING", 1).set("DISPLAY_SOC", 141), 211 * min));
        check(e != null && "ac".equals(e.kind) && t.current() != null && "dc".equals(t.current().kind), "pause: AC then DC, two sessions");
    }

    static void dcRate() {
        DcRate r = new DcRate();
        // 77.4 kWh pack, 1 % every 30 s: 2 %/min = 120 %/h = 92.9 kW; the level in 0.5 % steps
        Snapshot first = null;
        float kw = Float.NaN;
        for (int i = 0; i <= 36; i++) {   // every 5 s for 3 min
            long t = 1000000 + i * 5000L;
            float soc = 40 + (float) Math.floor((i * 5000L / 30000.0) * 2) / 2f;
            Snapshot s = Decoder.decode(dc(), t);
            s.soc = soc; s.time = t;
            if (first == null) { first = s; check(Float.isNaN(r.kw(s, 77.4f)), "dc rate: nothing from one reading"); continue; }
            kw = r.kw(s, 77.4f);
            if (i == 6) check(Float.isNaN(kw), "dc rate: nothing under a minute");
        }
        check(kw > 85 && kw < 100, "dc rate: about 93 kW from 1 % per 30 s: " + kw);
        Snapshot a = Decoder.decode(ac(), 2000000);
        check(Float.isNaN(r.kw(a, 77.4f)), "dc rate: nothing while AC charging (and it forgets)");
    }

    static void plugReminder() {
        check("At Home with 34% (below 50%): plug in?".equals(PlugReminder.message("Home", false, 34.4f, false, 50)), "plug reminder: below the level");
        check(PlugReminder.message("Home", false, 50f, false, 50) == null, "plug reminder: at the level, nothing");
        check(PlugReminder.message("Home", false, 20f, true, 50) == null, "plug reminder: plugged in, nothing");
        check(PlugReminder.message("Anywhere else", true, 20f, false, 50) == null, "plug reminder: never for Anywhere else");
        check(PlugReminder.message("Home", false, Float.NaN, false, 50) == null, "plug reminder: no level read, nothing");
        check(PlugReminder.level("35%") == 35 && PlugReminder.level("5") == 10 && PlugReminder.level("x") == PlugReminder.DEFAULT_BELOW,
            "plug reminder: typed levels kept to 10-100 %");
    }

    static void dcService() {
        check(Decoder.dcPower(23150, 0) == 231.5f, "dc power: mains power, kW x100");
        check(Decoder.dcPower(0, 9870) == 98.7f, "dc power: EVSE power when mains is 0");
        check(Math.abs(Decoder.dcPower(0, 5000000) - 50f) < 0.01f, "dc power: watts taken as watts");
        check(Float.isNaN(Decoder.dcPower(-1, -1)) && Float.isNaN(Decoder.dcPower(0, 0)), "dc power: none read, NaN (DcRate estimates)");
        Snapshot s = Decoder.decode(dc().set("HS_CCM_EVSEMAINSPWR", 0).set("HS_VCMS_EVSEPWRDIS", 15000).set("BCM_VCMS_CHGPWRDERATING", 2), 1000);
        check(s.powerKw == 150f && s.derated, "dc power: decoded from the service, derating shown");
    }

    static void portDoor() {
        check(Decoder.decode(ac().set("BCM_CDM_STATE", 1), 1000).portDoor == 1, "charge port door: 1 open");
        check(Decoder.decode(ac().set("BCM_CDM_STATE", 2), 1000).portDoor == 2, "charge port door: 2 closed");
        check(Decoder.decode(ac().set("BCM_CDM_STATE", 0), 1000).portDoor == 0 && Decoder.decode(ac(), 1000).portDoor == 0,
            "charge port door: anything else, or not read, unknown");
    }

    // ---- smart charging: learning and the night's plan (UTC so the times read plainly)
    static final java.util.TimeZone UTC = java.util.TimeZone.getTimeZone("UTC");
    static final long DAY = 24 * 3600000L;
    // 2026-12-07 was a Monday (UTC midnight)
    static final long MON = 1796601600000L;

    static long jt(int dayOffset, int h, int m) { return MON + dayOffset * DAY + h * 3600000L + m * 60000L; }

    /** plugged in at Home at 18:30 each evening, unplugged at the given minute the next morning */
    static java.util.List<Habits.Event> nights(int weeks, int weekdayMin, int weekendMin) {
        java.util.List<Habits.Event> ev = new java.util.ArrayList<Habits.Event>();
        for (int d = 0; d < weeks * 7; d++) {
            int dow = d % 7;   // the morning's day: Mon 0
            int m = dow < 5 ? weekdayMin : weekendMin;
            if (m < 0) continue;
            ev.add(new Habits.Event(jt(d - 1, 18, 30), true, "Home", 40));
            ev.add(new Habits.Event(jt(d, m / 60, m % 60), false, "Home", 80));
        }
        return ev;
    }

    static void habits() {
        java.util.List<Habits.Event> ev = nights(3, 7 * 60 + 40, 9 * 60 + 30);
        long now = jt(21, 19, 0);   // Monday evening, week 4
        Habits.Departures d = Habits.departures(ev, "Home", now, UTC);
        check(d.minute[0] == 460 && d.minute[4] == 460 && d.minute[5] == 570 && d.minute[6] == 570, "habits: weekdays 7:40, weekends 9:30");
        check("weekdays 7:40 AM, weekends 9:30 AM".equals(Habits.describe(d)), "habits: described: " + Habits.describe(d));
        check(Habits.next(d, now, UTC) == jt(22, 7, 40), "habits: next departure is tomorrow 7:40");
        check(Habits.departures(ev, "Work", now, UTC).total == 0, "habits: another place learns nothing from Home");
        // too few: two weeks of Saturdays only
        java.util.List<Habits.Event> few = new java.util.ArrayList<Habits.Event>();
        few.add(new Habits.Event(jt(4, 19, 0), true, "Home", 40)); few.add(new Habits.Event(jt(5, 9, 0), false, "Home", 80));
        check(!Habits.departures(few, "Home", now, UTC).any(), "habits: one departure isn't a habit");
        // a short top-up isn't a departure
        java.util.List<Habits.Event> top = new java.util.ArrayList<Habits.Event>();
        for (int k = 0; k < 6; k++) { top.add(new Habits.Event(jt(k, 12, 0), true, "Home", 40)); top.add(new Habits.Event(jt(k, 13, 0), false, "Home", 50)); }
        check(Habits.departures(top, "Home", now, UTC).total == 0, "habits: an hour's top-up isn't a departure");
        // one 4 am outlier among 7:40s doesn't move it, and the early side is taken
        java.util.List<Habits.Event> odd = nights(2, 7 * 60 + 40, -1);
        odd.add(new Habits.Event(jt(13, 19, 0), true, "Home", 40)); odd.add(new Habits.Event(jt(14, 4, 0), false, "Home", 80));
        check(Habits.departures(odd, "Home", jt(14, 19, 0), UTC).minute[0] == 460, "habits: a one-off 4:00 is left out");
        // no departure learned for the weekend: nothing to aim for on Friday night
        java.util.List<Habits.Event> wk = nights(3, 7 * 60 + 40, -1);
        check(Habits.next(Habits.departures(wk, "Home", jt(18, 20, 0), UTC), jt(18, 20, 0), UTC) < 0,
            "habits: Friday night, no usual Saturday departure: none");
        // outing use: 80 at unplug, 62 at the next plug-in
                java.util.List<Habits.Event> trips = new java.util.ArrayList<Habits.Event>();
        for (int k = 0; k < 6; k++) { trips.add(new Habits.Event(jt(k, 8, 0), false, "Home", 80)); trips.add(new Habits.Event(jt(k, 18, 0), true, "Home", 65 - k)); }
        check(Habits.outingUse(trips, jt(7, 0, 0)) == 18f, "habits: outing use median: " + Habits.outingUse(trips, jt(7, 0, 0)));
        // charging speed from Home's AC sessions
        java.util.List<Sessions.Session> h = new java.util.ArrayList<Sessions.Session>();
        for (int k = 0; k < 3; k++) {
            Sessions.Session x = new Sessions.Session();
            x.kind = "ac"; x.where = "Home"; x.start = jt(k, 19, 0); x.end = jt(k, 22, 0); x.kwh = 21 + k * 0.3f;
            h.add(x);
        }
        check(Math.abs(Habits.rateKw(h, "Home") - 7.1f) < 0.01f, "habits: charging speed at Home: " + Habits.rateKw(h, "Home"));
        check(Float.isNaN(Habits.rateKw(h, "Work")), "habits: no speed for a place with no sessions");
    }

    static void justInTime() {
        long now = jt(0, 19, 0);
        long dep = jt(1, 7, 40);
        // 40 -> 80 % of 77.4 kWh = 30.96 kWh at 7.2 kW x 1.15 = 4.95 h; ready 7:10 - 4:57 - 10 min wake = 2:03 -> 2:00
        JustInTime.Plan p = JustInTime.plan(now, 40, 80, 77.4f, 7.2f, dep, 30, null, false, UTC);
        check(p != null && p.startMin == 2 * 60 && p.endMin == 9 * 60 + 40 && p.ready == jt(1, 7, 10),
            "just in time: starts 2:00, window to 9:40, ready 7:10: " + (p == null ? JustInTime.why : Habits.clock(p.startMin) + "-" + Habits.clock(p.endMin)));
        check(JustInTime.plan(now, 79.5f, 80, 77.4f, 7.2f, dep, 30, null, false, UTC) == null, "just in time: already at the limit, nothing");
        check(JustInTime.plan(jt(1, 2, 0), 40, 80, 77.4f, 7.2f, dep, 30, null, false, UTC) == null, "just in time: needs to start now, nothing");
        check(JustInTime.plan(now, 40, 80, 77.4f, Float.NaN, dep, 30, null, false, UTC) == null, "just in time: speed not learned, nothing");
        // the owner's own off-peak hours 23:00-6:00 (only): it starts later inside them and is done by their end,
        // 6:00, not by 7:10 (the car stops at 6:00): 1.24 h + 10 min before 6:00 = 4:36 -> 4:30
        p = JustInTime.plan(now, 70, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC);
        check(p != null && p.startMin == 4 * 60 + 30 && p.endMin == 6 * 60 && p.ready == jt(1, 6, 0),
            "just in time: inside the owner's window, done by its end: "
            + (p == null ? JustInTime.why : Habits.clock(p.startMin) + "-" + Habits.clock(p.endMin)));
        // 40 -> 80 % there: 4.95 h before 6:00 - 10 min = 0:53 -> 0:50 (before the fix: 2:00, cut off at 6:00 near 70 %)
        p = JustInTime.plan(now, 40, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC);
        check(p != null && p.startMin == 50 && p.endMin == 6 * 60, "just in time: a long charge still fits the owner's end: "
            + (p == null ? JustInTime.why : Habits.clock(p.startMin) + "-" + Habits.clock(p.endMin)));
        // with "prefer off-peak" (not only) the car may go on after the end: ready by the departure as before
        p = JustInTime.plan(now, 70, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, false, UTC);
        check(p != null && p.startMin == 5 * 60 + 40, "just in time: prefer off-peak: ready by the departure");
        check(JustInTime.plan(now, 5, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC) == null,
            "just in time: never earlier than the owner's off-peak start");
    }

    /** a stand-in car for a climate run: what's asked of it, and what it answers */
    static class ClimateCar implements ClimateRun.Car {
        long t = 1000000;
        boolean net, netWorks = true, air, airWorks = true, park = true, fault, keep, stopFails, startThrows;
        int ready = 0, readyAt = -1, offAt = -1;
        float soc = 60;
        long airSince;
        StringBuilder did = new StringBuilder();
        void d(String x) { did.append(x).append(' '); }
        int mins() { return air ? (int) ((t - airSince) / 60000) : -1; }
        public void keepPower(boolean on) { keep = on; d(on ? "keep" : "letgo"); }
        boolean wakeThrows, up = true;
        int answers = -1, wakes;   // asleep: the wake-up request it answers
        public boolean awake() { return up; }
        public void wakeBus() { d("wake"); if (++wakes == answers) up = true; if (wakeThrows) throw new IllegalStateException("no such call"); }
        int needs = -1;   // the relay mode it takes, -1 any
        public void network(boolean on, int relay) { if (!on || (netWorks && (needs < 0 || needs == relay))) net = on; d(on ? "net" + relay : "netoff"); }
        public boolean networkOn() { return net; }
        public int ready() { return readyAt >= 0 && mins() >= readyAt ? 1 : ready; }
        public boolean park() { return park; }
        public boolean fault() { return fault; }
        public float soc() { return soc; }
        public int blower() { return air && !(offAt >= 0 && mins() >= offAt) ? 4 : 0; }
        public void start(int temp, boolean defrost) {
            d("start" + temp + (defrost ? "d" : ""));
            if (airWorks) { air = true; airSince = t; }
            if (startThrows) throw new IllegalStateException("gone");
        }
        public void stop() { d("stop"); if (stopFails) throw new IllegalStateException("gone"); air = false; }
        public void stopEnd() { d("end"); }
        public void sleep(long ms) { t += ms; }
        public long now() { return t; }
        public void log(String l) { }
    }

    static void climateRun() {
        final boolean[] halt = { false };
        final long[] until = { 0 };
        ClimateRun.Control go = new ClimateRun.Control() {
            public boolean stopped() { return halt[0]; }
            public void running(long u) { until[0] = u; }
        };
        String back = "stop end netoff letgo ";
        ClimateCar c = new ClimateCar();
        ClimateRun.Result r = ClimateRun.run(c, go, 16, true, 10);
        check(r.ran && r.text.equals("Climate ran for 10 min."), "a normal run: " + r.text);
        check(c.did.toString().equals("keep wake net0 start16d " + back), "asked in the car's own order, all put back: " + c.did);
        check(!c.air && !c.net && !c.keep, "nothing left on");
        check(until[0] > 0, "the screen knows until when");

        c = new ClimateCar(); c.ready = 1;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(!r.ran && c.did.length() == 0, "car already on: nothing sent at all");
        String[] bad = { "gear", "soc?", "soc", "fault", "ready?" };
        for (String b : bad) {
            c = new ClimateCar();
            if (b.equals("gear")) c.park = false;
            if (b.equals("soc?")) c.soc = Float.NaN;
            if (b.equals("soc")) c.soc = 19;
            if (b.equals("fault")) c.fault = true;
            if (b.equals("ready?")) c.ready = -1;
            r = ClimateRun.run(c, go, 16, false, 10);
            check(!r.ran && !c.did.toString().contains("start") && c.did.toString().endsWith("netoff letgo "), b + ": no climate asked, network let go: " + c.did);
        }
        c = new ClimateCar(); c.netWorks = false;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(!r.ran && c.did.toString().equals("keep wake net0 net3 net1 netoff letgo "), "network never up: bus woken, three tries, then let go: " + c.did);
        c = new ClimateCar(); c.up = false; c.answers = 3;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(r.ran && c.did.toString().startsWith("keep wake wake wake net0 start16 "), "asleep: woken until it answers, then the network: " + c.did);
        c = new ClimateCar(); c.up = false; c.netWorks = false;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(!r.ran && c.did.toString().equals("keep wake wake wake wake net0 wake net3 wake net1 netoff letgo "), "never answers: a set number of requests, the network tried all the same, let go: " + c.did);
        c = new ClimateCar(); c.needs = 3;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(r.ran && c.did.toString().startsWith("keep wake net0 net3 start16 "), "takes only mode 3: found on the second try");
        c = new ClimateCar(); c.net = true;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(r.ran && c.did.toString().equals("keep net0 start16 " + back), "network on already: taken over, no waking");
        c = new ClimateCar() { int n; boolean cut; public void start(int temp, boolean d) { if (++n > 1) super.start(temp, d); else d("lost"); }
            public void sleep(long ms) { super.sleep(ms); if (n == 1 && !cut) { cut = true; net = false; } } };
        c.net = true;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(r.ran && c.did.toString().equals("keep net0 lost net0 start16 " + back), "the car's check ends and takes the network: asked again, climate too: " + c.did);
        c = new ClimateCar() { boolean cut; public void sleep(long ms) { super.sleep(ms); if (mins() >= 3 && !cut) { cut = true; net = false; } } };
        r = ClimateRun.run(c, go, 16, false, 10);
        check(r.ran && r.text.equals("Climate ran for 10 min.") && c.net == false && c.did.toString().contains("start16 net0 stop"), "network lost in the middle: asked again: " + c.did);
        c = new ClimateCar(); c.wakeThrows = true;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(r.ran, "the bus can't be woken: the network is still tried");
        c = new ClimateCar(); c.airWorks = false;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(!r.ran && c.did.toString().endsWith(back), "car doesn't start climate: the request is taken back");
        c = new ClimateCar(); c.readyAt = 4;
        r = ClimateRun.run(c, go, 16, false, 20);
        check(r.ran && c.did.toString().endsWith("start16 end netoff letgo ") && r.text.contains("switched on"), "driver gets in: climate isn't switched off, only our request ends: " + c.did);
        c = new ClimateCar(); c.offAt = 3;
        r = ClimateRun.run(c, go, 16, false, 20);
        check(r.ran && r.text.contains("ended climate early") && c.did.toString().endsWith(back), "car ends it itself");
        c = new ClimateCar(); c.startThrows = true;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(c.did.toString().endsWith(back) && !c.air, "a failed call may have got through: stopped all the same");
        c = new ClimateCar(); c.stopFails = true;
        r = ClimateRun.run(c, go, 16, false, 10);
        check(c.did.toString().endsWith("end netoff letgo ") && r.text.contains("didn't go back"), "stop failing doesn't keep the network on, and is said");
        c = new ClimateCar() { public float soc() { return mins() >= 5 ? 19 : 60; } };
        r = ClimateRun.run(c, go, 16, false, 30);
        check(r.text.contains("below 20%") && c.did.toString().endsWith(back), "low battery ends it");
        c = new ClimateCar() { public void sleep(long ms) { super.sleep(ms); if (mins() >= 2) halt[0] = true; } };
        r = ClimateRun.run(c, go, 16, false, 30);
        check(r.text.equals("Climate stopped.") && c.did.toString().endsWith(back), "the owner stops it");
        halt[0] = false;
        // the clock set back an hour in the middle doesn't stretch it
        final long[] slept = { 0 };
        c = new ClimateCar() { boolean once; public void sleep(long ms) { slept[0] += ms; super.sleep(ms); if (!once && slept[0] > 120000) { once = true; t -= 3600000; airSince -= 3600000; } } };
        ClimateRun.run(c, go, 16, false, 10);
        check(slept[0] < 11 * 60000, "clock set back: still about 10 min (" + slept[0] / 1000 + " s)");
        c = new ClimateCar();
        check(!ClimateRun.run(c, go, 27, false, 10).ran && !ClimateRun.run(c, go, 16, false, 60).ran && c.did.length() == 0, "out-of-range temperature or time: nothing sent");
    }

    static void climateTest() {
        final int w = ClimateTest.WAITING, t = ClimateTest.TIMER, l = ClimateTest.TIMER_LONG;
        check(ClimateTest.next(ClimateTest.OFF, 99999, 0, true) == ClimateTest.Do.NOTHING, "quick test: off");
        check(ClimateTest.next(w, -1, 60000, false) == ClimateTest.Do.NOTHING, "quick test: still driving");
        check(ClimateTest.next(w, 0, 60000, false) == ClimateTest.Do.NEXT, "quick test: switched off");
        check(ClimateTest.next(t, 200000, 300000, false) == ClimateTest.Do.ARM, "quick test: still up after it");
        check(ClimateTest.next(t, 0, -1, true) == ClimateTest.Do.RUN, "quick test: started by the timer, clock unset");
        check(ClimateTest.next(t, -1, 300000, true) == ClimateTest.Do.END_DRIVEN, "quick test: driven");
        check(ClimateTest.next(w, 40000, ClimateTest.GIVE_UP + 1, false) == ClimateTest.Do.END_LATE, "quick test: forgotten");
        check(ClimateTest.after(w) == t && ClimateTest.after(t) == l && ClimateTest.after(l) == ClimateTest.OFF, "quick test: steps");
    }

    static void climatePlan() {
        java.util.TimeZone tz = java.util.TimeZone.getTimeZone("America/New_York");
        java.util.Calendar k = java.util.Calendar.getInstance(tz);
        k.set(2026, java.util.Calendar.DECEMBER, 22, 17, 0, 0); k.set(java.util.Calendar.MILLISECOND, 0);   // a Tuesday
        long tue5pm = k.getTimeInMillis(), h = 3600000L, min = 60000L;
        ClimatePlan p = new ClimatePlan();
        check(p.next(tue5pm, tz) == 0 && p.wakeIn(tue5pm, tz) == 0, "off: nothing next, no wake");
        p.on = true; p.changed(tue5pm);
        for (int i = 0; i < 5; i++) p.starts.get(0).days[i] = true;
        long wed = tue5pm + 14 * h + 30 * min;
        check(p.next(tue5pm, tz) == wed, "weekdays 7:30 AM: tomorrow");
        check(p.wakeIn(tue5pm, tz) == 14 * 60 + 27, "wakes 3 min before");
        check(p.wakeIn(tue5pm - 3 * h, tz) == ClimatePlan.WAKE_MAX, "further off than the timer goes: 15 h, then again");
        check(p.due(wed - min, tz) == 0 && p.soon(wed - min, tz), "a minute before: awake, not started");
        check(p.due(wed + 5000, tz) == wed && p.due(wed + 19 * min, tz) == wed, "due at its time, and up to 20 min late");
        check(p.missed(wed + 19 * min, tz) == 0 && p.missed(wed + 21 * min, tz) == wed, "later than that: missed");
        p.finished(wed, true, tz);
        check(p.on && p.due(wed + min, tz) == 0 && p.next(wed + min, tz) == wed + 24 * h, "runs once a day");
        long fri = wed + 48 * h;
        p.idleRuns = 0; p.finished(fri, true, tz);
        check(p.next(fri + h, tz) == fri + 72 * h, "Friday to Monday");
        p.finished(fri + 72 * h, true, tz); p.finished(fri + 96 * h, true, tz);
        check(p.paused() && p.next(fri + 97 * h, tz) == 0 && p.missed(fri + 200 * h, tz) == 0, "three runs without a drive: paused");
        p.pause = false;
        check(!p.paused() && p.next(fri + 97 * h, tz) > 0, "pausing switched off: goes on");
        ClimatePlan pq = ClimatePlan.decode(p.encode());
        check(!pq.pause && pq.pauseAfter == 3 && pq.idleRuns == p.idleRuns, "pause choice kept");
        pq.pause = true; pq.pauseAfter = pq.idleRuns + 1;
        check(!pq.paused(), "a higher number: not yet");
        pq.idleRuns++;
        check(pq.paused() && ClimatePlan.decode(pq.encode()).paused(), "then paused");
        pq = ClimatePlan.decode("1,450,1111100,16,0,10,0,3");
        check(pq.on && pq.pause && pq.pauseAfter == 3 && pq.paused(), "a plan from before the choice");
        check(ClimatePlan.clampPause(0) == 1 && ClimatePlan.clampPause(99) == ClimatePlan.PAUSE_MAX, "pause number kept in range");
        p.changed(fri + 97 * h);
        check(p.next(fri + 97 * h, tz) == fri + 120 * h, "going on after a pause");

        ClimatePlan o = new ClimatePlan();
        o.on = true; o.starts.get(0).minutes = 17 * 60 + 30; o.changed(tue5pm);
        long at = tue5pm + 30 * min;
        check(o.starts.get(0).once() && o.next(tue5pm, tz) == at, "no day: once, today");
        check(o.next(at + h, tz) == 0 && o.missed(at + h, tz) == at, "missed once doesn't move to tomorrow");
        o.finished(at, true, tz);
        check(!o.on, "once: off after it");
        o.turn(true); o.changed(at + min);
        check(o.next(at + min, tz) == at + 24 * h, "set after today's time: tomorrow");

        ClimatePlan n = new ClimatePlan();   // just before midnight
        n.on = true; n.starts.get(0).minutes = 23 * 60 + 50; n.starts.get(0).days[1] = true; n.changed(tue5pm);
        long late = tue5pm + 6 * h + 50 * min;
        check(n.due(late + 15 * min, tz) == late, "11:50 PM Tuesday still due after midnight");

        // several times, each with its own days
        ClimatePlan m = new ClimatePlan();
        m.on = true; m.pause = false;
        for (int i = 0; i < 5; i++) m.starts.get(0).days[i] = true;             // weekdays 7:30 AM
        ClimatePlan.Start pm = new ClimatePlan.Start(), sat = new ClimatePlan.Start(), one = new ClimatePlan.Start();
        pm.minutes = 17 * 60 + 20; pm.days[1] = pm.days[3] = true;               // Tue, Thu 5:20 PM
        sat.minutes = 10 * 60; sat.days[5] = true;                               // Sat 10 AM
        one.minutes = 21 * 60;                                                   // once, 9 PM
        m.starts.add(pm); m.starts.add(sat); m.starts.add(one);
        m.changed(tue5pm);
        long t0 = tue5pm;
        long[] want = { tue5pm + 20 * min, tue5pm + 4 * h, wed, wed + 24 * h, wed + 33 * h + 50 * min, wed + 48 * h, wed + 74 * h + 30 * min, wed + 120 * h };
        boolean all = true;
        for (long w : want) {
            long x = m.next(t0, tz);
            all &= x == w && m.due(w, tz) == w;
            m.finished(w, true, tz);
            t0 = w + min;
        }
        check(all, "four times: Tue 5:20 PM, 9 PM once, Wed, Thu twice, Fri, Sat 10, Mon");
        check(m.on && !one.on && pm.on, "the once is over, the rest go on");
        check(ClimatePlan.decode(m.encode()).encode().equals(m.encode()) && ClimatePlan.decode(m.encode()).starts.size() == 4, "all of them kept");
        ClimatePlan v = new ClimatePlan();   // 7:30 and once at 7:35, a 10 min run: one start
        v.on = true; v.starts.get(0).days[2] = true;
        ClimatePlan.Start in = new ClimatePlan.Start(); in.minutes = 7 * 60 + 35; v.starts.add(in);
        v.changed(tue5pm); v.finished(wed, true, tz);
        check(!in.on && v.on && v.next(wed + 11 * min, tz) == wed + 7 * 24 * h, "a time inside another's run is covered by it");
        ClimatePlan u = new ClimatePlan();   // asleep through a once and a later weekday: neither comes back tomorrow
        u.on = true; u.starts.get(0).days[2] = true; u.starts.get(0).minutes = 9 * 60;
        ClimatePlan.Start early = new ClimatePlan.Start(); u.starts.add(early);
        u.changed(tue5pm);
        long miss = u.missed(wed + 5 * h, tz);
        u.finished(miss, false, tz);
        check(miss == wed + 90 * min && !early.on && u.missed(wed + 5 * h, tz) == 0, "two missed: both dealt with");
        check("Weekdays".equals(m.starts.get(0).daysText()) && "Tu Th".equals(pm.daysText()) && "Once".equals(one.daysText()), "days as text");

        // daylight saving: 7:30 AM stays 7:30 AM
        k.set(2027, java.util.Calendar.MARCH, 13, 20, 0, 0);
        ClimatePlan d = new ClimatePlan();
        d.on = true; d.starts.get(0).days[6] = true; d.changed(k.getTimeInMillis());
        k.set(2027, java.util.Calendar.MARCH, 14, 7, 30, 0);
        check(d.next(k.getTimeInMillis() - 10 * h, tz) == k.getTimeInMillis(), "clocks go forward: same time on the clock");

        ClimatePlan q = ClimatePlan.decode(p.encode());
        check(q.encode().equals(p.encode()), "kept and read back the same");
        check(!ClimatePlan.decode("1,2,3").on && !ClimatePlan.decode("1,9999,1111100,16,0,10,0,0").on && !ClimatePlan.decode(null).on, "a broken line is off");
        check(ClimatePlan.decode("1,450,1111100,40,0,99,0,0").temp == ClimatePlan.TEMP_MAX && ClimatePlan.decode("1,450,1111100,40,0,99,0,0").run == 10, "values kept in range");
        check(ChargePlan.temp(ClimatePlan.TEMP_MIN, true).equals("62°F") && ChargePlan.temp(ClimatePlan.TEMP_MAX, true).equals("82°F"), "62-82 °F");
    }

    static void climateTemp() {
        check("72°F".equals(ChargePlan.temp(16, true)) && "22°C".equals(ChargePlan.temp(16, false)), "climate temp: 16 is 72 °F, 22 °C");
        check("58°F".equals(ChargePlan.temp(2, true)) && "15.5°C".equals(ChargePlan.temp(3, false)) && "32°C".equals(ChargePlan.temp(36, false)),
            "climate temp: the ends and half degrees");
        check("car's".equals(ChargePlan.temp(0, true)) && "car's".equals(ChargePlan.temp(37, true)), "climate temp: outside 2-36 isn't ours to name");
        Snapshot s = Decoder.decode(ac(), 1000);
        int[] raw = { 7, 3, 1, 1, 1, 1, 1, 0, 0, 1, 9, 0, 0, 0, 0, 0, 0, 1, 1, 0, 1, 20, 1, 0, 0, 22, 1, 1 };
        s.groups.put("getLastDepartTimeNClimateSet", raw.clone());
        ChargePlan car = ChargePlan.fromCar(s);
        check(car.deps[0].temp == 20 && car.deps[1].temp == 22, "climate temp: read from the car");
        ChargePlan want = new ChargePlan();
        want.deps[0].set = true; want.deps[0].on = true; want.deps[0].minutes = 450; want.deps[0].climate = true; want.deps[0].temp = 16;
        for (int i = 0; i < 5; i++) want.deps[0].days[i] = true;
        int[] a = car.with(want).departArray();
        check(a[21] == 16 && a[25] == 22 && a[22] == 1, "climate temp: sent for that departure, the other and the unit as read");
        want.deps[0].temp = -1;
        check(car.with(want).departArray()[21] == 20, "climate temp: none chosen, the car's stays");
        want.deps[0].temp = 30;
        ChargePlan back = ChargePlan.decode(want.encode());
        check(back != null && back.deps[0].temp == 30, "climate temp: saved with a place");
        String old = want.encode().replace(",1,1,0,30|", ",1,1,0|");
        ChargePlan o = ChargePlan.decode(old);
        check(o != null && o.deps[0].temp == -1 && o.deps[0].climate, "climate temp: a place saved before has none (the car's)");
        check(Changes.dep(back.deps[0]).contains("climate 86°F") || Changes.dep(back.deps[0]).contains("climate 30°C"), "climate temp: in words: " + Changes.dep(back.deps[0]));
    }

    static void tonight() {
        // plugged in 18:30 at 40 %, owner 80 %, just enough 60 %, 7.2 kW, 77.4 kWh, leaving 7:40
        long dep = jt(1, 7, 40);
        JustInTime.Plan p = new JustInTime.Plan(); p.start = jt(1, 4, 0);
        Tonight t = Tonight.build("Home", jt(0, 18, 30), 40, 80, 60, 77.4f, 7.2f, dep, null, p, UTC);
        long h80 = (long) (0.40f * 77.4f / 7.2f * 3600000L), h60 = (long) (0.20f * 77.4f / 7.2f * 3600000L);
        check(t.usualStart == jt(0, 18, 30) && Math.abs(t.usualEnd - (jt(0, 18, 30) + h80)) < 1000, "tonight: on its own from plug-in, 4.3 h");
        check(t.start == jt(1, 4, 0) && Math.abs(t.end - (jt(1, 4, 0) + h60)) < 1000 && t.jit, "tonight: smart from the planned start, to 60 %");
        long[] w = t.waitingFull();
        check(w[0] > 8 * 3600000L && w[1] < 2 * 3600000L, "tonight: hours at the top on its own vs. smart: " + Tonight.span(w[0]) + " / " + Tonight.span(w[1]));
        // the car's own off-peak 23:00-7:00: on its own it starts at 23:00
        Tonight o = Tonight.build("Home", jt(0, 18, 30), 40, 80, 80, 77.4f, Float.NaN, dep, new int[] { 23 * 60, 7 * 60 }, null, UTC);
        check(o.usualStart == jt(0, 23, 0) && o.kwGuess && o.start == o.usualStart, "tonight: the car's own off-peak start, speed guessed");
        // plugged in inside the window: from plug-in
        check(Tonight.build("Home", jt(1, 1, 0), 40, 80, 80, 77.4f, 7.2f, dep, new int[] { 23 * 60, 7 * 60 }, null, UTC).usualStart == jt(1, 1, 0),
            "tonight: inside the owner's window, from plug-in");
        // already covered: no charge
        check(Tonight.build("Home", jt(0, 18, 30), 70, 80, 55, 77.4f, 7.2f, dep, null, null, UTC).start == -1, "tonight: 70 % covers 55 %, no charge");
        Tonight d = Tonight.decode(t.encode());
        check(d != null && d.start == t.start && d.end == t.end && d.target == 60 && "Home".equals(d.where), "tonight: kept and read back");
        check("8 h 10 min".equals(Tonight.span(490 * 60000L)) && "35 min".equals(Tonight.span(35 * 60000L)), "tonight: spans in words");
    }

    static void justEnough() {
        // three weeks: leave Home 8:00 at 80 %, plug in at Work at 70 %, back Home at 62 % (Fridays 45 %)
        java.util.List<Habits.Event> ev = new java.util.ArrayList<Habits.Event>();
        for (int d = 0; d < 21; d++) {
            if (d % 7 >= 5) continue;
            ev.add(new Habits.Event(jt(d, 8, 0), false, "Home", 80));
            ev.add(new Habits.Event(jt(d, 9, 0), true, "Work", 70));
            ev.add(new Habits.Event(jt(d, 17, 0), false, "Work", 75));
            ev.add(new Habits.Event(jt(d, 18, 0), true, "Home", d % 7 == 4 ? 45 : 62));
        }
        float[] need = Habits.dayNeed(ev, "Home", jt(21, 19, 0), UTC);
        check(need[0] == 18f && need[4] == 35f, "just enough: Mondays take 18 %, Fridays 35 %: " + need[0] + ", " + need[4]);
        check(need[5] == 18f, "just enough: no Saturdays yet, all days' busier side: " + need[5]);
        check(Float.isNaN(Habits.dayNeed(ev, "Gym", jt(21, 19, 0), UTC)[0]), "just enough: nothing learned for a place never left");
        check(JustInTime.enough(18, 20, 80) == 50, "just enough: 18 + 20 = 38, at least 50 %");
        check(JustInTime.enough(35, 20, 80) == 55, "just enough: 35 + 20 = 55 %");
        check(JustInTime.enough(62, 20, 80) == -1, "just enough: 82 isn't below the owner's 80 %: left");
        check(JustInTime.enough(Float.NaN, 20, 80) == -1, "just enough: nothing learned: left");
    }

    static void care() {
        int dec = 2026 * 12 + 11;
        java.util.List<Habits.Event> ev = new java.util.ArrayList<Habits.Event>();
        ev.add(new Habits.Event(jt(0, 18, 0), true, "Home", 40));
        ev.add(new Habits.Event(jt(1, 8, 0), false, "Home", 100));
        java.util.List<Sessions.Session> h = new java.util.ArrayList<Sessions.Session>();
        Sessions.Session x = new Sessions.Session();
        x.kind = "ac"; x.start = jt(0, 18, 5); x.end = jt(0, 23, 0); x.soc0 = 40; x.soc1 = 100;
        h.add(x);
        float[][] m = Care.monthly(ev, h, dec, 1, UTC);
        // 9 h resting at 100 %, plus the last sixth of 4 h 55 min of charging above 90 %
        check(Math.abs(m[0][0] - 9.82f) < 0.01f && Math.abs(m[0][1] - 14f) < 0.01f, "care: 9.8 h at 90 %+ of 14 h: " + m[0][0] + " of " + m[0][1]);
        check(Math.abs(Care.average(m[0]) - 89.1f) < 0.1f, "care: average level plugged in: " + Care.average(m[0]));
        // just in time: the same charge ending at 7:00, an hour before leaving
        x.start = jt(1, 2, 5); x.end = jt(1, 7, 0);
        m = Care.monthly(ev, h, dec, 1, UTC);
        check(Math.abs(m[0][0] - 1.82f) < 0.01f, "care: charged just in time, 1.8 h at 90 %+: " + m[0][0]);
        check(Care.monthly(ev, h, dec + 1, 1, UTC)[0][1] == 0, "care: other months empty");
    }

    static void exactMode() {
        Snapshot s = Decoder.decode(ac(), 1000);
        s.groups.put("getLastEconomicChargeTime", new int[] { 23, 0, 6, 0, 23, 0, 6, 0, 0, 0, 0, 0 });
        ChargePlan car = ChargePlan.fromCar(s);
        ChargePlan want = new ChargePlan();
        want.weekday = new int[] { 130, 580 }; want.weekend = new int[] { 130, 580 };
        want.offPeakMode = ChargePlan.MODE_ONLY;
        check(car.with(want).econArray()[8] == 0, "plans: a plan alone can't turn off-peak charging on");
        want.exactMode = true;
        int[] a = car.with(want).econArray();
        check(a[8] == 3 && a[0] == 2 && a[1] == 1 && a[2] == 9 && a[3] == 4, "smart charging: turns it on with its window (2:10-9:40)");
        ChargePlan back = new ChargePlan(); back.offPeakMode = 0; back.exactMode = true;
        ChargePlan smart = car.with(want);
        check(smart.with(back).econArray()[8] == 0, "smart charging: puts the mode back to off");
    }

    static void energy() {
        check("\u2248 30.0 kWh \u00b7 30.0 kWh to 80%".equals(Energy.line(40, 80, 75)), "energy: now and to the limit: " + Energy.line(40, 80, 75));
        check("\u2248 60.0 kWh".equals(Energy.line(80, 80, 75)), "energy: at the limit, only now");
        check("".equals(Energy.line(Float.NaN, 80, 75)), "energy: no level, nothing");
    }

    static void chargeEnd() {
        ChargeEnd e = new ChargeEnd();
        Snapshot on = Decoder.decode(ac(), 0);                                    // charging at 52 %, AC limit 80
        check(e.step(on) == null, "charge end: nothing while charging");
        Snapshot off = Decoder.decode(notCharging(ac()), 10000);
        check(e.step(off) == null, "charge end: nothing at once (a pause)");
        off.time = 10000 + ChargeEnd.SETTLE - 1000;
        check(e.step(off) == null, "charge end: nothing under a minute");
        off.time = 10000 + ChargeEnd.SETTLE;
        String m = e.step(off);
        check(m != null && m.startsWith("Charging stopped at 52%") && m.contains("limit 80%"), "charge end: stopped short, still plugged: " + m);
        check(e.step(off) == null, "charge end: said once");
        e.step(on);
        Snapshot full = Decoder.decode(notCharging(ac()).set("DISPLAY_SOC", 160), 100000);
        e.step(full); full.time += ChargeEnd.SETTLE;
        m = e.step(full);
        check("Charge complete: 80%.".equals(m), "charge end: at the limit -> complete: " + m);
        e.step(on);
        Snapshot out = Decoder.decode(driving(), 200000);
        e.step(out); out.time += 2 * ChargeEnd.SETTLE;
        check(e.step(out) == null, "charge end: nothing after unplugging");
    }

    static void odometerFix() {
        // sessions logged with the odometer read as miles (1.609x too high), and one with none
        Mem m = new Mem();
        Sessions t = new Sessions(m);
        Sessions.Session a = new Sessions.Session(); a.start = 1; a.end = 2; a.kind = "ac"; a.soc0 = 40; a.soc1 = 80; a.odoKm = 1609.344f; a.where = "Home";
        Sessions.Session b = new Sessions.Session(); b.start = 3; b.end = 4; b.kind = "dc"; b.soc0 = 20; b.soc1 = 50;
        m.append(Sessions.LOG, a.csv()); m.append(Sessions.LOG, b.csv());
        String before = m.read(Sessions.LOG);
        check(t.scaleOdometer(1 / 1.609344f) == 1, "odometer fix: one reading corrected");
        List<Sessions.Session> h = t.history();
        check(h.size() == 2 && Math.abs(h.get(0).odoKm - 1000) < 0.1f && Float.isNaN(h.get(1).odoKm)
            && "Home".equals(h.get(0).where) && h.get(0).soc1 == 80, "odometer fix: km now, other fields kept");
        String[] x = before.split("\n"), y = m.read(Sessions.LOG).split("\n");
        check(x.length == y.length && x[1].equals(y[1]), "odometer fix: lines without a reading untouched");
    }

    static void odometer() {
        Snapshot a = Decoder.decode(driving().set("TRIP_UNIT", 2).set("ODOMETER", 152340), 0);
        check(Math.abs(a.odoKm - 15234.0f) < 0.05f, "odometer: tenths of a km, also on a car showing miles");
        check(Float.isNaN(Decoder.decode(driving().set("ODOMETER", 0), 0).odoKm), "odometer: 0 means not known");
        // two charges 100 km apart, the level dropping 20 points between them on a 75 kWh pack
        Sessions.Session p = new Sessions.Session(), q = new Sessions.Session();
        p.soc1 = 80; p.odoKm = 1000; q.soc0 = 60; q.odoKm = 1100;
        float[] d = Sessions.between(p, q, 75);
        check(d != null && Math.abs(d[0] - 100) < 0.01f && Math.abs(d[1] - 15) < 0.01f, "odometer: distance and energy between charges");
        q.soc0 = 79;   // a 1-point drop: too small to tell
        check(Sessions.between(p, q, 75) == null, "odometer: too small a drop is left out");
        q.soc0 = 60; q.odoKm = 1400;   // 300 km on 15 kWh: a charge in between was missed
        check(Sessions.between(p, q, 75) == null, "odometer: implausible stretches are left out");
        q.odoKm = 1100; q.start = 5; q.kind = "ac";
        Sessions.Session r2 = Sessions.Session.parse(q.csv());
        check(r2 != null && Math.abs(r2.odoKm - 1100) < 0.05f, "odometer: kept in the session log");
        java.util.List<Sessions.Session> h = new java.util.ArrayList<Sessions.Session>();
        h.add(p); h.add(q);
        float[] e = Sessions.recent(h, 75, 480);
        check(e != null && e[2] == 1, "odometer: recent efficiency from the stretches there are");
        // by month, with the outside temperature weighted by distance
        java.util.TimeZone utc = java.util.TimeZone.getTimeZone("UTC");
        java.util.Calendar k = java.util.Calendar.getInstance(utc); k.clear(); k.set(2026, 10, 20);
        p.start = 0; p.outC = 2; q.start = k.getTimeInMillis(); q.outC = 4;
        float[][] mo = Sessions.monthly(h, 75, 2026 * 12 + 10, 2, utc);
        check(Math.abs(mo[0][0] - 100) < 0.01f && Math.abs(mo[0][2] - 3) < 0.01f && mo[1][0] == 0, "odometer: monthly totals and outside temperature");
        check(Math.abs(Decoder.decode(driving().set("DATC_OUTSIDE_TEMP", -35), 0).outsideC + 3.5f) < 0.01f, "outside temperature: tenths of a degree");
    }

    static void limitUnits() {
        check(Decoder.percent(200) == 100 && Decoder.percent(160) == 80 && Decoder.percent(100) == 50,
            "limits: the car's half steps, 100 is 50 %: " + Decoder.percent(100));
        check(Decoder.percent(161) == 80 && Decoder.percent(0) == -1 && Decoder.percent(255) == -1, "limits: odd rounds down, 0 and 255 none");
    }

    static void recover() {
        long min = 60000;
        Mem m = new Mem();
        Sessions t = new Sessions(m);
        // charges 40 minutes, stops at the limit still plugged in, then the head unit goes off
        for (int i = 0; i <= 40; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i / 2), i * min));
        t.update(Decoder.decode(notCharging(realAc()).set("DISPLAY_SOC", 120), 45 * min));
        check(m.read(Sessions.LOG) == null && m.read(Sessions.OPEN) != null, "recover: open session saved while still open");
        // next start: a new app, the same files
        Sessions t2 = new Sessions(m);
        Sessions.Session r = t2.recover();
        check(r != null && r.soc0 == 50f && r.soc1 >= 59.5f && m.read(Sessions.LOG) != null && m.read(Sessions.OPEN) == null,
            "recover: logged on the next start");
        check(t2.recover() == null && t2.history().size() == 1, "recover: only once");
        // a session closed normally leaves nothing to recover
        Mem m2 = new Mem(); Sessions t3 = new Sessions(m2);
        for (int i = 0; i <= 10; i++) t3.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i), i * min));
        t3.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 110), 11 * min));
        check(m2.read(Sessions.OPEN) == null && new Sessions(m2).recover() == null, "recover: nothing after a normal end");
    }

    static void timeOfUse() {
        TimeOfUse t = new TimeOfUse(); t.on = true; t.start = 9 * 60; t.end = 17 * 60; t.rate = 0;
        check(t.inside(at(0, 9, 0)) && t.inside(at(0, 16, 59)) && !t.inside(at(0, 17, 0)) && !t.inside(at(0, 8, 59)),
            "time of use: 9 AM-5 PM, 9:00 in, 5:00 PM out");
        check("free 9 AM–5 PM".equals(t.text()), "time of use: in words, free 9 AM–5 PM");
        TimeOfUse n = new TimeOfUse(); n.on = true; n.start = 23 * 60; n.end = 7 * 60; n.rate = 0.08f;
        n.days = new boolean[] { false, false, false, false, false, true, true };   // starts Sat and Sun nights
        check(n.inside(at(5, 23, 30)) && n.inside(at(6, 6, 0)) && n.inside(at(7, 3, 0)) && !n.inside(at(7, 23, 30)) && !n.inside(at(5, 3, 0)),
            "time of use: across midnight, counted on the day it starts (Sat/Sun nights, into Mon morning)");
        check(n.text().endsWith(" weekends"), "time of use: weekends in words");
        TimeOfUse all = new TimeOfUse(); all.on = true; all.start = all.end = 0;
        all.days = new boolean[] { false, false, false, false, false, true, true };
        check(all.inside(at(5, 13, 0)) && !all.inside(at(4, 13, 0)), "time of use: same start and end, the whole day (weekends)");
        check(!new TimeOfUse().inside(at(0, 12, 0)), "time of use: off, never inside");
        check(Math.abs(t.share(at(0, 13, 0), at(0, 21, 0)) - 0.5f) < 0.01, "time of use: 1-9 PM, half of it in 9-5");
        TimeOfUse back = TimeOfUse.decode(n.encode());
        check(back.on && back.start == 23 * 60 && back.end == 7 * 60 && back.days[5] && !back.days[0] && back.rate == 0.08f, "time of use: saved and read back");
        ChargePlan home = new ChargePlan(); home.name = "Home"; home.rate = 0.14f; home.tou = t;
        ChargePlan hb = ChargePlan.decode(home.encode());
        check(hb != null && hb.tou.on && hb.tou.start == 9 * 60 && hb.rate == 0.14f && hb.copy().tou.end == 17 * 60, "time of use: kept with the place");
        check(!ChargePlan.decode("Home|80|80|0|||0,-1,0,0,0,0|0,-1,0,0,0,0|40.1,-74.2,150|0.14").tou.on, "time of use: a place saved before it: off");

        // a live session 3 PM to 7 PM at home: free until 5 PM (solar), $0.14 after
        Mem m = new Mem();
        Sessions ss = new Sessions(m);
        ss.where = "Home"; ss.whereRate = 0.14f; ss.whereTou = t;
        for (int i = 0; i <= 240; i++) ss.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i / 6), at(0, 15, 0) + i * 60000L));
        Sessions.Session e = ss.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 140), at(0, 19, 1)));
        float half = e.kwh / 2;
        check(e != null && Math.abs(e.touKwh - half) < 0.6f && Math.abs(e.cost - (e.kwh - e.touKwh) * 0.14f) < 0.001f && e.cost > 0,
            "time of use: 3-7 PM split, the 3-5 PM half free, the rest at $0.14");
        Sessions.Session r = Sessions.Session.parse(e.csv());
        check(r != null && Math.abs(r.touKwh - e.touKwh) < 0.01 && r.touRate == 0f, "time of use: the split saved with the session");
        // all inside: free
        ss.whereTou = t;
        for (int i = 0; i <= 60; i++) ss.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i / 3), at(1, 10, 0) + i * 60000L));
        e = ss.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 120), at(1, 11, 1)));
        check(e != null && e.cost == 0f && Math.abs(e.touKwh - e.kwh) < 0.01, "time of use: all in solar hours, free");
        // charged while off from 1 PM to 9 PM: half the energy in the free hours (an estimate)
        m.write(Sessions.LAST, at(2, 13, 0) + ",50.0,1,77.4");
        Sessions s2 = new Sessions(m);
        s2.where = "Home"; s2.whereRate = 0.14f; s2.whereTou = t;
        s2.update(Decoder.decode(driving().set("DISPLAY_SOC", 160), at(2, 21, 0)));
        s2.update(Decoder.decode(driving().set("DISPLAY_SOC", 160), at(2, 21, 0) + 5000));
        Sessions.Session away = s2.missed();
        check(away != null && away.estimated && Math.abs(away.touKwh - away.kwh / 2) < 0.2 && Math.abs(away.cost - away.kwh / 2 * 0.14f) < 0.03,
            "time of use: charged while off, split by the time in the free hours");
    }

    /** a session log fed reading by reading, as Monitor does */
    static class Log {
        Mem m = new Mem(); Sessions x = new Sessions(m); int popups;
        void at(long t, Fake f) { x.update(Decoder.decode(f, t)); if (x.missed() != null) popups++; }
        void twice(long t, Fake f) { at(t, f); at(t + 5000, f); }
        void restart() { x = new Sessions(m); x.recover(); }
        java.util.List<Sessions.Session> h() { return x.history(); }
        boolean is(int n, float a, float b) { if (h().size() != n || h().get(n - 1).soc0 != a || h().get(n - 1).soc1 != b) System.out.print("  log:\n" + m.read(Sessions.LOG)); return h().size() == n && h().get(n - 1).soc0 == a && h().get(n - 1).soc1 == b; }
    }
    static Fake parked(int soc) { return driving().set("EV_RDY", 0).set("DISPLAY_SOC", soc).set("ODOMETER", 100000); }
    static Fake asleep() { return new Fake().set("DISPLAY_SOC", 0).set("ODOMETER", 0).set("BMS_EVENERGYCAPA", 0).set("CHARGE_STATE", 31).set("EV_RDY", 0).set("STD_CHA", 0).set("TARGET_SOC_SLOW", 0); }
    static Fake plugged(int soc) { return parked(soc).set("STD_CHA", 1); }
    static Fake charging(int soc) { return plugged(soc).set("CHG_STS", 1).set("OBC_ACPWRDIS", 66); }

    /** #47: every way a charge could be missed */
    static void gaps() {
        long min = 60000L, t0 = at(2, 20, 0);
        Log l = new Log();
        for (int day = 0; day < 3; day++) {   // the same app the whole time: drive, sleep while charging, wake
            long d = t0 + day * 24 * 60 * min;
            for (int i = 0; i < 8; i++) l.at(d - 40000 + i * 5000, driving().set("DISPLAY_SOC", 100).set("ODOMETER", 100000 + day * 500));
            check(l.popups == day, "gaps: nothing found while driving");
            l.at(d + 11 * 60 * min, parked(100).set("ODOMETER", 100000 + day * 500));          // an old reading first
            for (int i = 1; i < 4; i++) l.at(d + 11 * 60 * min + i * 5000, parked(160).set("ODOMETER", 100000 + day * 500));
            check(l.popups == day + 1 && l.is(day + 1, 50f, 80f), "gaps: charge " + (day + 1) + " while asleep is found, once");
        }

        l = new Log();   // the timer wakes the head unit, the car asleep: all zeros for minutes, then driven off (2026-12-22)
        l.twice(t0, parked(179)); l.restart();
        for (int i = 0; i < 40; i++) l.at(t0 + 60 * min + i * 5000, asleep());
        l.restart(); l.twice(t0 + 67 * min, driving().set("DISPLAY_SOC", 179).set("ODOMETER", 100000));
        check(l.h().isEmpty() && l.popups == 0 && Decoder.decode(asleep(), t0).asleep, "gaps: zeros from a sleeping car aren't a charge");
        l.restart(); l.at(t0 + 70 * min, asleep()); l.twice(t0 + 9 * 60 * min, parked(195));
        check(l.is(1, 89.5f, 97.5f), "gaps: a real one across it still is");
        l = new Log();   // what an older version left behind
        l.m.write(Sessions.LAST, (t0) + ",0.0,0,77.4,0.0," + t0 + ",0.0,0.0");
        l.m.append(Sessions.LOG, "1797991239542,1797991431179,away,0.0,89.5,69.27,11.78,,1,,,,,,110652.1,-40.0");
        l.m.append(Sessions.LOG, "1797991239542,1797991431179,away,10.0,89.5,61.5,11.78,,1,,,,,,110652.1,-40.0");
        l.restart(); check(l.x.dropFromZero() == 1 && l.x.dropFromZero() == 0 && l.h().size() == 1, "gaps: the false one goes, others stay");
        l.twice(t0 + 6 * min, driving().set("DISPLAY_SOC", 179)); check(l.h().size() == 1, "gaps: nor from a zero kept from before");

        l = new Log();   // wakes while still charging: one session, from before the gap
        l.twice(t0, parked(100)); l.twice(t0 + 60 * min, charging(110)); l.twice(t0 + 65 * min, charging(112)); l.twice(t0 + 66 * min, parked(112));
        check(l.is(1, 50f, 56f) && l.h().get(0).kind.equals("ac") && Math.abs(l.h().get(0).cost - l.h().get(0).kwh * 0.17f) < 0.05,
            "gaps: waking mid-charge is one session, priced whole");

        l = new Log();   // seen starting, then asleep until it's over and unplugged
        l.twice(t0, charging(100)); l.twice(t0 + 5 * min, charging(101)); l.twice(t0 + 9 * 60 * min, parked(160)); l.twice(t0 + 541 * min, parked(160));
        check(l.is(1, 50f, 80f), "gaps: seen starting, asleep until the end: the whole charge");

        l = new Log();   // a short fast charge with the head unit off, then a restart
        l.twice(t0, parked(100)); l.restart(); l.twice(t0 + 6 * min, parked(140)); l.twice(t0 + 7 * min, parked(140));
        check(l.is(1, 50f, 70f), "gaps: six minutes at a fast charger with the head unit off");

        l = new Log();   // wakes every 30 min with the level up half a percent, never reading as charging
        l.twice(t0, parked(100));
        for (int i = 1; i <= 20; i++) l.twice(t0 + i * 30 * min, plugged(100 + i));
        l.twice(t0 + 700 * min, parked(120));
        float sum = 0; for (Sessions.Session s : l.h()) sum += s.soc1 - s.soc0;
        check(sum == 10f && l.h().size() == 1, "gaps: a slow charge in half percent steps, one session of all of it (" + sum + ")");

        l = new Log();   // awake, plugged in, and the car never says it's charging
        for (int i = 0; i <= 120; i++) l.at(t0 + i * min / 2, plugged(100 + i / 2));
        l.twice(t0 + 61 * min, parked(160));
        check(l.is(1, 50f, 80f), "gaps: charging without the charging signal");
        l = new Log();   // nor that it's plugged in
        for (int i = 0; i <= 360; i++) l.at(t0 + i * min / 6, parked(100 + i / 6));
        l.twice(t0 + 62 * min, driving().set("DISPLAY_SOC", 160).set("ODOMETER", 100000));
        check(l.is(1, 50f, 80f), "gaps: charging without the plug signal either");

        l = new Log();   // readings that go missing or wrong for a moment
        l.twice(t0, parked(100));
        for (int i = 0; i <= 60; i++) {
            Fake f = charging(100 + i);
            if (i == 10) f = new Fake().set("DISPLAY_SOC", 110);
            if (i == 20) f = new Fake();
            if (i == 30) f = charging(0);
            l.at(t0 + min + i * min, f);
        }
        l.twice(t0 + 62 * min, parked(160));
        check(l.is(1, 50f, 80f), "gaps: missing plug, missing level and a level of 0 don't break a session");
        l = new Log(); l.twice(t0, parked(100)); l.twice(t0 + 30 * min, parked(0)); l.twice(t0 + 31 * min, parked(100));
        check(l.h().isEmpty(), "gaps: a level of 0 on waking isn't a 50% charge afterwards");

        l = new Log();   // the clock is put back after a restart
        l.twice(t0, parked(100)); l.restart(); l.twice(t0 - 90 * min, parked(140));
        check(l.is(1, 50f, 70f) && l.h().get(0).start <= l.h().get(0).end, "gaps: a clock put back doesn't hide it");

        l = new Log();   // sessions.csv can't be written for a while
        final boolean[] full = { true };
        l.m = new Mem() { public void append(String n, String t) { if (!(full[0] && n.equals(Sessions.LOG))) super.append(n, t); } };
        l.restart(); l.twice(t0, parked(100)); l.twice(t0 + 60 * min, parked(140));
        full[0] = false; l.at(t0 + 61 * min, parked(140));
        check(l.is(1, 50f, 70f), "gaps: a full storage delays the log, it isn't lost");

        l = new Log();   // power cut between logging a session and forgetting it was open
        l.twice(t0, charging(100)); l.twice(t0 + 60 * min, charging(140));
        String open = l.m.read(Sessions.OPEN); l.twice(t0 + 61 * min, parked(140)); l.m.write(Sessions.OPEN, open); l.restart();
        check(l.h().size() == 1, "gaps: a power cut right after logging doesn't log it twice");

        l = new Log();   // downhill isn't a charge, also soon after waking or right before parking
        for (int i = 0; i < 60; i++) l.at(t0 + i * min, driving().set("DISPLAY_SOC", 100 + i / 6).set("ODOMETER", 100000 + i * 10));
        l.twice(t0 + 61 * min, parked(109).set("ODOMETER", 100592)); l.twice(t0 + 300 * min, parked(109).set("ODOMETER", 100592));
        for (int i = 0; i < 9; i++) l.at(t0 + 301 * min + i * 20000, driving().set("DISPLAY_SOC", 109 + i).set("ODOMETER", 100592 + i * 4));
        check(l.h().isEmpty(), "gaps: regen isn't a charge");
        check(!Sessions.clockSet(1420000000000L) && Sessions.clockSet(t0), "gaps: a clock in 2015 isn't set");
    }

    /** random days: every charge of 1.5 % or more has to be in the log, whole, and nothing else */
    static void randomDays() {
        int charges = 0, bad = 0;
        for (int seed = 0; seed < 400; seed++) {
            java.util.Random r = new java.util.Random(seed);
            Log l = new Log();
            long t = at(2, 7, 0); int odo = 100000, soc = 140; float real = 0, was = 0;
            for (int day = 0; day < 30; day++) {
                for (int i = 0, n = 10 + r.nextInt(60); i < n && soc > 30; i++) {   // drive; some regen
                    t += 20000; odo += 3 + r.nextInt(5);
                    if (r.nextInt(6) == 0) soc += r.nextInt(8) == 0 && soc < 200 ? 1 : -1;
                    l.at(t, driving().set("DISPLAY_SOC", soc).set("ODOMETER", odo));
                }
                for (int i = 0; i < 3; i++) l.at(t += 5000, parked(soc).set("ODOMETER", odo));
                int plugSeen = r.nextInt(5), rate = r.nextInt(4) == 0 ? 20000 : 240000 + r.nextInt(400000);   // ms per half percent
                int up = r.nextInt(4) == 0 ? 0 : Math.min(200 - soc, 3 + r.nextInt(110));
                if (r.nextBoolean()) t += r.nextInt(3600000);                    // asleep before it starts
                long start = t, end = t + (long) up * rate; int from = soc;
                while (t < end) {
                    if (r.nextInt(12) == 0) l.restart();
                    if (r.nextInt(3) == 0) t += 20000 + r.nextInt(3 * 3600000);  // asleep for a while
                    else for (int i = 0, n = r.nextInt(30); i < n; i++) {
                        t += 5000; if (t >= end) break;
                        soc = from + (int) ((t - start) / rate);
                        Fake f = plugSeen == 0 ? parked(soc) : plugSeen == 1 ? plugged(soc) : charging(soc);
                        if (plugSeen > 1 && rate == 20000) f.set("FAST_CHARGING", 1);
                        f.set("ODOMETER", odo);
                        if (r.nextInt(200) == 0) f = new Fake();
                        else if (r.nextInt(200) == 0) f.set("DISPLAY_SOC", 0);
                        l.at(t, f);
                    }
                }
                t = Math.max(t, end); soc = from + up;
                if (r.nextInt(3) == 0) l.restart();
                if (r.nextBoolean()) t += r.nextInt(5 * 3600000);
                for (int i = 0; i < 4; i++) l.at(t += 5000, parked(soc).set("ODOMETER", odo));   // gets in, unplugged
                for (int i = 0; i < 2; i++) l.at(t += 5000, driving().set("DISPLAY_SOC", soc).set("ODOMETER", odo));
                float sum = 0; for (Sessions.Session s : l.h()) sum += s.soc1 - s.soc0;
                real += up / 2f;
                if (up > 0) charges++;
                float off = (sum - was) - up / 2f;
                if (Math.abs(off) > (plugSeen == 0 ? 2.5f : 1f)) {   // no signal at all and awake: under BLIND_RISE isn't believed
                    bad++; if (bad < 8) System.out.println("  seed " + seed + " day " + day + " charge " + up / 2f + " logged " + (sum - was) + " signals " + plugSeen + " rate " + rate); }
                was = sum;
            }
        }
        check(bad == 0, "random days: " + charges + " charges, every one logged within 1%, or 2.5% on a car that gives no plug or charging signal (" + bad + " not)");
    }

    public static void main(String[] a) {
        // the first build's bug: V2L the whole time, driving and charging
        Snapshot s = Decoder.decode(driving(), 0);
        check(s.state == Snapshot.State.UNPLUGGED, "real log, driving: UNPLUGGED, not V2L");
        check(s.soc == 97f && s.targetAc == 100, "real log: 194 -> 97 %, limit 200 -> 100 %");
        check(s.miles && Math.abs(s.rangeKm - 270 * 1.609344f) < 0.01, "real log: TRIP_UNIT 2 -> miles, 270 mi");
        check(Math.abs(s.rangeAtTargetKm - 460) < 0.01, "real log: range at the limit 460 km");
        check(Math.abs(s.capacityKwh - 77.4f) < 0.01, "real log: capacity 38700 -> 77.4 kWh");
        check(s.v2lStopSoc == 20, "real log: V2L stop 40 -> 20 %");
        check(Float.isNaN(s.powerKw) && s.minutesLeft == -1 && s.carOn, "real log, driving: no power, no time left, car on");
        s = Decoder.decode(driving().set("STD_CHA", 1).set("VCMS_CHGALARM_STA", 2).set("EV_RDY", 0), 0);
        check(s.state == Snapshot.State.WAITING, "real log, plugged before charging starts: WAITING, not STOPPED");
        s = Decoder.decode(realAc(), 0);
        check(s.state == Snapshot.State.AC, "real log, Level 2: AC");
        check(Math.abs(s.powerKw - 6.6f) < 0.01, "real log: OBC_ACPWRDIS 66 -> 6.6 kW");
        check(s.minutesLeft == 45 && !s.carOn, "real log: 45 min left, car not ready while charging");
        check(s.alarmCode == 0 && s.stopCode == 0, "real log: VCMS_CHGALARM_STA 8 while charging is not a fault");

        s = Decoder.decode(ac(), 0);
        check(s.soc == 52f && s.targetAc == 80 && s.targetDc == 90, "limits in half steps");
        Fake dc = ac().set("FAST_CHARGING", 1).set("VCRM_QCKCHRGPWR_CUSTOM", 1980).set("OBC_ACPWRDIS", 0).set("STD_CHA", 0);
        s = Decoder.decode(dc, 0);
        check(s.state == Snapshot.State.DC && Float.isNaN(s.powerKw), "DC: no power read (VCRM_QCKCHRGPWR_CUSTOM isn't live power; DcRate estimates it)");
        s = Decoder.decode(notCharging(ac()).set("DISPLAY_SOC", 160), 0);
        check(s.state == Snapshot.State.DONE, "plugged, not charging, at the limit -> DONE");
        s = Decoder.decode(notCharging(ac()), 0);
        check(s.state == Snapshot.State.WAITING, "plugged, not charging, below the limit -> WAITING");
        s = Decoder.decode(notCharging(ac()).set("VCMS_CHGSTOP_STA", 3), 0);
        check(s.state == Snapshot.State.STOPPED, "stop code while below the limit -> STOPPED");
        s = Decoder.decode(driving().set("EV_RDY", 0).set("VCMS_V2L_EST_DISCHG_RMNTIME", 300), 0);
        check(s.state == Snapshot.State.V2L && s.v2lMinutesLeft == 300, "a V2L time estimate -> V2L (guess)");
        s = Decoder.decode(driving().set("EV_RDY", 0).set("DATC_CLMTPWRCNSMPTN_W", 17), 0);
        check(s.state == Snapshot.State.IDLE, "parked, not plugged, climate 17 -> 1.7 kW -> IDLE");
        s = Decoder.decode(driving().set("DATC_CLMTPWRCNSMPTN_W", 0), 0);
        check(s.state == Snapshot.State.UNPLUGGED, "not plugged, climate off -> UNPLUGGED");
        s = Decoder.decode(realAc().set("ELECTRIC_DTE", 0), 0);
        check(Float.isNaN(s.rangeKm), "real log: a 0 range blip at 95 % -> a dash, not 0");
        s = Decoder.decode(new Fake().set("DISPLAY_SOC", 255), 0);
        check(Float.isNaN(s.soc), "out-of-range SOC -> NaN");

        Fake spy = ac();
        Decoder.decode(spy, 0);
        boolean noPcid = true, noSet = true;
        for (String n : spy.asked) { if (n.contains("PCID")) noPcid = false; if (!n.matches("[A-Z0-9_]+|get[A-Za-z0-9]+")) noSet = false; }
        check(noPcid, "never asks for Plug & Charge contract ids");
        check(noSet, "asks only for flags and get* groups");

        Mem m = new Mem();
        Sessions t = new Sessions(m);
        long min = 60000;
        for (int i = 0; i <= 30; i++) t.update(Decoder.decode(ac().set("DISPLAY_SOC", 104 + i), i * min));
        Sessions.Session e = t.update(Decoder.decode(unplugged(ac()).set("DISPLAY_SOC", 134), 31 * min));
        check(e != null && "ac".equals(e.kind), "a session ends when charging stops");
        check(e != null && Math.abs(e.kwh - 15 / 100f * Decoder.DEFAULT_CAPACITY_KWH) < 0.01, "energy from 52 -> 67 % of 77.4 kWh");
        check(e != null && Math.abs(e.cost - e.kwh * 0.17f) < 0.001, "AC cost at the home rate");
        check(t.history().size() == 1, "logged once");
        Sessions t2 = new Sessions(m);
        check(t2.update(Decoder.decode(unplugged(ac()).set("DISPLAY_SOC", 134), 32 * min)) == null, "no session from one non-charging look");

        t2.update(Decoder.decode(new Fake().set("DISPLAY_SOC", 160), 600 * min));
        t2.update(Decoder.decode(new Fake().set("DISPLAY_SOC", 160), 600 * min + 5000));
        Sessions.Session away = t2.missed();
        check(away != null && away.estimated && away.soc0 == 67f && away.soc1 == 80f, "battery rose while off -> estimated 'away' session");
        check(t2.history().size() == 2, "away session logged");
        Sessions t3 = new Sessions(new Mem());
        t3.update(Decoder.decode(new Fake().set("DISPLAY_SOC", 160), 0));
        check(t3.missed() == null, "no last snapshot -> no away session");

        plans();
        stops();
        fullCharges();
        placeRates();
        timeOfUse();
        pauses();
        gaps();
        randomDays();
        recover();
        limitUnits();
        odometer();
        odometerFix();
        chargeEnd();
        dcRate();
        plugReminder();
        energy();
        portDoor();
        habits();
        justInTime();
        justEnough();
        tonight();
        climateTemp();
        climatePlan();
        climateTest();
        climateRun();
        care();
        exactMode();
        dcService();
        offPeakMode();
        tempUnit();
        geofence();
        status();
        mqtt();
        samples();

        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
