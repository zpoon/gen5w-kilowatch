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
        check(car.acLimit == 100 && car.dcLimit == 100 && car.current == 0, "plan: limits 100/100, current 100 % (raw 1)");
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
        check(ch.limitsRaw()[0] == 166 && ch.limitsRaw()[1] == 255, "changes: limits sent as half steps, DC left alone (166, 255)");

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

    static void parking() {
        ChargePlan home = new ChargePlan(), work = new ChargePlan(), gym = new ChargePlan();
        home.lat = 40; work.lat = 41; gym.lat = 42;
        home.lon = work.lon = gym.lon = -75;
        home.radius = work.radius = 100; gym.radius = 250;
        ChargePlan[] places = {home, work, gym, new ChargePlan()};
        Geofence g = new Geofence();
        int k = g.update(40,-75,10,false,places);
        check(!g.parkedOnArrival(k,places,1000,1,0,10), "parking: already parked at startup");
        g.parkedOnArrival(-1,places,2000,0,0,10);
        check(!g.parkedOnArrival(-1,places,3000,1,0,10), "parking: re-parking without arriving");
        k = g.update(41,-75,10,false,places);
        check(!g.parkedOnArrival(k,places,4000,0,0,10), "parking: entering Work while driving");
        check(!g.parkedOnArrival(-1,places,5000,null,0,10), "parking: unknown gear");
        check(g.parkedOnArrival(-1,places,6000,1,0,10), "parking: opens at Work after shifting to Park");
        g.parkedOnArrival(-1,places,7000,0,0,10);
        check(!g.parkedOnArrival(-1,places,8000,1,0,10), "parking: once per visit");
        k = g.update(43,-75,10,true,places);
        g.parkedOnArrival(-1,places,9000,0,0,10);
        check(k == 3 && !g.parkedOnArrival(k,places,10000,1,0,10), "parking: excludes Anywhere else");
        g.parkedOnArrival(-1,places,11000,0,0,10);
        g.parkedOnArrival(-1,places,12000,1,40000,10);
        k = g.update(42.0015,-75,10,false,places);
        check(g.parkedOnArrival(k,places,20000,1,0,10), "parking: delayed GPS at a custom place uses its larger radius");
        k = g.update(40,-75,10,false,places);
        g.parkedOnArrival(k,places,21000,0,0,10);
        check(!g.parkedOnArrival(-1,places,23000,1,31000,10)
            && !g.parkedOnArrival(-1,places,24000,1,0,200), "parking: stale or imprecise fix");
        check(g.parkedOnArrival(-1,places,25000,1,0,10), "parking: a fresh fix confirms the return Home");
        k = g.update(41,-75,10,false,places);
        g.parkedOnArrival(k,places,26000,0,0,10);
        check(!g.parkedOnArrival(-1,places,90000,1,0,10), "parking: no transition across a long sleep");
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
        {   // the car in the owner's colour: only the paint, its shape kept, how see-through each pixel is kept
            int w = 200, h = 260, g = 0xFF5A5A5A; int[] car = new int[w * h], mask = new int[w * h];
            java.util.Arrays.fill(car, g); for (int i = 0; i < w * h / 2; i++) mask[i] = 0xFFFFFFFF;
            car[0] = 0x802D2D2D; car[w * h - 1] = 0xFF123456;
            float base = CarPaint.base(car, w);
            CarPaint.Paint[] five = CarPaint.list("car_top.png"), six = CarPaint.list("car_top_ev6.png"), other = CarPaint.list("car_top_ioniq6.png");
            int[] matte = car.clone(), light = car.clone(); for (int i = 1; i < w; i++) light[i] = 0xFFA0A0A0; matte = light.clone();
            CarPaint.paint(car, mask, other[9], base);
            CarPaint.paint(light, mask, five[2], base); CarPaint.paint(matte, mask, five[3], base);
            check(Math.abs(base - 0x5A) <= 1 && Math.abs((car[1] >> 16 & 255) - 0x96) <= 3 && Math.abs((car[1] & 255) - 0x22) <= 3 && car[0] >>> 24 == 0x80 && (car[0] >> 16 & 255) < (car[1] >> 16 & 255) * 0.6f
                && car[w * h - 2] == g && car[w * h - 1] == 0xFF123456, "car colour: paint only, light and shade kept " + base + " " + Integer.toHexString(car[1]));
            check((light[1] >> 8 & 255) / (float) (light[w + 1] >> 8 & 255) > 1.15f && (matte[1] >> 8 & 255) / (float) (matte[w + 1] >> 8 & 255) < 1.2f && Math.abs((matte[w + 1] >> 8 & 255) - 0x77 * 0.85f) <= 3,
                "car colour: a matte one has no bright spots " + Integer.toHexString(matte[1]) + " " + Integer.toHexString(matte[w + 1]));
            check(CarPaint.need(five[6], false) == 1 && CarPaint.need(six[6], false) == 1 && CarPaint.need(six[7], false) > 0.3f && CarPaint.need(five[0], false) == 0 && CarPaint.need(five[7], false) < 0.1f && CarPaint.need(five[1], false) == 0
                && CarPaint.need(five[1], true) == 1 && CarPaint.need(five[6], true) == 0 && CarPaint.need(five[2], true) == 0, "car colour: the dark ones need a lighter page behind them, and the white ones on a light page a darker one");
            java.util.Set<String> ids = new java.util.HashSet<String>(); int n = 0;
            for (CarPaint.Paint[] l : new CarPaint.Paint[][] { five, six, other }) for (int i = 1; i < l.length; i++) { ids.add(l[i].id); n++; }
            check(ids.size() == n - 1 && n == 27 && five[4] == other[3] && CarPaint.index(other, "ultimate-red") == 9 && CarPaint.index(five, null) == 0 && CarPaint.index(five, "runway-red") == 0 && CarPaint.index(six, "runway-red") == 9
                && Backup.keeps("settings", "carColor"), "car colour: each car its own; one of another car's is the picture as it comes, and it's in a backup");
        }
        check(Level.whole(s.soc) == 63 && Level.whole(63f) == 63 && Level.whole(64f) == 64 && Level.whole(99.5f) == 99 && Level.whole(100f) == 100
            && Level.gain(49.5f, 63.5f) == 14 && Level.gain(63f, 63.5f) == 0, "level: 63.5 % reads 63, as in the cluster");
        Changes ch = Changes.between(ChargePlan.fromCar(s), p);
        check(ch.commands == Changes.LIMITS && ch.limitsRaw()[0] == 120 && ch.limitsRaw()[1] == 255, "stop: one setTargetSOC (120, 255: DC as it is)");
        check(Stop.plan(Decoder.decode(realAc().set("DISPLAY_SOC", 96), 0)) == null
            && Stop.limitWhy(Decoder.decode(realAc().set("DISPLAY_SOC", 96), 0)).contains("below 50%"), "stop: refused below 50% (the lowest limit)");
        check(Stop.plan(Decoder.decode(driving(), 0)) == null && Stop.why(Decoder.decode(driving(), 0)).contains("isn't charging"), "stop: refused when not charging");
        Snapshot dc = Decoder.decode(realAc().set("FAST_CHARGING", 1).set("DISPLAY_SOC", 150).set("TARGET_SOC_QUICK", 180), 0);
        p = Stop.plan(dc);
        check(p != null && p.dcLimit == 70 && p.acLimit == -1, "stop: on DC, the DC limit (75% -> 70%)");
        // the car's own stop and start (ChargeSwitch): three requests, nothing else
        int sent = 0;
        for (int a = -1; a <= 3; a++) for (int b = -1; b <= 3; b++) for (int r = -5; r <= 260; r++) if (ChargeSwitch.ok(a, b, r)) sent++;
        check(sent == 2 + 61 && ChargeSwitch.ok(1, 1, 0) && ChargeSwitch.ok(0, 1, 0) && ChargeSwitch.ok(1, 0, 80) && !ChargeSwitch.ok(1, 0, 0) && !ChargeSwitch.ok(1, 0, 39),
            "charge switch: cancel, release, start at 40-100%, and nothing else");
        Snapshot low = Decoder.decode(realAc().set("DISPLAY_SOC", 60), 0);
        check(ChargeSwitch.canStop(low) && Stop.why(low) == null, "charge switch: stops at 30%, where the limit can't");
        check(!ChargeSwitch.canStop(dc) && Stop.why(dc) == null, "charge switch: not on DC, the limit does that");
        check(!ChargeSwitch.known(Decoder.decode(new Fake(), 0)), "charge switch: a car that says nothing isn't taken for stopped");
        Snapshot st = Decoder.decode(notCharging(realAc()).set("DISPLAY_SOC", 127).set("TARGET_SOC_SLOW", 160).set("MICOM_GEAR_P", 1), 0);
        check(ChargeSwitch.startBlocked(st) == null, "charge switch: start plugged in, in Park, below the limit: " + ChargeSwitch.startBlocked(st));
        check(ChargeSwitch.startBlocked(Decoder.decode(notCharging(realAc()).set("DISPLAY_SOC", 127).set("TARGET_SOC_SLOW", 160), 0)).contains("Park"), "charge switch: no start out of Park");
        check(ChargeSwitch.startBlocked(Decoder.decode(notCharging(realAc()).set("DISPLAY_SOC", 162).set("TARGET_SOC_SLOW", 160).set("MICOM_GEAR_P", 1), 0)).contains("limit"), "charge switch: no start at the limit");
        check(ChargeSwitch.startBlocked(Decoder.decode(driving(), 0)) != null, "charge switch: no start while driving");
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
        check(ch.limitsRaw()[0] == 200 && ch.limitsRaw()[1] == 255, "monthly: DC limit left at 90%");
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
            .set("XEV_BATHEATPWRMONCON_W", 42), 0);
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
        check(new Precondition().suggest(cold) && new Precondition().status(cold, 0).startsWith("Cold: warm it"), "precondition: suggested on a cold battery, car on");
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
        Snapshot low = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 2), 0);
        check(!low.utility && !(low.soc < Precondition.MIN_SOC), "precondition: a car with no utility reading isn't in it");
        low.soc = 19.5f; pc = new Precondition();
        check(pc.toggle(low, st, 0) == 0 && pc.phase == Precondition.Phase.OFF && pc.note.contains("20%") && !pc.suggest(low), "precondition: under 20 %: nothing sent, says why, not suggested");
        low.soc = 20;
        check(new Precondition().toggle(low, st, 0) == 's', "precondition: at 20 % the car decides");
        low.soc = Float.NaN;
        check(new Precondition().toggle(low, st, 0) == 's', "precondition: no level read: the car decides");
        Snapshot util = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 2).set("VCU_UTILMODUSMSTA", 2), 0);
        pc = new Precondition();
        check(util.utility && pc.toggle(util, st, 0) == 0 && pc.note.contains("utility") && !pc.suggest(util), "precondition: utility mode: nothing sent, says why");
        util = Decoder.decode(driving().set("EV_BATTERYCONDITIONING", 2).set("BCM_BATTCONDINDSTA", 0).set("XEV_MIN_BATT_TEMP", 2).set("VCU_UTILMODUSMSTA", 1), 0);
        check(new Precondition().toggle(util, st, 0) == 's', "precondition: utility mode off: start");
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
        check(Math.abs(pc.progress(w6) - 4 / 19f) < 0.001 && pc.minutesLeft() == 34, "precondition: 2 -> 6 C in 8 min: 21% there, about 34 min left (" + pc.minutesLeft() + ")");
        warmUp();
    }

    /** a warm-up from c0 C: the first degree takes lag min, the others per min; what's shown when, against what it was. The worst error in minutes, from the first estimate on */
    static double warmed(Precondition pc, int c0, double lag, double per, boolean print) {
        Precondition.Starter none = null; double worst = 0, end = lag + (Precondition.WARM_C - c0 - 1) * per; long t0 = 7000000; int first = -1;
        for (double m = 0; m < end; m += 1 / 6.0) {
            int c = m < lag ? c0 : c0 + 1 + (int) ((m - lag) / per);
            Snapshot s = new Snapshot(); s.carOn = s.conditioning = true; s.condActive = 1; s.battTempC = c;
            pc.step(s, t0 + (long) (m * 60000));
            int left = pc.minutesLeft();
            if (left < 0) continue;
            if (first < 0) { first = left; if (print) System.out.println("     from " + c0 + " C, " + Math.round(end) + " min: first shown at " + Math.round(m) + " min: " + left + " left, was " + Math.round(end - m)); }
            worst = Math.max(worst, Math.abs(left - (end - m)));
        }
        Snapshot off = new Snapshot(); off.carOn = true; off.condActive = 0; pc.step(off, t0 + (long) (end * 60000));
        return worst;
    }

    /** the time left while preconditioning (an owner, 2026-12-31: 75 min shown at first, it took 46) */
    static void warmUp() {
        double w = warmed(new Precondition(), 2, 4.2, 2.32, true);
        check(w < 6, "warming: the owner's 46 min, never off by more than 6 (" + Math.round(w) + ")");
        for (double per = 1.5; per <= 4; per += .5) {
            Precondition pc = new Precondition(); double a = warmed(pc, 2, per * 2, per, true), b = 0;
            for (int i = 0; i < 4; i++) b = warmed(pc, 2, per * 2, per, false);
            check(b <= a + 1 && b < 5, "warming: " + per + " min a degree: off by " + Math.round(a) + " min at worst, by the fifth time " + Math.round(b));
        }
        Precondition pc = new Precondition(); warmed(pc, 18, 5, 9, false);
        check(pc.perC == 2.5f, "warming: a short one teaches nothing");
        for (int m = 0; m < 14; m++) {   // the indicator still on at the charger
            Snapshot s = new Snapshot();
            s.carOn = s.conditioning = s.charging = s.fast = true; s.condActive = m < 13 ? 1 : 0; s.battTempC = 8 + m; s.time = m * 60000L;
            pc.track(s, s.time);
        }
        check(pc.perC == 2.5f, "warming: a fast charge's own heat teaches nothing");
    }

    static void mqtt() {
        byte[] c = MqttTest.connect("kw", "u", "p");
        check(c[0] == 0x10 && c[1] == c.length - 2 && c[8] == 4 && c[9] == (byte) 0xC2, "mqtt: CONNECT with user and password, clean session");
        byte[] p = MqttTest.publish("kilowatch/status", "{}", true);
        check(p[0] == 0x31 && p[1] == 2 + 16 + 2, "mqtt: retained PUBLISH");
        byte[] big = MqttTest.publish("t", new String(new char[200]).replace('\0', 'x'), false);
        check(big[0] == 0x30 && (big[1] & 0xff) == (203 % 128 | 0x80) && big[2] == 1, "mqtt: length over 127 in two bytes");
        String d = Mqtt.discovery("kilowatch", Mqtt.SENSORS[0], "mi");
        check(d.contains("\"unique_id\":\"kilowatch_battery\"") && d.contains("value_json.get('battery')"), "mqtt: Home Assistant discovery");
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
        check(e != null && Math.abs(e.cost - e.wallKwh * 0.12f) < 0.001, "place cost: the place's own rate, not the AC rate");
        t.where = ""; t.whereRate = Float.NaN;
        for (int i = 0; i <= 20; i++) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i), (200 + i) * 60 * sec));
        e = t.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 120), 221 * 60 * sec));
        check(e != null && Math.abs(e.cost - e.wallKwh * 0.17f) < 0.001 && Float.isNaN(e.rate), "place cost: no place, the AC rate");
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

    static boolean keepOn(KeepConditioning k, int setting, boolean ready, boolean there, long now) { return k.step(setting, ready, there, !ready, true, now) == KeepConditioning.SEND; }

    /** the setting put back only when nobody was there to turn it off (KeepConditioning) */
    static void keepConditioning() {
        KeepConditioning k = new KeepConditioning(true);
        long t = 0; int sent = 0;
        for (int i = 0; i < 12; i++) if (keepOn(k, 1, true, true, t += 5000)) sent++;
        check(sent == 0, "keep conditioning: on, nothing sent");
        for (int i = 0; i < 12; i++) if (keepOn(k, i < 6 ? 1 : 0, false, false, t += 5000)) sent++;
        check(sent == 0 && k.wanted, "keep conditioning: off while the car is off: waits for the drive");
        check(!keepOn(k, 0, false, true, t += 5000) && !keepOn(k, 0, true, true, t += 5000) && !keepOn(k, 0, true, true, t += 5000), "keep conditioning: not in the first 10 s of READY");
        check(keepOn(k, 0, true, true, t += 5000), "keep conditioning: back on at the drive");
        check(!keepOn(k, 1, true, true, t += 5000), "keep conditioning: once is enough");
        check(!keepOn(k, 0, true, true, t += 5000) && !k.wanted, "keep conditioning: turned off by someone in the car: their choice");
        for (int i = 0; i < 40; i++) if (keepOn(k, 0, i > 20, i > 18, t += 5000)) sent++;
        check(sent == 0, "keep conditioning: and still is on the next drive");
        keepOn(k, 1, true, true, t += 5000);
        check(k.wanted, "keep conditioning: on again, kept again");
        k = new KeepConditioning(true); t += 3600000;   // the head unit was off, and so was the setting when it came back
        for (int i = 0; i < 700; i++) if (keepOn(k, 0, true, true, t += 5000)) sent++;
        check(sent == 3, "keep conditioning: a car that doesn't take it gets it three times a drive (" + sent + ")");
        keepOn(k, 0, false, false, t += 5000);
        for (int i = 0; i < 5; i++) if (keepOn(k, 0, true, true, t += 5000)) sent++;
        check(sent == 4, "keep conditioning: tried again the next drive");
        t += 8 * 3600000L;   // the head unit slept from one drive to the next: no reading with the car off
        for (int i = 0; i < 5; i++) if (keepOn(k, 0, true, true, t += 5000)) sent++;
        check(sent == 5, "keep conditioning: a night asleep is a new drive too");
        k = new KeepConditioning(true); keepOn(k, 1, true, true, t += 5000);
        for (int i = 0; i < 20; i++) check(!keepOn(k, -1, true, true, t += 5000), "keep conditioning: not read, nothing sent");
        k = new KeepConditioning(false);
        for (int i = 0; i < 20; i++) check(!keepOn(k, 0, true, true, t += 5000), "keep conditioning: the choice to have it off survives a restart");
    }

    /** a fast charge of 20 min from t: the battery's temperature is known after a minute; what was said */
    static String fastCharge(ColdCharge k, long t, int temp, float soc, int setting, long last, boolean fast, int late) {
        String said = null;
        for (int i = 0; i < 240; i++) {
            Snapshot s = new Snapshot(); s.time = t + i * 5000; s.charging = true; s.fast = fast; s.soc = soc + i / 20f; s.raw.put("EV_BATTERYCONDITIONING", setting);
            if (i >= late) s.battTempC = temp + i / 24;
            String x = k.step(s, last, "43\u00b0F");
            if (x != null) { check(said == null, "cold fast charge: said once"); said = x; }
        }
        return said;
    }

    static void coldCharge() {
        long t = 1798000000000L, day = 86400000L;
        String x = fastCharge(new ColdCharge(), t, 6, 33, 2, 0, true, 12);
        check(x != null && x.contains("43\u00b0F") && !x.contains("setting"), "cold fast charge: said (" + x + ")");
        x = fastCharge(new ColdCharge(), t, 6, 33, 1, 0, true, 12);
        check(x != null && x.contains("turn on the Battery Conditioning setting"), "cold fast charge: with the setting off, that first");
        check(fastCharge(new ColdCharge(), t, 6, 33, 2, 0, false, 12) == null, "cold fast charge: not on AC");
        check(fastCharge(new ColdCharge(), t, 10, 33, 2, 0, true, 12) == null, "cold fast charge: not from 10 C");
        check(fastCharge(new ColdCharge(), t, 6, 75, 2, 0, true, 12) == null, "cold fast charge: not on a nearly full battery");
        check(fastCharge(new ColdCharge(), t, 6, 33, 2, 0, true, 90) == null, "cold fast charge: too late to tell how it began");
        check(fastCharge(new ColdCharge(), t, 6, 33, 2, 0, true, 999) == null, "cold fast charge: temperature not known");
        check(fastCharge(new ColdCharge(), t, 6, 33, 2, t - 3 * day, true, 12) == null && fastCharge(new ColdCharge(), t, 6, 33, 2, t - 15 * day, true, 12) != null, "cold fast charge: every two weeks at most");
        ColdCharge k = new ColdCharge(); Snapshot s = new Snapshot(); s.time = t - 1200000; s.condActive = 1; k.step(s, 0, "");
        check(fastCharge(k, t, 6, 33, 2, 0, true, 12) == null, "cold fast charge: not after preconditioning on the way");
        k = new ColdCharge(); k.tried(t - 900000);
        check(fastCharge(k, t, 6, 33, 2, 0, true, 12) == null, "cold fast charge: nor when the owner tried and the car didn't");
        s.time = t + 3600000; s.condActive = 0; k.step(s, 0, "");
        check(fastCharge(k, t + day, 6, 33, 2, 0, true, 12) != null, "cold fast charge: said for the next one");
    }

    /** parked from t0 for so many hours, woken every so many minutes for 4 min each; says if a warning came */
    static boolean parked(Wakes[] w, long t0, double hours, int every, boolean restarts) {
        for (long t = t0 + 5000; t < t0 + (long) (hours * 3600000L); t += every * 60000L) {
            if (restarts) { String s = w[0].save(); if (s != null) keptWakes = s; w[0] = new Wakes(keptWakes); }   // the head unit starts anew
            for (long x = 0; x < 240000 && x < every * 60000L - 100000; x += 5000) if (w[0].step(t + x, false, Float.NaN)) check(false, "woken: nothing said to an empty car");
        }
        return w[0].open;
    }
    static String keptWakes = "";
    static long driven(Wakes w, long t, int min) { for (int i = 0; i < min * 12; i++) w.step(t += 5000, true, Float.NaN); return t; }

    /** a parked car woken again and again (Wakes): the owner's openHAB, not the head unit's own wake-ups */
    static void wakes() {
        long t0 = 1798000000000L;
        for (int k = 0; k < 2; k++) {
            Wakes[] w = { new Wakes("") }; keptWakes = "";
            check(!parked(w, t0, 24, 5, k == 1), "woken: the car never seen on: nothing to go by");
            long t = driven(w[0], t0 + 25 * 3600000L, 20); keptWakes = String.valueOf(w[0].save());
            check(!parked(w, t, 2.9, 5, k == 1), "woken: the first hours after parking don't count");
            check(parked(w, t + 3 * 3600000L, 3, 5, k == 1) && w[0].count >= Wakes.MANY, "woken: every 5 minutes: noticed (" + w[0].count + ")");
            check(w[0].step(t + 7 * 3600000L, true, Float.NaN) && !w[0].step(t + 7 * 3600000L + 5000, true, Float.NaN), "woken: said once, with the car on");
            check(!new Wakes(w[0].save()).step(t + 7 * 3600000L + 9000, true, Float.NaN), "woken: not said again after a restart");
            check(w[0].open, "woken: open until it's seen");
            w[0].seen(t + 7 * 3600000L); keptWakes = String.valueOf(w[0].save());
            check(!parked(w, t + 11 * 3600000L, 24, 5, k == 1), "woken: not again within a week");
            t = driven(w[0], t + 8 * 24 * 3600000L, 5); String s = w[0].save(); if (s != null) keptWakes = s;
            check(parked(w, t + 4 * 3600000L, 9, 30, k == 1), "woken: again after a week, every half hour");
        }
        Wakes[] w = { new Wakes("") };
        long t = t0;
        for (int d = 0; d < 30; d++) {   // a usual month: three drives a day, half-hourly wake-ups for 2 h after each, a few in the night
            for (int i = 0; i < 3; i++) { t = driven(w[0], t0 + d * 86400000L + (8 + i * 5) * 3600000L, 30); if (parked(w, t, 2.2, 30, false)) check(false, "woken: the head unit's own wake-ups"); }
            if (parked(w, t + 4 * 3600000L, 7, 100, false)) check(false, "woken: a few in the night are fine");
        }
        check(!w[0].open && w[0].count == 0, "woken: a usual month, no warning");
        w[0] = new Wakes(""); t = driven(w[0], t0, 10); parked(w, t + 3 * 3600000L, 3, 5, false);
        check(!w[0].step(t + 5 * 86400000L, true, Float.NaN) && !w[0].open, "woken: long over: not said any more");
        w[0] = new Wakes(""); t = t0;   // 59 % at parking, the head unit woken every 5 min, only some readings with a level; 53.5 % at the next drive
        for (int i = 0; i < 20; i++) w[0].step(t += 5000, true, 59);
        for (int i = 1; i < 300; i++) { String s = w[0].save(); if (s != null) keptWakes = s; w[0] = new Wakes(keptWakes); w[0].step(t + i * 300000L, false, i % 9 == 0 ? 59 - i / 60 * .5f : i % 2 == 0 ? 0 : Float.NaN); }
        w[0].step(t + 26 * 3600000L, true, 53.5f);
        check(w[0].open && w[0].drop == 5.5f, "woken: the battery's drop while parked (" + w[0].drop + ")");
        for (int i = 0; i < 200; i++) w[0].step(t + 26 * 3600000L + i * 5000, true, 53.5f - i / 10 * .5f);
        check(w[0].drop == 5.5f, "woken: driving isn't part of it");
        w[0] = new Wakes(""); for (int i = 0; i < 20; i++) w[0].step(t0 + i * 5000, true, 40);
        for (int i = 1; i < 200; i++) w[0].step(t0 + i * 300000L, false, i < 60 ? 40 : 80 - i / 60 * .5f);
        check(w[0].open && w[0].drop <= 1.5f, "woken: a charge in between isn't a drop (" + w[0].drop + ")");
        check(!new Wakes("x;y").open && !new Wakes("1;2;3;4;1;0;5;6;z").open, "woken: a broken note is no warning");
    }

    /** without the switch: asked once, in Park, and only about a change nobody made at the screen */
    static void askConditioning() {
        KeepConditioning k = new KeepConditioning(false);
        long t = 100000; int asks = 0, tells = 0;
        for (int i = 0; i < 20; i++) check(k.step(0, true, true, true, false, t += 5000) == 0 && !k.open, "ask conditioning: never seen on: no question");
        k.step(1, true, true, true, false, t += 5000); k.step(1, false, false, true, false, t += 5000);
        t += 9 * 3600000L;   // overnight; off the next morning
        check(k.step(0, false, true, true, false, t += 5000) == 0 && k.step(0, true, true, true, false, t += 5000) == 0 && !k.open, "ask conditioning: not on the first readings");
        check(k.step(0, true, true, true, false, t += 5000) == KeepConditioning.ASK && k.open, "ask conditioning: asked in Park at the start");
        for (int i = 0; i < 50; i++) { int w = k.step(0, true, true, i > 20, false, t += 5000); if (w != 0) asks++; }
        check(asks == 0 && k.open, "ask conditioning: opened once a start, driving or not; still open");
        k.leaveOff();
        t += 9 * 3600000L;
        for (int i = 0; i < 20; i++) if (k.step(0, true, true, true, false, t += 5000) != 0 || k.open) asks++;
        check(asks == 0, "ask conditioning: left off: not asked again");
        k.step(1, true, true, true, false, t += 5000); t += 9 * 3600000L;
        for (int i = 0; i < 20; i++) { int w = k.step(0, true, true, i > 10, false, t += 5000); if (w == KeepConditioning.TELL) { tells++; check(i < 11, "ask conditioning: told while driving"); } if (w == KeepConditioning.ASK) { asks++; check(i == 11, "ask conditioning: asked on parking"); } }
        check(tells == 1 && asks == 1, "ask conditioning: set off before it could be asked: said once, asked at the stop");
        check(k.step(1, true, true, true, false, t += 5000) == 0 && !k.open, "ask conditioning: on again: the question is gone");
        k.step(0, true, true, true, false, t += 5000);
        for (int i = 0; i < 20; i++) if (k.step(0, true, true, true, false, t += 5000) != 0 || k.open) asks++;
        check(asks == 1, "ask conditioning: turned off by someone in the car: no question");
    }

    /** what kind of pop-up each sentence is (Say): the ones CarWriter, ChargePort and the star keys say */
    static void said() {
        String[] done = { "Charge limits set: AC 80%, DC 100%", "Charging current set: 60%", "Off-peak hours set", "Departures set", "Battery Conditioning setting on", "Battery Conditioning setting off",
            "Charging stopped at 61%. Your limits stay as they are.", "Limit lowered to 50%, so the car ends the charge. Charge limits set: AC 50%, DC 80%", "Limits back to AC 80%, DC 100%. Charge limits set: AC 80%, DC 100%",
            "Charging again, to 80%.", "The charge port is open.", "Charge port: The charge port is closed.", "Sent. The car reports the door changed." };
        String[] notice = { "Sent charge limits AC 87%, DC 80%; the car now shows AC 90%, DC 80%", "Sent charging current 60%; the car shows nothing yet", "Sent off-peak hours; the car took 11 PM\u20137 AM, but shows none for weekends",
            "Sent the Battery Conditioning setting: on; the car shows off", "Sent departures; the car shows off / off", "Changing settings is switched off (Settings).", "Not sent: the battery is past that by now.", "Can't stop: the battery is below 50%.",
            "The car didn't stop charging, and lowering its limit can't: the battery is below 50%.", "The car hasn't started charging. Try again, or unplug and plug back in.", "Can't start: unplugged.", "Put the car in Park first.",
            "Unplug the charger first: nothing sent.", "The car doesn't report the door open: nothing sent.", "Sent. If the port didn't open, unlock the car's doors and try again.", "Left out: departure 1.",
            "Charging again, to 80%. The car now shows limits of AC 90%, DC 80%.", "Kilowatch is starting: press the star key again in a moment.", "Kilowatch: no reading from the car yet", "Kilowatch: changing charge settings is off", "Kilowatch: Something keeps waking your car while it's parked. Open Kilowatch to see more." };
        String[] error = { "Stopped: SecurityException", "Couldn't send: x", "Couldn't send it: x", "The EV service isn't answering: nothing sent.", "Can't read the gear: nothing sent.", "Kilowatch: couldn't do that (x)" };
        String[] info = { "Kilowatch: Cold battery (43\u00b0F): this charge may be slow. Next time, start preconditioning about 45 minutes before.", "The car already has these settings.", "The charge has ended.", "Nothing to change.", "Nothing to put back.", "Your limits go back when you unplug, or with \u201cPut limits back\u201d.", "Settings > Rates and battery turns it back on." };
        for (String x : done) check(Say.of(x) == Say.DONE, "pop-up, done: " + x);
        for (String x : notice) check(Say.of(x) == Say.NOTICE, "pop-up, notice: " + x);
        for (String x : error) check(Say.of(x) == Say.ERROR, "pop-up, error: " + x);
        for (String x : info) check(Say.of(x) == Say.INFO, "pop-up, info: " + x);
        check(Say.of(java.util.Arrays.asList(done[0], notice[1])) == Say.NOTICE && Say.of(java.util.Arrays.asList(done[7], info[4])) == Say.DONE, "pop-up: the line that matters most");
        check(Say.parts("Charge port: The charge port is open.")[0].equals("Charge port") && Say.parts("Kilowatch: no reading")[0].equals("No reading") && Say.parts("Kilowatch is starting: press the star key again")[1].isEmpty()
            || Say.parts("Kilowatch is starting: press")[0].equals("Kilowatch is starting"), "pop-up: title and line");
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
        check(Decoder.door(2, null) == 0 && Decoder.door(1, 255) == 0 && Decoder.door(2, 1) == 0 && Decoder.door(255, 255) == 0, "charge port door: the first source while it says something");
        check(Decoder.door(255, 1) == 1 && Decoder.door(255, 2) == 1 && Decoder.door(0, 2) == 1 && Decoder.door(null, 1) == 1, "charge port door: an Ioniq 6's, from the second");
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
        Snapshot snap = new Snapshot();
        check(DepartureSchedule.next(ChargePlan.fromCar(snap), MON, UTC) == DepartureSchedule.UNAVAILABLE,
            "a missing schedule is not an empty schedule");
        int[] raw = new int[28];
        snap.groups.put("getLastDepartTimeNClimateSet", raw);
        raw[2] = 1;
        check(DepartureSchedule.next(ChargePlan.fromCar(snap), MON, UTC) == DepartureSchedule.NONE,
            "a disabled slot has no departure");
        raw[9] = 1;
        check(DepartureSchedule.next(ChargePlan.fromCar(snap), jt(-1, 0, 0), UTC) == MON,
            "Sunday to Monday midnight, inclusive 24-hour boundary");
        check(DepartureSchedule.next(ChargePlan.fromCar(snap), jt(-2, 23, 59), UTC) == DepartureSchedule.NONE,
            "Monday midnight is beyond the horizon on Saturday");
        raw[1] = 7;
        check(DepartureSchedule.next(ChargePlan.fromCar(snap), jt(-1, 20, 0), UTC) == DepartureSchedule.UNAVAILABLE,
            "invalid minutes cannot trigger the no-departure action");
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
            x.kind = "ac"; x.where = "Home"; x.start = jt(k, 19, 0); x.end = jt(k, 22, 0); x.kwh = 21 + k * 0.3f; x.soc0 = 40; x.soc1 = 40 + x.kwh / 77.4f * 100;
            h.add(x);
        }
        check(Float.isNaN(Habits.rateKw(h.subList(0, 1), "Home", 77.4f))
            && Habits.rateKw(h.subList(0, 1), "Home", 77.4f, true) > 6.9f, "only Departure Schedule uses one qualifying session");
        check(Math.abs(Habits.rateKw(h, "Home", 77.4f) - 7.1f) < 0.01f, "habits: charging speed at Home: " + Habits.rateKw(h, "Home", 77.4f));
        check(Float.isNaN(Habits.rateKw(h, "Work", 77.4f)), "habits: no speed for a place with no sessions");
    }

    static void justInTime() {
        long now = jt(0, 19, 0);
        long dep = jt(1, 7, 40);
        // 40 -> 80 % of 77.4 kWh = 30.96 kWh at 7.2 kW = 4.3 h; ready 7:10 - 4:18 = 2:52 -> 2:50
        JustInTime.Plan p = JustInTime.plan(now, 40, 80, 77.4f, 7.2f, dep, 30, null, false, UTC);
        check(p != null && p.startMin == 2 * 60 + 50 && p.endMin == 9 * 60 + 40 && p.ready == jt(1, 7, 10),
            "just in time: starts 2:50, window to 9:40, ready 7:10: " + (p == null ? JustInTime.why : Habits.clock(p.startMin) + "-" + Habits.clock(p.endMin)));
        for (int margin = 5; margin <= 60; margin += 5) {
            JustInTime.Plan trial = JustInTime.plan(now, 38, 65, 77.4f, 10.3f, dep, margin, null, false, UTC);
            long wait = Tonight.build("Home", now, 38, 80, 65, 77.4f, 10.3f, dep, null, trial, UTC).waitingFull()[1];
            check(wait >= 5 * 60000L && Math.abs(wait - margin * 60000L) <= (margin == 5 ? 10 : 5) * 60000L,
                "ready margin tracks total time at target: " + margin);
        }
        check(JustInTime.plan(now, 79.5f, 80, 77.4f, 7.2f, dep, 30, null, false, UTC) == null, "just in time: already at the limit, nothing");
        check(JustInTime.plan(jt(1, 2, 30), 40, 80, 77.4f, 7.2f, dep, 30, null, false, UTC) == null, "just in time: needs to start now, nothing");
        check(JustInTime.plan(now, 40, 80, 77.4f, Float.NaN, dep, 30, null, false, UTC) == null, "just in time: speed not learned, nothing");
        // the owner's own off-peak hours 23:00-6:00 (only): it starts later inside them and is done by their end,
        // 6:00, not by 7:10 (the car stops at 6:00): 4:55 -> 4:50
        p = JustInTime.plan(now, 70, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC);
        check(p != null && p.startMin == 4 * 60 + 50 && p.endMin == 6 * 60 && p.ready == jt(1, 6, 0),
            "just in time: inside the owner's window, done by its end: "
            + (p == null ? JustInTime.why : Habits.clock(p.startMin) + "-" + Habits.clock(p.endMin)));
        // 40 -> 80 % there: 4.3 h before 6:00 = 1:42 -> 1:40
        p = JustInTime.plan(now, 40, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC);
        check(p != null && p.startMin == 100 && p.endMin == 6 * 60, "just in time: a long charge still fits the owner's end: "
            + (p == null ? JustInTime.why : Habits.clock(p.startMin) + "-" + Habits.clock(p.endMin)));
        p = JustInTime.plan(jt(1, 0, 5), 40, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC);
        check(p != null && p.startMin == 100 && p.endMin == 360, "minimum reached inside overnight hours keeps the hard end");
        Tonight stopped = Tonight.build("Home", now, 30, 80, 80, 77.4f, 7.2f, dep,
            new int[] { 23 * 60, 6 * 60 }, null, UTC);
        stopped.projectStop(40, 77.4f, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC);
        check(stopped.minimumAt > jt(1, 0, 0) && stopped.start == p.start && stopped.end <= p.end,
            "Stop and Wait preview follows the owner's first leg and cutoff");
        Tonight late = Tonight.build("Home", jt(1, 5, 0), 30, 80, 80, 77.4f, 7.2f, dep, null, null, UTC);
        late.projectStop(40, 77.4f, 30, null, false, UTC);
        check(late.minimumAt == 0 && late.start == late.at, "no projected pause when already short on time");
        p = JustInTime.plan(jt(0, 8, 5), 40, 80, 77.4f, 7.2f, dep, 30, null, false, UTC);
        check(p != null && p.end == jt(1, 8, 0) && p.start > jt(1, 0, 0),
            "recurring delayed window excludes current time for a departure nearly a day away");
        long monday = jt(7,7,0);
        long sat = DepartureSchedule.firstCheck(jt(4,18,0), monday, UTC);
        long sun = DepartureSchedule.nextCheck(sat, UTC);
        check(sat == jt(5,9,0) && sun == jt(6,8,50) && DepartureSchedule.finalCheck(sat, monday, UTC) == sun
            && DepartureSchedule.firstCheck(jt(5,9,3), monday, UTC) == sun,
            "Hold and Wait: Saturday 09:00, then Sunday 08:50 without reopening Saturday");
        JustInTime.Plan finalLeg = JustInTime.plan(sun, 35, 80, 75, 7.5f, monday, 30, null, false, UTC);
        check(finalLeg != null && finalLeg.start == jt(7,2,0) && finalLeg.endMin == 530,
            "Sunday handoff: Monday 02:00 start excludes Sunday 08:50");
        // with "prefer off-peak" (not only) the car may go on after the end, at a dearer rate: planned to be done by it all the same
        p = JustInTime.plan(now, 70, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, false, UTC);
        check(p != null && p.startMin == 5 * 60 && p.endMin == 9 * 60 + 40 && p.ready == jt(1, 6, 0), "just in time: prefer off-peak: done in the cheap hours, free to go on if it runs late: "
            + (p == null ? JustInTime.why : Habits.clock(p.startMin) + "-" + Habits.clock(p.endMin)));
        check(JustInTime.plan(now, 5, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, false, UTC) == null, "just in time: prefer off-peak, too much for the cheap hours: the car starts with them");
        check(JustInTime.plan(now, 5, 80, 77.4f, 7.2f, dep, 30, new int[] { 23 * 60, 6 * 60 }, true, UTC) == null,
            "just in time: never earlier than the owner's off-peak start");
    }

    static void packSize() {
        check(!PackSize.seen(0) && !PackSize.seen(255) && !PackSize.seen(255) && PackSize.health == 0, "battery health: 0 and 255 are no value");
        check(PackSize.usable(77.4f) == 77.4f && Float.isNaN(PackSize.usable(Float.NaN)), "no health: the size when new");
        Snapshot s = Decoder.decode(driving().set("HS_BMS_SOH", 90), 0);
        check(PackSize.health == 0 && s.capacityKwh == s.capacityNewKwh, "one odd reading isn't enough");
        s = Decoder.decode(driving().set("HS_BMS_SOH", 90), 0);
        check(PackSize.health == 90 && Math.abs(s.capacityKwh - 69.66f) < 0.01f && Math.abs(s.capacityNewKwh - 77.4f) < 0.01f, "health 90%: 69.7 of 77.4 kWh");
        s = Decoder.decode(driving().set("HS_BMS_SOH", 0), 0);
        check(Math.abs(s.capacityKwh - 69.66f) < 0.01f, "kept while the car doesn't give it");
        PackSize.own = 65;
        s = Decoder.decode(driving(), 0);
        check(s.capacityKwh == 65 && Energy.line(56, 100, s.capacityKwh).startsWith("\u2248 36.4 kWh \u00b7 28.6 kWh"), "the owner's size wins: 56% of 65 kWh");
        PackSize.own = 5;
        check(Math.abs(PackSize.usable(77.4f) - 69.66f) < 0.01f, "an impossible size isn't used");
        check(PackSize.parse("65,5") == 65.5f && PackSize.parse("").isNaN() && PackSize.parse("0").isNaN() && PackSize.parse("650") == null && PackSize.parse("x") == null, "typed sizes");
        PackSize.own = Float.NaN; PackSize.health = 0;
    }

    /** a drive as the car reports it: the level in half percents, the total in whole kWh cut off; every 5 s. Each percent holds more near the top */
    private static float level(float kwhOut, float size, float from) {
        float soc = from;
        for (float e = 0; e < kwhOut; e += 0.01f) soc -= 0.01f / (size / 100 * (soc > 80 ? 1.12f : 1));
        return soc;
    }
    static long drivePack(PackMeasure m, long t, float size, float from, float to, float kw, int breakAt) {
        for (int i = 0; ; i++, t += 5000) {
            float e = kw * i * 5 / 3600f, soc = level(e, size, from);
            if (i == breakAt) t += 120000;
            Snapshot s = Decoder.decode(driving().set("DISPLAY_SOC", Math.round(soc * 2)).set("XEV_BATPWRSUM_KWH", (int) e * 10).set("XEV_MIN_BATT_TEMP", 15), t);
            if (soc <= to) { m.update(Decoder.decode(driving().set("DISPLAY_SOC", Math.round(soc * 2)).set("EV_RDY", 0).set("XEV_BATPWRSUM_KWH", 0), t)); return t; }
            m.update(s);
        }
    }

    private static byte[] ip(int a, int b, int c, int d) { return new byte[] { (byte) a, (byte) b, (byte) c, (byte) d }; }

    /** the phone page: the home network only, wherever the CarPlay hotspot is */
    static void homeNet() {
        HomeNet.Net home = new HomeNet.Net("wlan0", ip(192, 168, 1, 50), 24), modem = new HomeNet.Net("rmnet0", ip(10, 20, 30, 40), 30),
            adb = new HomeNet.Net("eth0", ip(192, 168, 0, 123), 24), stock = new HomeNet.Net("wlan0", ip(192, 168, 0, 1), 24);
        java.util.List<HomeNet.Net> l = java.util.Arrays.asList(modem, adb, home);
        check(HomeNet.allowed(home.ip, ip(192, 168, 1, 7), l), "phone page: a phone at home");
        check(HomeNet.allowed(home.ip, ip(100, 80, 1, 2), l), "phone page: from beyond the home router (a VPN)");
        check(!HomeNet.allowed(ip(10, 20, 30, 40), ip(10, 9, 9, 9), l), "phone page: not over the modem");
        check(!HomeNet.allowed(adb.ip, ip(192, 168, 0, 5), l), "phone page: not over the car's internal network");
        HomeNet.Net same = new HomeNet.Net("wlan0", ip(192, 168, 0, 44), 24);
        check(HomeNet.allowed(same.ip, ip(192, 168, 0, 5), java.util.Arrays.asList(adb, same)), "phone page: a home network with the internal one's range");
        l = java.util.Arrays.asList(modem, stock);
        check(!HomeNet.allowed(stock.ip, ip(192, 168, 0, 20), l) && !HomeNet.home(stock), "phone page: not on the car's own hotspot");
        for (String name : new String[] { "tether", "wlan1" }) for (byte[] at : new byte[][] { ip(192, 168, 77, 1), ip(172, 20, 77, 1), ip(10, (byte) 247, 77, 1), ip(192, 168, 0, 1) }) {
            HomeNet.Net spot = new HomeNet.Net(name, at, 24);
            byte[] phone = at.clone(); phone[3] = 15;
            l = java.util.Arrays.asList(spot, home, modem);
            check(!HomeNet.home(spot) && !HomeNet.allowed(at, phone, l), "phone page: not on HMG-API's hotspot, " + spot + " on " + name);
            check(!HomeNet.allowed(home.ip, phone, l), "phone page: nor by our home address from there, " + spot);
            check(HomeNet.allowed(home.ip, ip(192, 168, 1, 7), l), "phone page: still at home beside it, " + spot);
        }
        l = java.util.Arrays.asList(new HomeNet.Net("tether", ip(192, 168, 77, 1), -128), home);
        check(!HomeNet.allowed(home.ip, ip(192, 168, 77, 15), l), "phone page: a prefix that makes no sense counts as /24");
        l = java.util.Arrays.asList(new HomeNet.Net("wlan0", ip(10, 0, 5, 9), 20), modem);
        check(HomeNet.allowed(ip(10, 0, 5, 9), ip(10, 0, 9, 1), l), "phone page: a home network that isn't a /24");
        byte[] six = new byte[16]; six[0] = (byte) 0xfe; six[1] = (byte) 0x80;
        check(!HomeNet.allowed(six, six, java.util.Arrays.asList(stock)) && !HomeNet.allowed(null, home.ip, java.util.Arrays.asList(home)), "phone page: not over IPv6, whose addresses don't say which network");
    }

    static void packMeasure() {
        Mem st = new Mem();
        PackMeasure m = new PackMeasure(st);
        long t = drivePack(m, 1000000, 74, 99, 82, 40, -1);
        check(m.driven() == 0 && Float.isNaN(m.kwh()), "pack by drives: above 80% doesn't count");
        t = drivePack(m, t + 60000, 74, 95, 62, 40, -1);
        check(m.driven() > 15 && m.driven() <= 18 && Float.isNaN(m.kwh()), "pack by drives: from 95%, only from 80 on, and no figure yet: " + m.driven());
        t = drivePack(m, t + 60000, 74, 62, 12, 60, -1);
        check(m.driven() > 50 && Math.abs(m.kwh() - 74) < 1.5f, "pack by drives: 74 kWh, down to 12% but counted to 20: " + m.kwh() + " from " + m.driven() + "%");
        String kept = st.read(PackMeasure.LOG);
        check(kept.split("\n").length == 2 && kept.split("\n")[0].split(",").length == 5 && new PackMeasure(st).kwh() == m.kwh(), "pack by drives: kept over a restart, with no time in it: " + kept.split("\n")[0]);
        float before = m.driven();
        t = drivePack(m, t + 60000, 74, 50, 47, 20, -1);
        check(m.driven() == before, "pack by drives: too short a stretch isn't kept");
        for (int i = 0; i < 12; i++) t = drivePack(m, t + 60000, 66, 78, 45, 50, 100 + i * 37);
        check(Math.abs(m.kwh() - 66) < 1.5f && m.driven() < PackMeasure.WINDOW + 40, "pack by drives: with pauses in the readings, and it follows a worn battery: " + m.kwh());
        PackMeasure odd = new PackMeasure(new Mem());
        for (int i = 0; i < 400; i++) odd.update(Decoder.decode(driving().set("DISPLAY_SOC", 150 - i / 8).set("XEV_BATPWRSUM_KWH", i % 50 == 49 ? 0 : i / 20 * 10), i * 5000L));
        check(Float.isNaN(odd.kwh()) || Math.abs(odd.kwh() - 80) < 8, "pack by drives: a total that drops to 0 now and then doesn't spoil it: " + odd.kwh());
        Mem bad = new Mem(); bad.write(PackMeasure.LOG, "70.0,30.0,30,10,98\n70.0,3");
        check(new PackMeasure(bad).kwh() == 75, "pack by drives: a line cut off is left out");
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
        float[][] m = Care.monthly(ev, h, dec, 1, UTC, 90);
        // 9 h resting at 100 %, plus the last sixth of 4 h 55 min of charging above 90 %
        check(Math.abs(m[0][0] - 9.82f) < 0.01f && Math.abs(m[0][1] - 14f) < 0.01f, "care: 9.8 h at 90 %+ of 14 h: " + m[0][0] + " of " + m[0][1]);
        check(Math.abs(Care.average(m[0]) - 89.1f) < 0.1f, "care: average level plugged in: " + Care.average(m[0]));
        // just in time: the same charge ending at 7:00, an hour before leaving
        x.start = jt(1, 2, 5); x.end = jt(1, 7, 0);
        m = Care.monthly(ev, h, dec, 1, UTC, 90);
        check(Math.abs(m[0][0] - 1.82f) < 0.01f, "care: charged just in time, 1.8 h at 90 %+: " + m[0][0]);
        check(Care.monthly(ev, h, dec + 1, 1, UTC, 90)[0][1] == 0, "care: other months empty");
        // the owner's own level: only what's above it
        ev.set(1, new Habits.Event(jt(1, 8, 0), false, "Home", 80)); x.end = jt(0, 23, 0); x.start = jt(0, 18, 5); x.soc1 = 80;
        check(Care.monthly(ev, h, dec, 1, UTC, 80)[0][0] == 0, "care: resting at exactly 80 % isn't above 80");
        ev.set(1, new Habits.Event(jt(1, 8, 0), false, "Home", 81)); x.soc1 = 81;
        check(Care.monthly(ev, h, dec, 1, UTC, 80)[0][0] > 9 && Care.monthly(ev, h, dec, 1, UTC, 85)[0][0] == 0, "care: 81 % is above 80, not 85");
        check(Care.next(90) == 80 && Care.next(80) == 85 && Care.next(85) == 90, "care: the levels in turn");
        // charger speed
        check(Math.abs(Habits.planKw(7.4f, Float.NaN) - 6.43f) < 0.01f && Habits.planKw(Float.NaN, 6.8f) == 6.8f, "speed: the owner's 7.4 kW plans at 6.4; none: learned");
        check(Habits.planKw(7.4f, 7.1f) == 7.1f && Math.abs(Habits.planKw(5f, 7.1f) - 4.35f) < 0.01f, "speed: not below what was seen, unless the figure typed is lower");
        check(Math.abs(Habits.planKw(11f, 7f) - 8.05f) < 0.01f, "speed: a figure far above what was seen is held back");
        check(Habits.typedKw("7,4 kW") == 7.4f && Float.isNaN(Habits.typedKw("")) && Float.isNaN(Habits.typedKw("74")), "speed: typed figures");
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
        check(m != null && m.startsWith("Charging stopped at 52%") && m.contains("limit 80%") && !e.complete && e.soc == 52 && e.limit == 80 && !e.fast, "charge end: stopped short, still plugged: " + m);
        check(e.step(off) == null, "charge end: said once");
        e.step(on);
        Snapshot full = Decoder.decode(notCharging(ac()).set("DISPLAY_SOC", 160), 100000);
        e.step(full); full.time += ChargeEnd.SETTLE;
        m = e.step(full);
        check("Charge complete: 80%.".equals(m) && e.complete && e.soc == 80, "charge end: at the limit -> complete: " + m);
        e.step(on);
        Snapshot out = Decoder.decode(driving(), 200000);
        e.step(out); out.time += 2 * ChargeEnd.SETTLE;
        check(e.step(out) == null, "charge end: nothing after unplugging");
        Snapshot near = Decoder.decode(notCharging(ac()).set("DISPLAY_SOC",157), 10000);
        e.step(on); e.step(near); near.time += ChargeEnd.SETTLE;
        check(e.step(near).startsWith("Charge complete") && e.complete, "1.5 points below the cached limit counts as complete");
        e.step(on); e.step(near, true); near.time += ChargeEnd.SETTLE;
        check(e.step(near, true).contains("paused") && !e.complete, "planned pause overrides completion tolerance");
        Snapshot shortOfLimit = Decoder.decode(notCharging(ac()).set("DISPLAY_SOC",156), 10000);
        e.step(on); e.step(shortOfLimit); shortOfLimit.time += ChargeEnd.SETTLE;
        check(e.step(shortOfLimit).startsWith("Charging stopped") && !e.complete, "two points below limit is stopped");
        Snapshot low = Decoder.decode(ac().set("TARGET_SOC_SLOW",120), 0);
        Snapshot paused = Decoder.decode(notCharging(ac()).set("OBC_CHG_FINISHED",1), 10000);
        check(paused.state == Snapshot.State.STOPPED && !paused.atTarget(), "finished flag at 52% with 80% target is not complete");
        e.step(low);
        e.step(paused);
        paused.time += ChargeEnd.SETTLE;
        String current = e.step(paused);
        check(current != null && current.contains("limit 60%") && e.limit == 60, "charge event retains the last limit seen while charging");
        e.step(low);
        e.step(paused, true);
        paused.time += ChargeEnd.SETTLE;
        check(e.step(paused,true).contains("paused at 52%"), "planned wait is a pause");
        Snapshot newLimit = Decoder.decode(notCharging(ac()).set("TARGET_SOC_SLOW",120).set("OBC_CHG_FINISHED",1),0);
        check(!ChargeEnd.current(paused, newLimit) && !ChargeEnd.current(paused, on), "limit change or resume invalidates notice");
        check(ChargeEnd.current(paused, paused), "unchanged event stays visible");
        Snapshot unknown = Decoder.decode(notCharging(ac()).set("TARGET_SOC_SLOW",0).set("OBC_CHG_FINISHED",1),0);
        check(unknown.state != Snapshot.State.DONE, "unknown target cannot confirm completion");
        check(Decoder.decode(notCharging(ac()).set("DISPLAY_SOC",159),0).state != Snapshot.State.DONE,
            "half a point below target is not complete");
        check(ChargePlan.sessionTimes(new int[] {7,31,63,7,31,63}) == null
            && ChargePlan.sessionTimes(new int[] {0,0,0,0,0,0}) == null
            && ChargePlan.sessionTimes(new int[] {0,9}) == null, "invalid and empty effective hours ignored");
        check(Arrays.equals(ChargePlan.sessionTimes(new int[] {6,23,0,0,7,50}),new int[] {1430,420}),
            "overnight session spans distinct days, minutes at 5 and 2");
        check(Arrays.equals(ChargePlan.sessionTimes(new int[]{1,4,40,1,6,50,123,0,1}),new int[]{290,400}),
            "Monday session 04:50 to 06:40");
        check(ChargePlan.sessionTimes(new int[]{7,3,10,2,7,10}) == null
            && ChargePlan.sessionTimes(new int[]{1,31,63,1,31,63}) == null
            && ChargePlan.sessionTimes(null) == null, "reject invalid session fields");
        Tonight planned = new Tonight();
        planned.target = 60;
        planned.limit = 80;
        planned.kw = 10;
        planned.start = paused.time + 60000;
        paused.capacityKwh = 75;
        Tonight updated = planned.forDisplay(paused);
        check(updated.target == 80 && Math.abs(updated.end - planned.start - 126 * 60000L) < 1000 && planned.target == 60,
            "display uses current limit and SOC without changing the saved plan: " + updated.soc + " to " + updated.target + " in " + (updated.end - planned.start));
        JustInTime.Plan window = new JustInTime.Plan();
        window.start = paused.time + 60000;
        window.startMin = 550;
        window.endMin = 560;
        paused.groups.put("getLastEconomicChargeTime", new int[] {9,1,9,2,0,0,0,0,3,0,0,0});
        PlanStatus status = new PlanStatus(paused, planned, window);
        check(status.limitChanged && status.waiting && status.hours == PlanStatus.Hours.SAVED,
            "matching saved hours do not require a projected session");
        paused.groups.put("getRealSchedInfo", new int[]{7,31,63,7,31,63,111,0,0});
        check(new PlanStatus(paused, planned, window).hours == PlanStatus.Hours.SAVED,
            "unset live timer leaves matching departure hours saved");
        Tonight hold = new Tonight();
        Calendar wake = Calendar.getInstance();
        wake.set(2026, Calendar.DECEMBER, 28, 9, 10, 0);
        hold.holdUntil = wake.getTimeInMillis();
        long originalTime = paused.time;
        paused.time = hold.holdUntil - 3600000L;
        status = new PlanStatus(paused, hold, null);
        check(status.hold && status.waiting && status.hours == PlanStatus.Hours.SAVED && !status.offPeakWait,
            "Smart Charging shows Hold and Wait with shared hours and no projected timer");
        paused.groups.put("getRealSchedInfo", new int[] {1,9,18,1,9,10});
        status = new PlanStatus(paused, hold, null);
        check(status.hold && status.waiting && status.hours == PlanStatus.Hours.SAVED,
            "a shorter projection keeps Hold and Wait visible");
        paused.charging = true;
        status = new PlanStatus(paused, hold, null);
        check(!status.waiting && status.earlyCharge, "active charging takes precedence over Hold and Wait");
        paused.charging = false;
        paused.groups.get("getLastEconomicChargeTime")[1] = 0;
        status = new PlanStatus(paused, hold, null);
        check(!status.waiting && status.hours == PlanStatus.Hours.DIFFERENT, "edited hours invalidate the hold");
        paused.groups.get("getLastEconomicChargeTime")[1] = 1;
        paused.time = originalTime;
        paused.groups.put("getRealSchedInfo", new int[] {0,9,20,0,9,10,87,0,1});
        status = new PlanStatus(paused, planned, window);
        check(status.limitChanged && status.waiting && status.hours == PlanStatus.Hours.CONFIRMED,
            "confirmed pause remains visible alongside an edited target");
        check(!status.offPeakWait, "a Smart Charging pause takes priority over its internal window");
        paused.groups.put("getRealSchedInfo", new int[] {0,9,20,0,8,10});
        status = new PlanStatus(paused, planned, window);
        check(status.waiting && !status.configuredChanged && status.hours == PlanStatus.Hours.SAVED,
            "a different projected finish leaves the saved plan intact");
        java.util.Calendar clock = java.util.Calendar.getInstance();
        clock.setTimeInMillis(paused.time);
        int nowMin = clock.get(java.util.Calendar.HOUR_OF_DAY) * 60 + clock.get(java.util.Calendar.MINUTE);
        int opens = (nowMin + 60) % 1440, closes = (nowMin + 120) % 1440;
        paused.groups.put("getRealSchedInfo", new int[]{0,opens/60,closes%60,0,closes/60,opens%60});
        check(new PlanStatus(paused, planned, window).waiting, "saved plan takes priority over the projected session");
        check(new PlanStatus(paused, null, null).offPeakWait, "standalone car schedule waits outside off-peak hours");
        paused.groups.get("getLastEconomicChargeTime")[8] = ChargePlan.MODE_PRIORITY;
        check(!new PlanStatus(paused, planned, window).offPeakWait, "priority alone cannot explain a pause");
        paused.groups.remove("getRealSchedInfo");
        paused.groups.put("getLastEconomicChargeTime", new int[] {9,1,9,2,9,1,9,2,3});
        check(new PlanStatus(paused, planned, window).hours == PlanStatus.Hours.SAVED,
            "saved hours distinguished from effective confirmation");
        paused.time = window.start;
        check(!new PlanStatus(paused, planned, window).waiting, "past start no longer shown as planned wait");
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
        check(Decoder.percent(161) == 80 && Decoder.percent(60) == 30 && Decoder.percent(99) == 49 && Decoder.percent(0) == -1 && Decoder.percent(255) == -1, "limits: odd rounds down, 0 and 255 none");
    }

    static Snapshot dr(long t, boolean on, float km, int m, int cl, int el, int soc2) {
        return Decoder.decode(driving().set("EV_RDY", on ? 1 : 0).set("HEV_CANDB_GEN", 2).set("MCU_MG1PWRAVNKWVAL", 0).set("MCU_MG2PWRAVNKWVAL", 10).set("PWR_OTHER_ECU", 30)
            .set("MCU_MG1MOTPOWER_WH", 0).set("MCU_MG2MOTPOWER_WH", m & 0xFFFF).set("DATC_CLMTPWRSUM_W", cl).set("LDC_LOADPWRSUMVAL", el)
            .set("DISPLAY_SOC", soc2).set("ODOMETER", Math.round(km * 10)), t);
    }

    /** a drive with a speed each second: cruise at kmh, stopping every so many seconds; gap: readings missing, k: the car's unit */
    static Style ride(int kmh, int every, double accel, int seconds, double k, double[] km, java.util.Random q) {
        Style s = new Style();
        double v = 0; boolean down = false;
        for (int i = 0; i < seconds; i++) {
            if (every > 0 && i % every == every - 40) down = true;
            if (down) { v = Math.max(0, v - accel * 3.6); if (v == 0 && i % every < every - 40) down = false; }
            else v = Math.min(kmh, v + accel * 3.6);
            km[0] += v / 3600;
            // the reading is whole numbers and a cruise never quite steady
            double r = v >= kmh ? v + q.nextInt(3) - 1 : v;
            s.add(i * 1000L + q.nextInt(120), (int) Math.round(r * k));
        }
        return s;
    }

    static Drives.Drive styled(Style s, double km, float wh, float climate) {
        Drives.Drive d = new Drives.Drive();
        d.end = 3600000; d.odo1 = (float) km; d.style = s; d.wh = new float[] { (float) (wh * km), (float) (climate * km), (float) (9 * km), 0, 0 };
        return d;
    }

    /** how it was driven (core/Style), and energy recovered */
    /** the energy added on screen: grows with every reading, stays within a step of the level's, and leaves the log alone */
    static void added() {
        java.util.Random q = new java.util.Random(5);
        boolean near = true, up = true, soon = true, log = true, held = true;
        for (int n = 0; n < 300; n++) {
            float kw = 1.3f + q.nextFloat() * 9.7f, loss = 1.02f + q.nextFloat() * 0.3f, was = 0;   // the loss isn't what it expects
            double real = 20 + q.nextFloat() * 40, cap = 77.4;
            long t = at(2, 18, 0), t0 = t;
            Mem m = new Mem(); Sessions g = new Sessions(m);
            for (int i = 0; i < 1500; i++) {
                boolean stop = i > 600 && i < 660;   // stopped for five minutes
                Snapshot s = new Snapshot();
                s.time = t; s.plugged = true; s.capacityKwh = (float) cap; s.odoKm = 1000;
                s.state = stop ? Snapshot.State.STOPPED : Snapshot.State.AC; s.powerKw = stop ? 0 : kw;
                s.soc = (float) (Math.floor(real * 2) / 2);
                g.update(s);
                Sessions.Session o = g.current();
                near &= o.shown >= o.kwh - 0.001f && o.shown <= o.kwh + 0.388f;
                up &= o.shown >= was - 0.001f;
                if (stop) held &= i == 601 || o.shown == was;
                if (t - t0 == 60000) soon &= Math.abs(o.shown - kw / 1.15f / 60) < 0.02f || o.kwh > 0;
                log &= Math.abs(o.kwh - (o.soc1 - o.soc0) / 100 * cap) < 0.001 && !o.csv().contains("shown");
                was = o.shown;
                if (!stop) real += kw / loss * 5 / 3600 / cap * 100;
                t += 5000;
            }
        }
        check(near, "added: within one step of the level's figure");
        check(up, "added: never goes back");
        check(soon, "added: counts from the first minute");
        check(held, "added: stands still while stopped");
        check(log, "added: the logged energy is still the level's");
    }

    static void readyBy() {
        java.util.TimeZone tz = java.util.TimeZone.getTimeZone("America/New_York");
        long now = at(3, 20, 7);
        check(Math.abs(ReadyBy.perPct(135, 80, 63, 6.6f, 77.4f) - 135 / 17f) < 0.01, "ready by: the car's own time left");
        check(Math.abs(ReadyBy.perPct(-1, 80, 63, 6.6f, 77.4f) - 7.74f) < 0.01, "ready by: else by the power");
        check(Float.isNaN(ReadyBy.perPct(-1, 80, 63, Float.NaN, 77.4f)) && Float.isNaN(ReadyBy.perPct(5, 80, Float.NaN, 7, 77)), "ready by: not offered when neither is known");
        java.util.Random q = new java.util.Random(11);
        boolean clock = true, time = true, range = true, moves = true;
        for (int i = 0; i < 20000; i++) {
            float soc = q.nextInt(198) / 2f, per = (float) Math.exp(q.nextFloat() * 6 - 1.5);   // from 0.2 to 90 minutes a percent
            long step = ReadyBy.step(per) * 60000L, t = ReadyBy.snap(now, soc, per, now + (long) (q.nextFloat() * 120 * per * 60000), tz);
            int v = ReadyBy.limit(now, soc, per, t);
            clock &= (t + tz.getOffset(now)) % step == 0;
            range &= v > soc && v >= 50 && v <= 100;
            time &= v == ReadyBy.lowest(soc) || ReadyBy.at(now, soc, per, v) <= t + 60000;   // done by then
            long more = ReadyBy.snap(now, soc, per, t + step, tz), less = ReadyBy.snap(now, soc, per, t - step, tz);
            moves &= more >= t && less <= t && ReadyBy.limit(now, soc, per, more) >= v && ReadyBy.limit(now, soc, per, less) <= v && (more > t || v == 100);
        }
        check(clock, "ready by: whole steps on the clock"); check(range, "ready by: always over the level now, 50 to 100 %");
        check(time, "ready by: the limit is reached by then"); check(moves, "ready by: later is more, earlier is less, up to 100 %");
    }

    static Snapshot riding(long t, double km, double kwh, float soc) {
        Snapshot s = new Snapshot();
        s.time = t; s.carOn = true; s.odoKm = (float) (1000 + Math.floor(km * 10) / 10); s.soc = soc; s.miles = true;
        float w = (float) (kwh * 1000);
        s.driveWh = new float[] { w * 0.7f, w * 0.12f, w * 0.08f, 0, w * 0.1f };
        s.rangeKm = soc * 4;
        return s;
    }

    static void ride() {
        Ride r = new Ride();
        check(r.kw() == null && r.per100() == null, "ride: nothing before the first reading");
        // 40 km at 80 km/h: 16 kWh/100 km for the first half, 24 for the second; the car says 4 km a percent all along
        long t = at(1, 8, 0); double km = 0, kwh = 0; boolean early = false; float soc = 80, last = Float.NaN; double lowAt = 0; int flips = 0;
        for (int i = 0; i <= 360; i++) {
            Snapshot s = riding(t + i * 5000L, km, kwh, soc);
            r.update(s, soc / 100 * 77.4f);
            if (km < 24 && !Float.isNaN(r.atRate)) early = true;
            if (Float.isNaN(last) != Float.isNaN(r.atRate)) { flips++; lowAt = km; }
            last = r.atRate;
            double d = 80 / 720.0; km += d; kwh += d * (km < 20 ? 0.16 : 0.24); soc = (float) (80 - kwh / 0.774);
        }
        float[] e = r.per100(), k = r.kw();
        check(Math.abs(e[1] - 16) < 1.7 && Math.abs(e[e.length - 2] - 24) < 2.5, "ride: efficiency over the way: " + e[1] + ", " + e[e.length - 2]);
        check(k.length == 60 && Math.abs(k[5] - 80 * 0.16 * 0.9) < 1 && Math.abs(k[55] - 80 * 0.24 * 0.9) < 1, "ride: power over the time, without the losses: " + k[5] + ", " + k[55]);
        check(!early && flips == 1 && lowAt > 24 && Math.abs(last - soc / 100 * 77.4f / 0.24f) < 25 && last < 0.9f * soc * 4, "ride: the range at this rate, once it's clearly less, and it stays: from km " + lowAt + ", " + last + " of " + soc * 4);
        Ride fine = new Ride(); km = kwh = 0; soc = 80; boolean said = false;
        for (int i = 0; i <= 400; i++) { fine.update(riding(t + i * 5000L, km, kwh, soc), soc / 100 * 77.4f); said |= !Float.isNaN(fine.atRate); km += 1 / 9.0; kwh += 0.15 / 9; soc = (float) (80 - kwh / 0.774); }
        check(!said, "ride: using less than the car expects: nothing said");
        r.update(riding(t + 9000000L, 60, 0.01, 50), 38);
        check(r.kw() == null && r.per100() == null && Float.isNaN(r.atRate), "ride: the car switched on again starts a new one");
        Ride few = new Ride(); few.update(riding(t, 0, 0, 80), 60); few.update(riding(t + 100000L, 3.1, 0.6, 79), 60);
        boolean none = few.per100() == null; few.update(riding(t + 200000L, 3.3, 0.64, 79), 60);
        check(none && few.per100() != null && few.per100().length == 2, "ride: efficiency only from 2 miles");
        Ride big = new Ride();
        for (int i = 0; i < 8000; i++) big.update(riding(t + i * 5000L, i * 0.13, i * 0.025, 50), 38);
        check(big.kw().length == 60 && Math.abs(big.kw()[30] - 0.025 * 720 * 0.9) < 0.5 && Math.abs(big.per100()[20] - 0.025 / 0.13 * 100) < 1, "ride: eleven hours, still right: " + big.kw()[30] + ", " + big.per100()[20]);
        Snapshot off = riding(t + 50000000L, 2000, 300, 50); off.carOn = false; big.update(off, 38);
        check(Float.isNaN(big.atRate), "ride: nothing said with the car off");
    }

    static void glide() {
        Glide g = new Glide(2);
        g.set(new float[] { 5, -3 }, 0, false);
        check(g.get(0) == 5 && g.get(1) == -3 && !g.step(100), "glide: the first figures are there at once");
        g.set(new float[] { 45, -3 }, 1000, false);
        float was = 5; boolean on = true, past = false;
        for (long t = 1000; t <= 1700; t += 10) { boolean m = g.step(t); on &= m; on &= g.get(0) >= was; past |= g.get(0) > 45; was = g.get(0); }
        check(on && !past && was == 45 && !g.step(1710) && g.get(1) == -3, "glide: grows all the way, never past it, there in 0.7 s: " + was);
        g.set(new float[] { -45, 0 }, 2000, false); g.step(2350);
        check(Math.abs(g.get(0)) < 0.01 && g.minus(1), "glide: half way through nothing at half time: " + g.get(0));
        g.set(new float[] { -45, 0 }, 2400, false); g.step(2700);
        check(g.get(0) == -45 && g.minus(0) && !g.minus(1), "glide: the same target again doesn't start it over");
        g.set(new float[] { 10, 0 }, 3000, false); g.step(3200); float mid = g.get(0);
        g.set(new float[] { 60, 0 }, 3200, false); g.step(3200);
        check(g.get(0) == mid, "glide: a new target goes on from where it was");
        g.step(99999); check(g.get(0) == 60, "glide: a frame long after is at the end");
        g.set(new float[] { 1, 1 }, 100000, true); check(g.get(0) == 1 && !g.step(100000), "glide: at once when asked");
    }

    static void style() {
        java.util.Random q = new java.util.Random(5);
        double[] a = { 0 }, b = { 0 }, c = { 0 }, e = { 0 };
        Style slow = ride(90, 0, 1.2, 1800, 1, a, q), fast = ride(120, 0, 1.2, 1800, 1, b, q), town = ride(50, 100, 1.5, 1800, 1, c, q), hard = ride(50, 100, 3.6, 1800, 1, e, q);
        check(Math.abs(slow.km / a[0] - 1) < 0.02 && Math.abs(fast.km / b[0] - 1) < 0.02, "style: the distance agrees: " + slow.km + " of " + a[0]);
        // 90 km/h: 0.45 x 25^2 = 281 N, 87 Wh/km at 90 %; 120 km/h is (4/3)^2 of it
        check(Math.abs(slow.air() - 87) < 3 && Math.abs(fast.air() / slow.air() - 16 / 9.0) < 0.05, "style: air: " + slow.air() + " and " + fast.air());
        check(slow.again() < 3 && slow.stops == 0 && slow.go == 0 && slow.brake == 0, "style: a wavering cruise isn't speeding up: " + slow.again());
        // each start from 0 to 50 km/h: 96 J/kg, 19.7 Wh
        check(town.stops >= 17 && Math.abs(town.up / (town.stops + 1) - 96.5) < 6, "style: each start is counted once: " + town.up / (town.stops + 1));
        check(town.go == 0 && town.brake == 0 && hard.go >= 17 && hard.brake >= 17 && hard.go <= 19, "style: hard starts and braking: " + hard.go + ", " + hard.brake);
        check(Math.abs(town.town + town.road - town.km) < 0.01 && town.town > 0.2 * town.km && fast.km - fast.town - fast.road > 0.95 * fast.km, "style: roads by speed");
        // readings missing: nothing made up for them
        Style g = new Style(); g.add(0, 100); g.add(1000, 100); g.add(60000, 20); g.add(61000, 20); g.add(62000, -1); g.add(63000, 90); g.add(64000, 90);
        check(Math.abs(g.km - (100 + 20 + 90) / 3600.0) < 0.001 && g.brake == 0 && g.go == 0 && g.up == 0, "style: gaps");
        g.add(63500, 90); check(g.moving >= 0 && Math.abs(g.moving - 3) < 0.01, "style: a clock going back");
        // against the usual
        List<Drives.Drive> l = new ArrayList<Drives.Drive>();
        for (int i = 0; i < 4; i++) { double[] k = { 0 }; Style s = ride(90, 600, 1.2, 1200, 1, k, q); l.add(styled(s, k[0], 150, 15)); }
        double[] k = { 0 };
        Drives.Drive x = styled(ride(120, 600, 1.2, 1200, 1, k, q), k[0], 210, 15); l.add(x);
        Style.Usual u = Style.usual(null, l, x);
        int[] p = Style.parts(x, u);
        check(p[Style.SPEED] > 20 && Math.abs(p[Style.STOPS]) < 6 && p[Style.CLIMATE] == 0 && p[0] + p[1] + p[2] + p[3] + p[4] == p[5], "style: faster: " + java.util.Arrays.toString(p));
        float[] w = Style.steps(x, u);
        check(Math.abs(w[0] + w[1] + w[2] + w[3] + w[4] - w[5]) < 0.001 && Math.abs(w[1] / w[0] * 100 - p[0]) < 0.6 && w[5] == x.kwh(), "style: the steps add up: " + java.util.Arrays.toString(w));
        check(Style.verdict(p, true).matches("Your driving used about \\d+% more, mostly by going faster\\."), "style: " + Style.verdict(p, true));
        check(Style.verdict(new int[] { -7, 1, 0, 0, 0, -6 }, false).equals("Speed and stops saved about 6%, mostly by going slower.")
            && Style.verdict(new int[] { 2, 8, 0, 0, 0, 10 }, true).equals("Your driving used about 10% more, mostly by speeding up and braking more.")
            && Style.verdict(new int[] { 9, -12, 0, 0, 0, 0 }, true).endsWith("little difference this time.")
            && Style.verdict(new int[] { 5, -12, 0, 0, 0, 0 }, true).equals("Your driving saved about 7%, mostly by keeping a steadier speed."), "style: the words");
        // a car giving mph, or a drive half seen: nothing shown, and not part of the usual
        double[] m = { 0 };
        Drives.Drive mph = styled(ride(90, 600, 1.2, 1200, 0.6214, m, q), m[0], 150, 15); mph.odo1 = (float) m[0];
        check(!Style.known(mph) && Math.abs(Style.match(mph) - 0.62) < 0.02, "style: mph is seen: " + Style.match(mph));
        l.add(mph); check(Style.usual(null, l, x).n == u.n, "style: and left out of the usual");
        check(Style.usual(null, l.subList(4, 5), x) == null && !Style.known(new Drives.Drive()), "style: nothing to compare with");
        // through the log, with a restart: the sums go on, and only sums are written
        for (int cut = 0; cut < 2; cut++) {
            Mem s = new Mem(); Drives d = new Drives(s); long t = at(0, 8, 0);
            for (int i = 0; i <= 120; i++) {
                if (cut == 1 && i == 60) d = new Drives(s);
                Snapshot z = dr(t + i * 5000L, true, 1000 + i / 10f, i * 18, i * 2, i / 10, 160 - i / 20); z.regenWh = i * 5; d.update(z, "", 0.15f);
                for (int j = 0; j < 5; j++) d.speed(i * 5000L + j * 1000, 72);
            }
            for (int i = 121; i < 140; i++) { Snapshot z = dr(t + i * 5000L, false, 1012, 2160, 241, 12, 154); z.regenWh = 600; d.update(z, "", 0.15f); }
            Drives.Drive r = new Drives(s).history().get(0);
            check(r.regen == 600 && Math.abs(Style.back(r) - 600 / 2760f) < 0.001 && d.regen() == 600, "regen: 0.6 of 2.76 kWh came back (" + cut + "): " + r.regen);
            check(Style.known(r) && Math.abs(r.style.km - 12) < 0.6 && Math.abs(r.style.speed() - 72) < 0.5, "style: in the log (" + cut + "): " + r.style.km);
            check(r.csv().split(",", -1).length == 18, "style: one column of sums: " + r.csv());
        }
        // a counter that doesn't start again, one that's always 0, and a car without it; a line from before
        for (int how = 0; how < 3; how++) {
            Mem s = new Mem(); Drives d = new Drives(s); long t = at(0, 8, 0);
            for (int i = 0; i <= 60; i++) { Snapshot z = dr(t + i * 5000L, true, 1000 + i / 10f, i * 18, i * 2, i / 10, 160); z.regenWh = how == 0 ? 9000 + i * 5 : how == 1 ? 0 : Float.NaN; d.update(z, "", 0.15f); }
            check(how == 0 ? d.regen() == 300 : Float.isNaN(d.regen()), "regen: counted from the start, or not shown (" + how + "): " + d.regen());
        }
        Mem s = new Mem(); s.write(Drives.LOG, "1,2,10.0,20.0,80.0,75.0,1500,200,100,0,5.0,0.1500,Home,Work\n1,2,10.0,20.0,80.0,75.0,1500,200,100,0,5.0,0.1500,Home,Gym,300.0,0.0,x:y:z\n");
        l = new Drives(s).history();
        check(l.size() == 2 && Float.isNaN(l.get(0).regen) && !Style.known(l.get(0)) && l.get(0).to.equals("Work"), "drives: a line from before 0.2.0");
        check(l.get(1).regen == 300 && !Style.known(l.get(1)) && l.get(1).to.equals("Gym"), "drives: a broken style doesn't lose the drive");
        Snapshot z = Decoder.decode(driving().set("HEV_CANDB_GEN", 2).set("MCU_MG1GENPOWER_WH", 65535).set("MCU_MG2GENPOWER_WH", 420), 0);
        check(z.regenWh == 420 && Float.isNaN(Decoder.decode(driving().set("HEV_CANDB_GEN", 2).set("MCU_MG1GENPOWER_WH", 65535), 0).regenWh), "regen: 65535 is no reading");
    }

    /** backups: what gets in, what comes back, and what happens to a log that isn't empty */
    static void backup() {
        java.util.Random q = new java.util.Random(9);
        try {
            StringBuilder a = new StringBuilder(), dl = new StringBuilder(), tr = new StringBuilder();
            for (int i = 1; i <= 300; i++) {
                Sessions.Session s = new Sessions.Session(); s.start = i * 100000L; s.end = s.start + 50000; s.kind = "ac"; s.soc0 = 40; s.soc1 = 80; s.kwh = 30; s.cost = 4; s.where = "Home";
                a.append(s.csv()).append('\n');
                Drives.Drive d = new Drives.Drive(); d.start = i * 100000L + 60000; d.end = d.start + 30000; d.odo0 = i * 10; d.odo1 = i * 10 + 9; d.from = "Home"; d.wh = new float[] { 1500, 200, 100, 0, 0 }; d.regen = 300;
                dl.append(d.csv()).append('\n');
                tr.append(new Habits.Event(i * 100000L, i % 2 == 0, "Home", 50).line()).append('\n');
            }
            Backup b = new Backup(); b.made = 1796000000000L; b.version = "0.2.0";
            b.files.put(Sessions.LOG, a.toString()); b.files.put(Drives.LOG, dl.toString()); b.files.put(Habits.LOG, tr.toString()); b.files.put("samples-100000.csv", "1,40.0,7.0\n");
            ChargePlan home = new ChargePlan(); home.name = "Home | caf\u00e9"; home.name = home.name.replace("|", ""); home.lat = 41.5; home.lon = -72.25; home.radius = 150; home.rate = 0.142f; home.acLimit = 80;
            b.set("plans", "place0", home.encode()); b.set("plans", "placeCount", 1); b.set("settings", "homeRate", 0.142f); b.set("settings", "smartOn", true); b.set("settings", "mqttUser", "a\\n|b\nc");
            String[] never = { "pin", "cloudToken", "cloudUrl", "mqttPass", "smartPrev", "smartPlace", "starPrev", "precondOwned", "fenceAt", "allowChanges", "fullCharge", "odoKm", "remoteStop" };
            for (String k : never) b.set("settings", k, "secret");
            b.set("other", "homeRate", 1f); b.set("plans", "../x", "y");
            check(b.settings.get("settings").size() == 3 && b.settings.get("plans").size() == 2 && b.settings.size() == 2, "backup: only settings on the list, never a password, PIN or link: " + b.settings.get("settings").keySet());
            b.set("settings", "openAtHome", true);
            byte[] z = b.zip();
            check(!new String(z, "ISO-8859-1").contains("secret"), "backup: nor in the file");
            Backup r = Backup.read(z);
            check(Boolean.TRUE.equals(r.settings.get("settings").get("openAtHome")), "backup: parking launch preference");
            check(r.sum() == b.sum() && r.made == b.made && r.version.equals("0.2.0") && r.count(Sessions.LOG) == 300 && r.count(Drives.LOG) == 300 && r.places() == 1 && r.settings.equals(b.settings), "backup: all of it comes back");
            // an empty car, then the same again, then one that has some of it and some of its own
            Mem m = new Mem(); Drives d = new Drives(m);
            int[] n = r.restore(m, d);
            check(n[0] == 300 && n[1] == 300 && m.read(Sessions.LOG).equals(a.toString()) && m.read(Drives.LOG).equals(dl.toString()) && m.read(Habits.LOG).equals(tr.toString())
                && d.history().size() == 300 && m.read("samples-100000.csv") != null, "backup: onto an empty car: " + n[0] + ", " + n[1]);
            n = r.restore(m, d); check(n[0] == 0 && n[1] == 0 && d.history().size() == 300, "backup: again: nothing twice");
            for (int go = 0; go < 200; go++) {
                StringBuilder mine = new StringBuilder(); java.util.Set<String> own = new java.util.LinkedHashSet<String>();
                for (String l : a.toString().split("\n")) if (q.nextInt(3) == 0) own.add(q.nextInt(4) == 0 ? l.replace(",4.00,", ",9.99,") : l);
                own.add("90000000," + (90000000 + go) + ",dc,10.0,80.0,50.00,20.00,,0,,");
                for (String l : own) mine.append(l).append('\n');
                String all = Backup.merge(Sessions.LOG, mine.toString(), a.toString());
                java.util.Set<String> starts = new java.util.HashSet<String>(); long was = 0; boolean sorted = true; int lines = 0;
                for (String l : all.split("\n")) { long t = Long.parseLong(l.split(",")[0]); sorted &= t >= was; was = t; starts.add(l.split(",")[0]); lines++; }
                check1(sorted && lines == 301 && starts.size() == 301 && Arrays.asList(all.split("\n")).containsAll(own), "backup: merged, the car's own lines kept as they are, " + lines);
            }
            check(true, "backup: 200 half-filled logs");
            String over = "150000,400000,ac,1.0,2.0,3.00,4.00,,0,,\n";   // one charge across two of the backup's
            check(Backup.merge(Sessions.LOG, over, a.toString()).split("\n").length == 1 + 300 - 2, "backup: charges at the same time as the car's own are left out");
            check(Backup.merge(Drives.LOG, null, "junk\n\n5,x\n" + dl).equals(dl.toString()) && Backup.merge(Drives.LOG, "a", null).equals("a"), "backup: broken lines don't come in");
            // spots: off for the server, and taken from the car's own places on the way back
            Backup sv = Backup.read(z).withoutSpots();
            check(!new String(sv.settings.toString()).contains("41.5") && ChargePlan.decode((String) sv.settings.get("plans").get("place0")).rate == 0.142f, "backup: no positions for a server");
            sv.spotsFrom(new ChargePlan[] { home });
            check(ChargePlan.decode((String) sv.settings.get("plans").get("place0")).lat == 41.5, "backup: a place keeps the spot it has on the car");
            // damaged, cut short, someone else's, or with names that lead elsewhere
            int threw = 0;
            for (int i = 0; i < 300; i++) {
                byte[] bad = z.clone(); int at = q.nextInt(bad.length); bad[at] ^= 1 << q.nextInt(8);
                if (i % 3 == 0) bad = Arrays.copyOf(z, q.nextInt(z.length));
                try { Backup x = Backup.read(bad); for (String f : x.files.keySet()) check1(!f.contains("/") && !f.contains(".."), "backup: a name from outside"); } catch (java.io.IOException e) { threw++; }
            }
            check(threw > 200, "backup: damaged ones are refused, and nothing else is thrown: " + threw + " of 300");
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); java.util.zip.ZipOutputStream y = new java.util.zip.ZipOutputStream(o);
            for (String nm : new String[] { "info.txt", "../shared_prefs/settings.xml", "open.csv", "samples-1.csv/../x", "samples-2.csv" }) { y.putNextEntry(new java.util.zip.ZipEntry(nm)); y.write((nm.equals("info.txt") ? "kilowatch-backup 1\nmade 5\n" : "x").getBytes()); y.closeEntry(); }
            y.close();
            check(Backup.read(o.toByteArray()).files.keySet().toString().equals("[samples-2.csv]"), "backup: only our own file names");
        } catch (java.io.IOException e) { check(false, "backup: " + e); }

        // the status for the phone page, the server and Home Assistant
        Snapshot s = Decoder.decode(driving(), 1);
        StatusJson.Extra x = new StatusJson.Extra();
        Drives.Drive d = new Drives.Drive(); d.start = 1000; d.end = 1801000; d.odo1 = 16.09344f; d.wh = new float[] { 3000, 700, 300, 0, 0 }; d.regen = 640; d.rate = 0.15f; d.from = "Home"; d.to = "A \"b\"";
        x.drive = d; x.driveUsual = -12; x.driveStyle = -7; x.monthCost = 12.34f; x.health = 97; x.smart = "planned"; x.smartReady = 5000; x.nextTo = "Work"; x.nextNeed = 13; x.monthKm = 160.9344f; x.monthDriveKwh = 30;
        String j = StatusJson.of(s, null, null, x);
        for (String w : new String[] { "\"last_drive_distance\":10.0", "\"last_drive_kwh\":4.0", "\"last_drive_efficiency\":2.5", "\"last_drive_vs_usual\":-12.0", "\"last_drive_driving\":-7.0", "\"last_drive_recovered_kwh\":0.64", "\"last_drive_cost\":0.60",
            "\"last_drive_minutes\":30", "\"last_drive_to\":\"A \\\"b\\\"\"", "\"month_cost\":12.34", "\"battery_health\":97", "\"smart_ready\":5000", "\"next_trip_battery\":13", "\"month_drive_distance\":100.0" })
            check(j.contains(w), "status: " + w + (j.contains(w) ? "" : " in " + j));
        check(!StatusJson.of(s, null, null, new StatusJson.Extra()).contains("last_drive"), "status: no drives, nothing about them");
        for (String[] e : Mqtt.SENSORS) check1(j.contains("\"" + e[0] + "\":") || Arrays.asList("place", "precondition", "smart_start", "charge_port").contains(e[0]), "mqtt: a sensor nothing fills: " + e[0]);
        String ts = null, ds = null;
        for (String[] e : Mqtt.SENSORS) { if (e[0].equals("last_drive_end")) ts = Mqtt.discovery("k", e, "mi"); if (e[0].equals("last_drive_distance")) ds = Mqtt.discovery("k", e, "mi"); }
        check(ts.contains("as_datetime(value_json.get('last_drive_end') / 1000) if value_json.get('last_drive_end') else None") && ds.contains("\"unit_of_measurement\":\"mi\""), "mqtt: times and distances");
        check(StatusJson.drive(d, 22, Integer.MIN_VALUE).contains("\"vs_usual\":22.0") && StatusJson.drive(d, 22, Integer.MIN_VALUE).contains("\"recovered_kwh\":0.64"), "server: a drive: " + StatusJson.drive(d, 22, Integer.MIN_VALUE));
    }

    /** drives from their start until the car is off; the head unit may restart or lose power at any reading */
    static void drives() {
        long t = at(0, 8, 0);
        for (int cut = 0; cut < 5; cut++) {   // 0 none; 1 a restart mid-drive; 2 power lost at the end; 3 the restart takes 2 min; 4 READY flickers
            Mem m = new Mem(); Drives d = new Drives(m);
            for (int i = 0; i <= 120; i++) {
                if (cut == 1 && i == 60 || cut == 3 && i == 84) d = new Drives(m);
                if (cut == 3 && i >= 60 && i < 84) continue;
                d.update(dr(t + i * 5000L, !(cut == 4 && i == 50), 1000 + i / 10f, i * 18, i * 2, i / 10, 160 - i / 20), i < 3 ? "Home" : i > 117 ? "Work" : "", 0.15f);
            }
            if (cut == 2) d = new Drives(m);
            else for (int i = 121; i < 140; i++) d.update(dr(t + i * 5000L, false, 1012, 2160, 241, 12, 154), "Work", 0.15f);
            // the next one, an hour later: the totals start again
            for (int i = 0; i <= 60; i++) d.update(dr(t + 3600000 + i * 5000L, true, 1012 + i / 10f, i * 20, i, i / 10, 154), i < 3 ? "Work" : "", 0.15f);
            check(d.history().size() == 1 && Math.abs(d.km() - 6) < 0.01, "drives: one logged, the next under way (" + cut + ")");
            Drives.Drive x = d.history().get(0);
            check(Math.abs(x.km() - 12) < 0.01 && Math.abs(x.kwh() - 2.52 * 1.105) < 0.01 && x.guess && x.from.equals("Home") && x.to.equals("Work") && x.soc0 == 80 && x.soc1 == 77 && Math.abs(x.cost() - 0.4177) < 0.001,
                "drives: 12 km, 2.5 kWh, Home to Work (" + cut + ")");
            Drives again = new Drives(m);
            check(again.history().size() == 1 && Math.abs(again.history().get(0).kwh() - x.kwh()) < 0.002 && Math.abs(again.km() - 6) < 0.5, "drives: read back (" + cut + ")");
            if (cut == 0) {   // set off before the head unit was up: from where the last one ended
                for (int i = 0; i < 20; i++) d.update(dr(t + 4000000 + i * 5000L, false, 1018, 1200, 60, 6, 150), "", 0.15f);
                Drives e = new Drives(m);
                e.update(dr(t + 9000000, true, 1019.2f, 260, 20, 1, 149), "", 0.15f);
                check(Math.abs(e.km() - 1.2) < 0.01, "drives: the first minutes missed are counted from the odometer");
                Mem n = new Mem(); Drives f = new Drives(n);
                f.update(dr(t, true, 500, 4000, 300, 20, 149), "", 0.15f);
                check(Float.isNaN(f.km()), "drives: joined in the middle with nothing before it: not guessed");
                check(f.joined(), "drives: joined in the middle, and says so");
                f.update(dr(t + 30000, true, 500, 0, 0, 0, 149), "", 0.15f);
                check(!f.joined() && f.km() == 0, "drives: the next one is followed from its start");
                for (int i = 0; i < 40; i++) f.update(dr(t + 60000 + i * 5000L, i < 20, 500, 0, i / 5, 0, 149), "", 0.15f);
                check(f.history().isEmpty() && n.read(Drives.OPEN) == null, "drives: switched on without driving isn't a drive");
                n.write(Drives.LOG, "garbage\n1,2,3\n" + m.read(Drives.LOG));
                check(new Drives(n).history().size() == 2, "drives: broken lines are left out");
            }
        }
        // on again within a minute: the car's totals start again, so it's a new drive
        Mem m = new Mem(); Drives d = new Drives(m);
        for (int i = 0; i <= 60; i++) d.update(dr(t + i * 5000L, true, 1000 + i / 10f, i * 18, i * 2, i / 10, 160), "", Float.NaN);
        d.update(dr(t + 305000, false, 1006, 1080, 120, 6, 157), "Shop", Float.NaN);
        for (int i = 0; i <= 60; i++) d.update(dr(t + 330000 + i * 5000L, true, 1006 + i / 10f, i * 18, i * 2, i / 10, 157), i < 2 ? "Shop" : "", Float.NaN);
        d.update(dr(t + 900000, false, 1012, 1080, 120, 6, 154), "", Float.NaN);
        check(d.history().size() == 2 && d.history().get(0).to.equals("Shop") && d.history().get(1).from.equals("Shop") && Float.isNaN(d.history().get(0).cost()), "drives: a short stop makes two");
        // a long one: the car keeps a motor's Wh in sixteen bits with a sign, so past 32767 it reads as minus
        for (int cut = 0; cut < 2; cut++) {
            m = new Mem(); d = new Drives(m);
            Snapshot e = null;
            for (int i = 0; i <= 1000; i++) {
                if (cut == 1 && i == 900) d = new Drives(m);
                d.update(e = dr(t + i * 10000L, true, 1000 + i / 4f, i * 45, i * 4, i / 5, 160), "", 0.15f);
            }
            check(e.driveWh[0] == 45000, "drives: 45 kWh by the motors on the page, not -20 (" + cut + "): " + e.driveWh[0]);
            d.update(e = dr(t + 10060000L, false, 1250, 45000, 4000, 200, 40), "", 0.15f);
            check(e.driveWh[0] == 45000, "drives: and once switched off");
            for (int i = 0; i < 8; i++) d.update(dr(t + 10070000L + i * 10000, false, 1250, 45000, 4000, 200, 40), "", 0.15f);
            check(d.history().size() == 1 && Math.abs(d.history().get(0).kwh() - 51 * 1.105) < 0.1, "drives: a drive over 32.8 kWh is logged whole (" + cut + ")");
            d.update(e = dr(t + 20000000L, true, 1250, 0, 0, 0, 160), "", 0.15f);
            check(e.driveWh[0] == 0 && d.km() == 0, "drives: the next one starts from 0");
        }
        // or it stays at 32767 (#71, an Ioniq 6 stuck at 34.5 kWh after 140 km): then the motors' power is added up; 260 km at 100 km/h and 24 kW
        for (int cut = 0; cut < 3; cut++) {
            m = new Mem(); d = new Drives(m);
            Snapshot e = null; float last = 0; boolean up = true;
            for (int i = 0; i <= 1872; i++) {   // every 5 s
                if (cut == 1 && i == 1400) d = new Drives(m);   // the head unit restarts on the way
                if (cut == 2 && i > 1300 && i <= 1304) continue;   // and misses 20 s
                e = dr(t + i * 5000L, true, 1000 + i * 260 / 1872f, Math.min(32767, Math.round(i * 24000 * 5 / 3600f)), i, i / 10, 160);
                e.motorW = new float[] { 0, 24000 };
                d.update(e, "", 0.15f); up &= e.driveWh[0] >= last; last = e.driveWh[0];
            }
            check((up || cut == 1) && Math.abs(e.driveWh[0] - 62400) < 250, "drives: a motor's total that stops at 32.8 kWh is counted on (" + cut + "): " + e.driveWh[0]);
            for (int i = 0; i < 16; i++) { e = dr(t + 9365000L + i * 5000, false, 1260, 32767, 1872, 187, 40); e.motorW = new float[] { 0, 0 }; d.update(e, "", 0.15f); }
            check(d.history().size() == 1 && Math.abs(d.history().get(0).wh[0] - 62400) < 250 && Math.abs(e.driveWh[0] - 62400) < 250, "drives: and logged whole (" + cut + ")");
            e = dr(t + 20000000L, true, 1260, 0, 0, 0, 160); d.update(e, "", 0.15f);
            check(e.driveWh[0] == 0, "drives: the next one starts from 0 again (" + cut + ")");
        }
        d.update(dr(t + 20100000L, false, 1250, 0, 0, 0, 160), "", 0.15f);
        // compared with the usual
        List<Drives.Drive> l = new ArrayList<Drives.Drive>();
        for (int i = 0; i < 10; i++) { Drives.Drive x = new Drives.Drive(); x.odo0 = i * 10; x.odo1 = i * 10 + 10; x.wh = new float[] { 1500, 200, 100, 0, 0 }; l.add(x); }
        Drives.Drive x = new Drives.Drive(); x.odo1 = 10; x.wh = new float[] { 1550, 700, 100, 400, 0 }; l.add(x);
        float[] u = Drives.usual(l, x, 480);
        check(u[0] == 100 && Drives.why(x, u).equals("53% more than usual, mostly climate and battery care."), "drives: " + Drives.why(x, u));
        x.wh = new float[] { 1200, 200, 100, 0, 0 }; check(Drives.why(x, u).equals("17% less than usual, mostly driving itself."), "drives: " + Drives.why(x, u));
        x.wh = new float[] { 1500, 230, 100, 0, 0 }; check(Drives.why(x, u).equals("About your usual."), "drives: about the usual");
        check(Drives.usual(l.subList(0, 2), null, 480) == null, "drives: 20 km is too little to call usual");
        float[] town = { 310, 460, 90, 0, 0 };   // 5.3 km in town, 16.2 kWh/100 km: said 419 km of range
        check(Math.abs(Drives.climateKm(town, 5.3f, null) - 2.8f) < 0.05 && Math.abs(Drives.climateKm(town, 5.3f, new float[] { 400, 80 }) - 2.3f) < 0.01, "drives: climate used about 3 km of range");
        check(Drives.climateKm(new float[] { -900, 200, 50, 0, 0 }, 6, null) < 1.6f && Drives.climateKm(town, Float.NaN, null) < 3.6f && Drives.climateKm(null, 20, null) == 0, "drives: downhill it isn't more than it is");
    }

    /** the car's battery total, in whole kWh, against the four: what an owner's log showed (21.0 kWh out, 19.0 counted) */
    static void batteryTotal() {
        long t = at(0, 8, 0);
        for (int cut = 0; cut < 7; cut++) {   // 0 none; 1 restarts; 2 the total not given; 3 always 0; 4 stuck from another drive; 5 back to 0 on the way; 6 READY off for a reading
            Mem m = new Mem(); Drives d = new Drives(m);
            Snapshot e = null; double worst = 0, last = 0, back = 0;
            for (int i = 0; i <= 1290; i++) {   // 82 mi in 107 min: 17.7 kWh by the motors, 0.89, 0.71; 2.03 lost
                if (cut == 1 && (i == 400 || i == 1001)) d = new Drives(m);
                double f = i / 1290.0, out = 21330 * f;
                e = dr(t + i * 5000L, !(cut == 6 && i == 700), 1000 + (float) (132.6 * f), (int) (17700 * f), (int) (888 * f), (int) (71 * f), 126 - (int) (61 * f));
                int say = (int) (out / 1000) * 10;
                e.batteryWh = cut == 2 ? Float.NaN : cut == 3 ? 0 : cut == 4 ? 25000 : cut == 5 && i > 600 ? 0 : cut == 6 && i == 700 ? 0 : say * 100;
                d.update(e, "", 0.15f);
                double k = Power.total(e.driveWh);
                worst = Math.max(worst, Math.abs(k - out)); back = Math.max(back, last - k); last = k;
            }
            check(worst < (cut == 0 || cut == 1 || cut == 6 ? 40 : cut == 3 ? 130 : 60) && back < 25, "losses: the drive's energy as the battery gave it, all the way (" + cut + "): " + worst + ", " + back);
            for (int i = 1; i < 16; i++) { Snapshot o = dr(t + 6450000L + i * 5000, false, 1132.6f, 17700, 888, 71, 65); o.batteryWh = 0; d.update(o, "Home", 0.15f); }
            Drives.Drive x = d.history().get(0);
            check(Math.abs(x.kwh() - 21.33) < 0.06 && Math.abs(x.km() / 1.609344f / x.kwh() - 3.86) < 0.02, "losses: 3.9 mi/kWh, not 4.3 (" + cut + ")");
            check(x.guess == (cut == 2 || cut == 3 || cut == 4), "losses: and says when it's worked out (" + cut + ")");
            check(Math.abs(new Drives(m).history().get(0).kwh() - x.kwh()) < 0.003, "losses: read back (" + cut + ")");
        }
        // a car that loses more: its own drives say so, and the older ones without a total follow
        Mem m = new Mem();
        StringBuilder b = new StringBuilder("1,2,10.0,20.0,80.0,75.0,1500,300,200,0,-40.0,0.1500,Home,Work\n");
        for (int i = 0; i < 3; i++) b.append((i + 1) * 100000).append(",").append((i + 1) * 100000 + 9).append(",100.0,140.0,80.0,65.0,7000,700,300,0,5.0,0.1500,,,,,,1200\n");
        m.write(Drives.LOG, b.toString());
        List<Drives.Drive> l = new Drives(m).history();
        check(Math.abs(l.get(0).wh[4] - 300) < 1 && l.get(0).guess && !l.get(1).guess && l.get(1).kwh() == 9.2f, "losses: an older drive by this car's own, 15 %: " + l.get(0).wh[4]);
        check(Float.isNaN(l.get(0).outC) && l.get(1).outC == 5, "outside: -40 in an older drive is no reading");
        Trips.Next nx = new Trips.Next(); nx.need = 20;
        check(nx.back(63.5f) == 43, "before leaving: back with 43 %, as the car will show it, not 44");
        check(Float.isNaN(Decoder.decode(driving().set("ELECTRIC_DTE", 0).set("DISPLAY_SOC", 66), 0).rangeKm) && Decoder.decode(driving().set("ELECTRIC_DTE", 0).set("DISPLAY_SOC", 4), 0).rangeKm == 0, "range: 0 with a third left is no reading");
        // downhill: more came back than went out
        Drives d = new Drives(new Mem()); Snapshot e = null;
        for (int i = 0; i < 100; i++) { e = dr(t + i * 5000L, true, 1000 + i / 10f, -10 * i, i, i / 10, 126); e.batteryWh = 0; d.update(e, "", 0.15f); }
        check(e.driveWh[4] == 0 && Power.total(e.driveWh) < -700, "losses: downhill nothing is made up");
        Fake f = driving().set("DATC_OUTSIDE_TEMP", -400).set("XEV_BATPWRSUM_KWH", 210);
        check(Float.isNaN(Decoder.decode(f, 0).outsideC) && Decoder.decode(f, 0).batteryWh == 21000 && Decoder.decode(f.set("DATC_OUTSIDE_TEMP", -395), 0).outsideC == -39.5f, "outside: -40 is no reading; 210 is 21.0 kWh");
    }

    /** power now, with the car's own Electricity use screen's steps */
    static void energyNow() {
        Snapshot s = Decoder.decode(driving(), 0);
        check(s.climateW == 760 && Float.isNaN(s.driveW) && Float.isNaN(s.usingW()), "energy now: climate 38 is 760 W; without the generation the rest isn't guessed");
        Fake f = driving().set("HEV_CANDB_GEN", 2).set("MCU_MG1PWRAVNKWVAL", 65535).set("MCU_MG2PWRAVNKWVAL", 18)
            .set("PWR_OTHER_ECU", 31).set("XEV_BATHEATPWRMONCON_W", 0).set("DATC_BATTERYCOMPPWRCON_W", 0);
        s = Decoder.decode(f, 0);
        check(s.driveW == 18000 && s.electronicsW == 310 && s.batteryCareW() == 0 && Math.abs(s.usingW() - 19070) < 1, "energy now: one motor, 18 + 0.76 + 0.31 kW");
        s = Decoder.decode(f.set("MCU_MG1PWRAVNKWVAL", 1024 - 12).set("MCU_MG2PWRAVNKWVAL", 1024 - 30), 0);
        check(s.driveW == -42000 && s.usingW() < 0, "energy now: regen on both motors is minus");
        s = Decoder.decode(f.set("XEV_BATHEATPWRMONCON_W", 42).set("DATC_BATTERYCOMPPWRCON_W", 10), 0);
        check(s.heaterW == 4200 && s.coolW == 200 && s.batteryCareW() == 4400, "energy now: battery heating and cooling are battery care");
        s = Decoder.decode(f.set("MCU_MG1PWRAVNKWVAL", 65535).set("MCU_MG2PWRAVNKWVAL", 65535), 0);
        check(Float.isNaN(s.driveW) && Float.isNaN(s.usingW()), "energy now: no motor reading, no total");
        s = Decoder.decode(driving().set("DATC_CLMTPWRCNSMPTN_W", 205), 0);
        check(s.climateW == 4100, "energy now: climate over 200 (seen in a log) counts");
        // the Energy page: ten minutes in 5 s steps, this drive's totals and distance
        Power pw = new Power();
        long t0 = at(0, 9, 0);
        Fake d = driving().set("HEV_CANDB_GEN", 2).set("MCU_MG1PWRAVNKWVAL", 0).set("PWR_OTHER_ECU", 30).set("XEV_BATHEATPWRMONCON_W", 0).set("DATC_BATTERYCOMPPWRCON_W", 0)
            .set("MCU_MG1MOTPOWER_WH", 65535).set("XEV_BATHEATPWRSUM_WH", 1).set("DATC_BATTERYPOWSUM_WH", 20);
        for (int i = 0; i <= 300; i++) {
            if (i >= 200 && i < 220) continue;   // 100 s with nothing read
            if (i == 290) continue;              // one reading missed
            pw.add(Decoder.decode(d.set("MCU_MG2PWRAVNKWVAL", i % 50 == 0 ? 1024 - 40 : 20).set("MCU_MG2MOTPOWER_WH", i * 20).set("DATC_CLMTPWRSUM_W", i).set("LDC_LOADPWRSUMVAL", i / 10)
                .set("ODOMETER", 100000 + i), t0 + i * 5000L));
        }
        float[][] v = pw.series(t0 + 300 * 5000L);
        check(v.length == 132 && v[12] != null && v[12][0] == 20000 && v[131][0] == -40000, "energy page: ten minutes, the last is now");
        check(v[31] != null && v[37] == null && v[51][0] == 20000 && v[121] != null, "energy page: a long gap stays empty, one missed reading doesn't");
        check(Power.top(0, 4.3f, 0.5f) == 4.5f && Power.top(4.5f, 4.45f, 0.5f) == 4.5f && Power.top(4.5f, 4.1f, 0.5f) == 4.5f && Power.top(4.5f, 3.9f, 0.5f) == 4.5f
            && Power.top(4.5f, 3.4f, 0.5f) == 3.5f && Power.top(4.5f, 4.6f, 0.5f) == 5, "energy page: the efficiency chart's top stays put for small changes");
        check(Power.scale(21, 39)[0] == 50 && Power.scale(21, 39)[1] == -50 && Power.scale(0, 0)[0] == 2 && Power.scale(0, 0)[1] == 0, "energy page: the chart's scale");
        {   // the chart's past stays as it was: only the point under way changes, and it all slides left
            Power q = new Power();
            java.util.Map<Long, Float> seen = new java.util.HashMap<Long, Float>();
            int bad = 0, flips = 0, last = -1; float gone = 0;
            java.util.Random rnd = new java.util.Random(3);
            for (int i = 0; i < 1500; i++) {   // a reading a second, kicks of a few seconds like creeping about in a car park
                long now = t0 + i * 1000L;
                q.add(Decoder.decode(d.set("MCU_MG2PWRAVNKWVAL", rnd.nextInt(6) == 0 ? rnd.nextInt(40) : rnd.nextInt(9) == 0 ? 1024 - 9 : 0), now));
                java.util.List<float[]> o = q.points(now);
                float up = 0;
                for (int k = 0; k < o.size(); k++) {
                    float[] a = o.get(k); up = Math.max(up, a[5]);
                    if (k == o.size() - 1) { if (a[0] != 0) bad++; continue; }
                    long at = now - (long) a[0];
                    Float was = seen.put(at, a[5]);
                    if (at % Power.POINT_MS != 0 || was != null && was != a[5]) bad++;
                }
                if (i > 700 && (o.get(0)[0] < Power.WINDOW_MS || o.get(0)[0] > Power.WINDOW_MS + Power.POINT_MS)) bad++;
                int top = q.steady(up, 0, now)[0];
                if (top < up) bad++;
                if (last >= 0 && top != last) flips++;
                last = top;
            }
            check(bad == 0, "energy page: past points never change, they only slide (" + bad + ")");
            check(flips < 20, "energy page: the chart's scale holds still (" + flips + " changes in 25 minutes)");
        }
        s = Decoder.decode(d, t0);
        check(s.driveWh[0] == 6000 && s.driveWh[1] == 300 && s.driveWh[2] == 300 && s.driveWh[3] == 120 && Power.total(s.driveWh) == 6720, "energy page: this drive's totals");
        check(Decoder.decode(d.set("MCU_MG2MOTPOWER_WH", 65536 - 250), t0).driveWh[0] == -250, "energy page: a downhill drive can give back more than it used");
        check(pw.series(t0 + 86400000L)[131] == null, "energy page: yesterday's readings are gone");
        s = Decoder.decode(f.set("MCU_MG1PWRAVNKWVAL", 2).set("PWR_OTHER_ECU", 65535).set("XEV_BATHEATPWRMONCON_W", 255), 0);
        check(Float.isNaN(s.electronicsW) && Float.isNaN(s.heaterW), "energy now: no-value codes stay unknown");
    }

    /** a drive home with no GPS: not still at Work, and the charge gets its place and price once known (2026-12-24) */
    static void lostPlace() {
        ChargePlan home = new ChargePlan(); home.name = "Home"; home.lat = 40.7128; home.lon = -74.0060; home.radius = 150;
        ChargePlan work = new ChargePlan(); work.name = "Work"; work.lat = 40.80; work.lon = -74.10; work.radius = 150;
        ChargePlan[] pl = { home, work, new ChargePlan() };
        Geofence g = new Geofence();
        g.odometer(1000, pl); check(g.update(40.80, -74.10, 10, false, pl) == 1 && g.atKm == 1000, "lost place: at Work");
        g.odometer(1000.4f, pl); g.update(Double.NaN, Double.NaN, 50, false, pl); check(g.at == 1, "lost place: moved within the car park, no GPS: still Work");
        g.odometer(1000.6f, pl); check(g.at == -1, "lost place: driven off with no GPS: not at Work any more");
        check(g.update(40.80, -74.10, 10, false, pl) == -1 && g.at == -1, "lost place: the old position, still there for two minutes, doesn't put it back at Work and send its settings");
        g.odometer(1018, pl); check(g.update(Double.NaN, Double.NaN, 50, true, pl) == -1, "lost place: plugged in with no position: nothing sent");
        check(g.update(40.7128, -74.0060, 10, true, pl) == 0 && g.at == 0, "lost place: found at Home: its settings go out then");
        Geofence r = new Geofence(1, false); r.atKm = 1000;   // the head unit restarted on the way
        r.odometer(1018, pl); check(r.at == -1, "lost place: also across a restart");
        r = new Geofence(1, false); r.odometer(1018, pl); check(r.at == 1 && r.atKm == 1018, "lost place: a place kept by an older version counts from here");
        r = new Geofence(1, false); r.atKm = 1000; r.odometer(Float.NaN, pl); check(r.at == 1, "lost place: no odometer, no change");
        for (int k = 0; k < 2; k++) {
            TimeOfUse solar = new TimeOfUse(); solar.on = k == 1; solar.start = 9 * 60; solar.end = 17 * 60; solar.rate = 0;
            Mem m = new Mem(); Sessions s = new Sessions(m); s.homeRate = 0.17f; long t = at(0, 16, 0);
            for (int i = 0; i <= 12; i++) s.update(Decoder.decode(charging(48 + i), t + i * 10 * 60000L));
            check(s.current().where.isEmpty() && s.current().cost > 0.9f, "lost place: charging, place not known");
            s.where = "Home"; s.whereRate = 0.3f; s.whereTou = solar;
            s.update(Decoder.decode(charging(60), t + 121 * 60000L));
            Sessions.Session o = s.current();
            float base = o.cost * o.kwh / o.wallKwh, all = o.kwh * 0.3f;
            check(o.where.equals("Home") && Math.abs(base - (k == 0 ? all : all / 2)) < 0.05 && m.read(Sessions.OPEN).contains("Home"), "lost place: then Home, priced as Home from the start" + (k == 1 ? ", by its hours" : ""));
            s.where = ""; s.whereRate = Float.NaN; s.whereTou = null;
            for (int i = 0; i <= 12; i++) s.update(Decoder.decode(charging(60 + i), t + (122 + i * 10) * 60000L));
            check(s.current() == o && o.where.equals("Home") && Math.abs(o.cost * o.kwh / o.wallKwh - (k == 0 ? o.kwh * 0.3f : all / 2 + (o.kwh - o.kwh / 2) * 0.3f)) < 0.05, "lost place: and stays Home if the position goes again");
        }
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
        check(r != null && r.soc0 == 50f && r.soc1 >= 59.5f && m.read(Sessions.LOG) == null && m.read(Sessions.OPEN) != null,
            "recover: found on the next start, its file kept until the first reading");
        t2 = new Sessions(m); t2.recover();   // off again before one
        r = t2.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 120), 50 * min));
        check(r != null && r.soc0 == 50f && r.end == 40 * min && t2.history().size() == 1 && m.read(Sessions.OPEN) == null, "recover: unplugged since: logged as it was");
        check(new Sessions(m).recover() == null && t2.history().size() == 1, "recover: only once");
        // the head unit restarts mid-charge at Work, twice: 24 to 41 to 60 % is one charge (2026-12-24)
        for (int gap : new int[] { 1, 90 }) {
            Mem w = new Mem(); Sessions x = new Sessions(w);
            x.where = "Work"; x.whereRate = 0.1f;
            for (int i = 0; i <= 34; i++) x.update(Decoder.decode(charging(48 + i), i * 5 * min));
            float was = x.current().kwh, cost = x.current().cost;
            x = new Sessions(w); x.recover();
            x.update(Decoder.decode(charging(82), (170 + gap) * min));
            check(x.current() != null && x.current().soc0 == 24f && Math.abs(x.current().kwh - was) < 0.01 && was > 12 && Math.abs(x.current().cost - cost) < 0.02
                && x.history().isEmpty(), "recover: still charging after " + gap + " min: goes on with " + x.current().kwh + " kWh, not 0");
            check(Float.isNaN(x.current().range0), "recover: and no range added from a wrong start");
            check("Work".equals(x.current().where) && x.current().rate == 0.1f, "recover: at the same place and rate, before the position is known");
            x = new Sessions(w); x.recover();
            for (int i = 0; i <= 38; i++) x.update(Decoder.decode(charging(82 + i), (270 + i * 5) * min));
            x.update(Decoder.decode(plugged(120).set("DISPLAY_SOC", 120), 465 * min));
            x.update(Decoder.decode(parked(120), 466 * min));
            check(x.history().size() == 1 && x.history().get(0).soc0 == 24f && x.history().get(0).soc1 == 60f && x.samples(x.history().get(0)).size() > 60, "recover: one session of all of it, its graph too");
        }
        // charged on while the head unit was off: in it; driven, a lower level or the other kind of charger: not
        Mem[] ms = new Mem[4];
        for (int k = 0; k < 4; k++) { ms[k] = new Mem(); Sessions x = new Sessions(ms[k]); for (int i = 0; i <= 20; i++) x.update(Decoder.decode(charging(100 + i), i * 5 * min)); }
        Sessions x = new Sessions(ms[0]); x.recover(); for (int i = 0; i < 3; i++) x.update(Decoder.decode(plugged(160), 400 * min + i * 5000)); x.update(Decoder.decode(parked(160), 401 * min));
        check(x.history().size() == 1 && x.history().get(0).soc0 == 50f && x.history().get(0).soc1 == 80f, "recover: finished while off, still plugged in: one session");
        x = new Sessions(ms[1]); x.recover(); x.update(Decoder.decode(charging(118).set("ODOMETER", 100100), 400 * min));
        check(x.history().size() == 1 && x.current() != null && x.current().soc0 == 59f, "recover: driven since: another charge");
        x = new Sessions(ms[2]); x.recover(); x.update(Decoder.decode(charging(114), 400 * min));
        check(x.history().size() == 1 && x.current() != null && x.current().soc0 == 57f, "recover: a lower level: another charge");
        x = new Sessions(ms[3]); x.recover(); x.update(Decoder.decode(charging(121).set("FAST_CHARGING", 1).set("OBC_ACPWRDIS", 0), 400 * min));
        check(x.history().size() == 1 && x.history().get(0).kind.equals("ac") && (x.current() == null || !x.current().kind.equals("ac")), "recover: now fast charging: another charge");
        // off from 9 PM to 7 AM with a cheap rate from 11 PM: priced over the night, not at 7 AM's rate
        TimeOfUse night = new TimeOfUse(); night.on = true; night.start = 23 * 60; night.end = 6 * 60; night.rate = 0.05f;
        Mem n = new Mem(); x = new Sessions(n); x.where = "Home"; x.whereRate = 0.2f; x.whereTou = night;
        for (int i = 0; i <= 12; i++) x.update(Decoder.decode(charging(60 + i / 2), at(0, 20, 0) + i * 5 * min));
        float before = x.current().cost * x.current().kwh / x.current().wallKwh;
        x = new Sessions(n); x.recover(); x.resumeHours(night);
        x.update(Decoder.decode(charging(146), at(1, 7, 0))); x.update(Decoder.decode(charging(146), at(1, 7, 0) + 5000));
        Sessions.Session o = x.current();
        float now = o == null ? 0 : o.cost * o.kwh / o.wallKwh;
        check(o != null && o.soc0 == 30f && Math.abs(now - before - 0.4f * 77.4f * (0.7f * 0.05f + 0.3f * 0.2f)) < 0.05 && o.touKwh > 20, "recover: a night off is priced by its hours (" + (now - before) + ")");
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
        check(e != null && Math.abs(e.touKwh - half) < 0.6f && Math.abs(e.cost - (e.kwh - e.touKwh) * 0.14f * e.wallKwh / e.kwh) < 0.001f && e.cost > 0,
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
        check(away != null && away.estimated && Math.abs(away.touKwh - away.kwh / 2) < 0.2 && Math.abs(away.cost - away.wallKwh / 2 * 0.14f) < 0.03,
            "time of use: charged while off, split by the time in the free hours");
    }

    /** several windows (#54): a usual rate and four others */
    static void moreHours() {
        TimeOfUse t = new TimeOfUse(); t.on = true; t.start = 0; t.end = 6 * 60; t.rate = 0.05f;
        TimeOfUse b = t.add(); b.start = 9 * 60; b.end = 15 * 60; b.rate = 0;
        b = t.add(); b.start = 16 * 60; b.end = 21 * 60; b.rate = 0.45f; b.days = new boolean[] { true, true, true, true, true, false, false };
        b = t.add(); b.start = 21 * 60; b.end = 23 * 60; b.rate = 0.25f;
        check(t.rateAt(at(0, 3, 0), 0.2f) == 0.05f && t.rateAt(at(0, 10, 0), 0.2f) == 0 && t.rateAt(at(0, 17, 0), 0.2f) == 0.45f
            && t.rateAt(at(5, 17, 0), 0.2f) == 0.2f && t.rateAt(at(0, 22, 0), 0.2f) == 0.25f && t.rateAt(at(0, 7, 0), 0.2f) == 0.2f, "more hours: each its own rate and days");
        ChargePlan h = new ChargePlan(); h.name = "Home"; h.rate = 0.2f; h.tou = t;
        ChargePlan r = ChargePlan.decode(h.encode());
        check(r != null && r.tou.more.size() == 3 && r.encode().equals(h.encode()) && r.copy().encode().equals(h.encode()), "more hours: saved, read back and copied");
        TimeOfUse c = t.copy(); c.more.get(0).rate = 9;
        check(t.more.get(0).rate == 0, "more hours: a copy's changes stay its own");
        check(TimeOfUse.decode("1,0,360,127,0.05;x,y;1,540,900,127,0.0").more.size() == 1, "more hours: a damaged one is left out");
        TimeOfUse cheap = t.cheaper(0.2f);
        check(cheap.inside(at(0, 3, 0)) && cheap.inside(at(0, 10, 0)) && !cheap.inside(at(0, 17, 0)) && !cheap.inside(at(0, 22, 0)) && t.more.get(1).copy().cheaper(0.2f) == null,
            "more hours: only the cheaper ones count for the monthly full charge");
        while (t.add() != null) { }
        check(t.windows().size() == TimeOfUse.MAX, "more hours: up to " + TimeOfUse.MAX);
        t.remove(5); t.remove(4); t.remove(0);
        check(t.on && t.windows().size() == 3 && t.rate == 0 && t.start == 9 * 60, "more hours: removing the first moves the next up");
        t.remove(2); t.remove(1); t.remove(0);
        check(t.windows().size() == 1, "more hours: the last one stays");
        // live, Monday 2 PM to 6 PM at an even speed: free 2-3, usual 3-4, 45 cents 4-6
        Sessions s = new Sessions(new Mem());
        s.where = "Home"; s.whereRate = 0.2f; s.whereTou = h.copy().tou = ChargePlan.decode(r.encode()).tou;
        for (int i = 0; i <= 240; i++) s.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i / 4), at(0, 14, 0) + i * 60000L));
        Sessions.Session e = s.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 160), at(0, 18, 1)));
        check(e != null && Math.abs(e.cost / e.wallKwh - (0.2f + 0.45f * 2) / 4) < 0.01 && Math.abs(e.freeKwh / e.kwh - 0.25f) < 0.02 && e.touMixed
            && Math.abs(e.touRate - 0.3f) < 0.02, "more hours: a charge across three rates");
        Sessions.Session p = Sessions.Session.parse(e.csv());
        check(p != null && p.touMixed && Math.abs(p.freeKwh - e.freeKwh) < 0.01 && p.csv().equals(e.csv()), "more hours: saved with the session");
        check(Math.abs(s.month(at(0, 19, 0))[2] - e.freeKwh) < 0.01, "more hours: only the free part counts as free");
        float[] w = r.tou.shares(at(0, 14, 0), at(0, 18, 0));
        check(Math.abs(w[0] - 0.75f) < 0.01 && Math.abs(w[1] - 0.3f) < 0.01 && Math.abs(w[2] - 0.25f) < 0.01, "more hours: the same split for a charge while off");
        check(TimeOfUse.typedRate("14") == 0.14f && TimeOfUse.typedRate("0,145") == 0.145f && TimeOfUse.typedRate("0.14") == 0.14f && TimeOfUse.typedRate("0") == 0
            && TimeOfUse.typedRate("14.5") == 0.145f && Float.isNaN(TimeOfUse.typedRate("")) && Float.isNaN(TimeOfUse.typedRate("-1")) && Float.isNaN(TimeOfUse.typedRate("NaN")) && Float.isNaN(TimeOfUse.typedRate("900")),
            "rates: typed as dollars or cents");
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
        check(l.is(1, 50f, 56f) && l.h().get(0).kind.equals("ac") && Math.abs(l.h().get(0).cost - l.h().get(0).wallKwh * 0.17f) < 0.05,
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

    private static float tOdo, tSoc;
    private static Drives.Drive go(List<Drives.Drive> l, long at, String from, String to, float km, float whKm, float climate, float soc) {
        Drives.Drive d = new Drives.Drive();
        d.start = at; d.end = at + (long) (km * 90000); d.from = from; d.to = to; d.odo0 = tOdo; d.odo1 = tOdo += km;
        d.wh = new float[] { km * whKm, climate, km * 8, 0, 0 }; d.soc0 = tSoc; d.soc1 = tSoc -= soc; d.outC = 5; d.rate = 0.15f;
        l.add(d);
        return d;
    }

    /** regular trips, and what the usual outing from a place takes */
    static void trips() {
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        List<Drives.Drive> l = new ArrayList<Drives.Drive>();
        tOdo = 1000;
        // four weeks: Mon-Fri to work and back, a shop on the way home on Fridays, Saturdays to Mom's; charged at home every night
        for (int w = 0; w < 4; w++) for (int day = 0; day < 7; day++) {
            tSoc = 80;
            if (day < 5) {
                go(l, at(w * 7 + day, 8, 0), "Home", "Work", 21 + day * 0.1f, 160, 300, 6);
                tSoc -= 1;   // parked
                if (day == 4) { go(l, at(w * 7 + day, 17, 0), "Work", "", 15, 160, 300, 5); go(l, at(w * 7 + day, 18, 0), "", "Home", 12, 160, 200, 4); }
                else go(l, at(w * 7 + day, 17, 0), "Work", "Home", 21, 170, 300, 7);
            } else if (day == 5) { go(l, at(w * 7 + day, 10, 0), "Home", "Mom's", 60, 180, 500, 18); go(l, at(w * 7 + day, 16, 0), "Mom's", "Home", 60, 180, 500, 19); }
        }
        boolean monday = new java.util.GregorianCalendar() {{ setTimeInMillis(at(0, 12, 0)); }}.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.MONDAY;
        check(monday, "trips: the test's day 0 is a Monday");
        List<Trips.Route> r = Trips.routes(l, at(28, 7, 0));
        check(r.size() == 4 && r.get(0).from.equals("Home") && r.get(0).to.equals("Work") && r.get(0).runs.size() == 20, "trips: four regular ones, work first: " + r.size());
        check(Math.abs(r.get(0).km - 21.2f) < 0.01 && Math.abs(r.get(0).kwh() - (21.2 * 168 + 300) / 1000) < 0.02, "trips: usual distance and energy " + r.get(0).km + " " + r.get(0).kwh());
        // one with the heating on, and one the long way round
        Drives.Drive cold = go(l, at(28, 8, 0), "Home", "Work", 21.2f, 160, 1500, 9);
        Drives.Drive far = go(l, at(29, 8, 0), "Home", "Work", 35, 160, 300, 10);
        r = Trips.routes(l, at(30, 7, 0));
        float[] u = Trips.usual(Trips.of(r, cold), cold);
        check(u != null && Trips.more(u, cold) == 31, "trips: a cold one against the others: " + (u == null ? "none" : Trips.more(u, cold) + "%"));
        check(Drives.why(cold, u).equals("31% more than usual, mostly climate."), "trips: and why: " + Drives.why(cold, u));
        check(Trips.of(r, far) == null && r.get(0).detours == 1 && Trips.usual(null, far) == null, "trips: a detour isn't compared, nor counted as usual");
        l.remove(far); l.remove(cold);

        Trips.Next n = Trips.next(l, "Home", at(28, 7, 0), tz);
        check(n != null && n.to.equals("Work") && n.need == 14 && n.back(63) == 49, "next: Monday morning: work and back, parked time included: " + (n == null ? "none" : n.to + " " + n.need));
        n = Trips.next(l, "Home", at(24, 20, 0), tz);
        check(n != null && n.to.equals("Work"), "next: Thursday evening: tomorrow's");
        n = Trips.next(l, "Home", at(25, 20, 0), tz);
        check(n != null && n.to.equals("Mom's") && n.need == 37, "next: Friday evening: Saturday's, " + (n == null ? "none" : n.to + " " + n.need));
        check(Trips.next(l, "Home", at(27, 9, 0), tz) == null || Trips.next(l, "Home", at(27, 9, 0), tz).to.equals("Mom's"), "next: Sunday goes with the weekend");
        check(Trips.next(l, "Work", at(28, 12, 0), tz) == null, "next: at work, charged at home in between: nothing to go by");
        check(Trips.next(l, "", at(28, 7, 0), tz) == null && Trips.next(l, "Anywhere else", at(28, 7, 0), tz) == null, "next: not at a place");
        check(Trips.next(l, "Home", at(120, 7, 0), tz) == null, "next: nothing lately, nothing said");
        check(Trips.next(l.subList(0, 4), "Home", at(3, 7, 0), tz) == null, "next: two outings are too few");
        // charged on the way, or a drive missed: not an outing to go by
        List<Drives.Drive> m = new ArrayList<Drives.Drive>();
        for (int day = 0; day < 5; day++) { tSoc = 80; go(m, at(day, 8, 0), "Home", "Work", 21, 160, 300, 6); tSoc += 20; go(m, at(day, 17, 0), "Work", "Home", 21, 160, 300, 6); }
        check(Trips.next(m, "Home", at(7, 7, 0), tz) == null, "next: charged at work each day");
        m.clear();
        for (int day = 0; day < 5; day++) { tSoc = 80; go(m, at(day, 8, 0), "Home", "Work", 21, 160, 300, 6); tOdo += 9; go(m, at(day, 17, 0), "Work", "Home", 21, 160, 300, 6); }
        check(Trips.next(m, "Home", at(7, 7, 0), tz) == null, "next: a drive missed in between");
        // nothing odd may throw or call itself regular
        m.clear();
        for (int i = 0; i < 6; i++) go(m, at(i, 8, 0), "Home", i % 2 == 0 ? "Home" : "Anywhere else", 10, 160, 0, 3);
        check(Trips.routes(m, at(7, 0, 0)).isEmpty(), "trips: round trips and nowhere in particular aren't routes");
        java.util.Random q = new java.util.Random(3);
        String[] at = { "", "Home", "Work", "Gym", "Anywhere else" };
        for (int run = 0; run < 300; run++) {
            m.clear();
            for (int i = 0; i < 60; i++) {
                if (q.nextInt(3) == 0) tSoc = 40 + q.nextInt(60);
                Drives.Drive d = go(m, at(i / 2, 8 + i % 2 * 9, 0), at[q.nextInt(5)], at[q.nextInt(5)], 0.5f + q.nextInt(40), q.nextInt(300) - 40, q.nextInt(900), q.nextInt(12));
                if (q.nextInt(9) == 0) d.soc0 = Float.NaN;
                if (q.nextInt(9) == 0) d.soc1 = Float.NaN;
                if (q.nextInt(9) == 0) d.rate = d.outC = Float.NaN;
            }
            for (Trips.Route t : Trips.routes(m, at(30, 0, 0))) {
                if (t.runs.size() < 3 || !(t.kwh() > 0) || Float.isNaN(t.km)) check(false, "trips: a route that can't be shown");
                for (Drives.Drive d : t.runs) { float[] w = Trips.usual(t, d); if (w != null) Drives.why(d, w); }
            }
            Trips.Next x = Trips.next(m, "Home", at(30, 7, 0), tz);
            if (x != null && (x.need <= 0 || x.need > 100 || x.to == null)) check(false, "next: " + x.need + "% to " + x.to);
        }
        check(true, "trips: 300 random logs");
    }

    /** what an export shows: no names of places, no addresses; and the drive log is the owner's to switch off or delete */
    static void privacy() {
        Redact r = new Redact();
        for (String x : new String[] { "Home", "Work", "Mom's house, back", "Home office", "Anywhere else" }) r.place(x);
        r.preset("Daily"); r.preset("Long stay");
        String trip = "1766600000000,plug,Gym,55.0";
        r.learn(Habits.LOG, trip);   // deleted since: only in the logs
        check(r.line(Habits.LOG, trip).equals("1766600000000,plug,Place 5,55.0"), "export: a place deleted since is hidden: " + r.line(Habits.LOG, trip));
        Drives.Drive d = new Drives.Drive(); d.from = "Mom's house, back"; d.to = "Work"; d.odo1 = 10;
        String l = r.line(Drives.LOG, d.csv());
        check(l.contains(",Place 3,Place 2,") && l.split(",", -1).length == d.csv().split(",", -1).length, "export: drives: " + l);
        Sessions.Session s = new Sessions.Session(); s.kind = "ac"; s.place = "Daily"; s.where = "Home";
        l = r.line(Sessions.LOG, s.csv());
        check(l.contains(",Daily,Place 1,") && Sessions.Session.parse(l).where.equals("Place 1"), "export: sessions still read, the place hidden: " + l);
        l = r.line("commands.log", "2026-12-24 18:00:00 geofence: Home office, sending Home; Long stay sent; cloud: linked to https://my.example.org:8443/x and 192.168.1.20:8080; Homestead");
        check(l.equals("2026-12-24 18:00:00 geofence: Place 4, sending Place 1; Preset 1 sent; cloud: linked to (address) and (address); Homestead"), "export: command log: " + l);
        Redact odd = new Redact(); odd.place("A$1 (b|c)\\E"); odd.place(""); odd.place(null);
        check(odd.line("commands.log", "at A$1 (b|c)\\E now").equals("at Place 1 now"), "export: a name full of signs");

        long t = at(0, 8, 0);
        for (int how = 0; how < 3; how++) {   // 0 off from the start; 1 switched off half way; 2 deleted half way
            Mem m = new Mem(); Drives v = new Drives(m);
            for (int i = 0; i <= 60; i++) v.update(dr(t + i * 5000L, true, 1000 + i / 10f, i * 18, i * 2, i / 10, 160), "Home", 0.15f);
            for (int i = 61; i < 75; i++) v.update(dr(t + i * 5000L, false, 1006, 1080, 120, 6, 154), "Home", 0.15f);
            check(v.history().size() == 1, "drive log: one kept");
            if (how == 0) v.keep = false;
            for (int i = 0; i <= 60; i++) {
                if (i == 30 && how == 1) v.keep = false;
                if (i == 30 && how == 2) v.forget();
                v.update(dr(t + 3600000 + i * 5000L, true, 1006 + i / 10f, i * 18, i * 2, i / 10, 160), "Home", 0.15f);
                if (i >= 30 || how == 0) check1(m.read(Drives.OPEN) == null, "drive log: nothing written while it's off (" + how + ")");
            }
            check(Math.abs(v.km() - 6) < 0.01, "drive log: the Energy page still has this drive's distance (" + how + ")");
            for (int i = 61; i < 75; i++) v.update(dr(t + 3600000 + i * 5000L, false, 1012, 1080, 120, 6, 154), "Home", 0.15f);
            check(v.history().size() == (how == 2 ? 0 : 1) && new Drives(m).history().size() == (how == 2 ? 0 : 1), "drive log: " + (how == 2 ? "deleted, with the drive under way" : "off, no new one") + " (" + how + ")");
            v.keep = true;
            for (int i = 0; i <= 60; i++) v.update(dr(t + 7200000 + i * 5000L, true, 1012 + i / 10f, i * 18, i * 2, i / 10, 160), "Home", 0.15f);
            for (int i = 61; i < 75; i++) v.update(dr(t + 7200000 + i * 5000L, false, 1018, 1080, 120, 6, 154), "Home", 0.15f);
            check(v.history().size() == (how == 2 ? 1 : 2), "drive log: on again, the next one is kept (" + how + ")");
        }
    }
    private static void check1(boolean ok, String what) { if (!ok) check(false, what); }

    /** the race: a careful driver never has to hit a cone, a bigger battery lasts longer, and every run ends */
    static void racer() {
        float[] mean = new float[2];
        int hits = 0; float longest = 0, idle = 0;
        for (int run = 0; run < 400; run++) {
            Racer g = new Racer(run % 2 == 0 ? 0 : 40, 1920 + run % 3 * 160, run);
            g.start();
            while (g.phase == Racer.RUN && g.time < 1200) {
                // the next row not yet passed: a lane without a cone, one with an electron first
                float x = Float.MAX_VALUE;
                for (Racer.Thing t : g.things) if (t.kind == Racer.CONE && t.x + 24 >= Racer.BACK) x = Math.min(x, t.x);
                int best = g.to, score = -99;
                for (int l = 0; l < Racer.LANES; l++) {
                    int k = -Math.abs(l - Math.round(g.lane));
                    for (Racer.Thing t : g.things) if (t.lane == l && Math.abs(t.x - x) < 200) k += t.kind == Racer.CONE ? -50 : 10;
                    if (k > score) { score = k; best = l; }
                }
                if (x < Float.MAX_VALUE) g.steer(best);
                g.step(0.03f);
            }
            hits += g.cones; longest = Math.max(longest, g.time); mean[run % 2] += g.time / 200;
            Racer still = new Racer(0, 1920, run); still.start();
            while (still.phase == Racer.RUN) still.step(0.03f);
            idle += still.time / 400;
        }
        System.out.println("     race: careful " + mean[0] + " s, after 40 kWh " + mean[1] + " s, longest " + longest + " s, never steering " + idle + " s, cones " + hits);
        check(hits == 0, "race: every row can be passed");
        check(mean[1] > mean[0] * 1.2f, "race: a longer charge is a longer run");
        check(longest < 600, "race: every run ends");
        check(idle < mean[0] / 2, "race: steering pays");
        check(Racer.size(Float.NaN) == 50 && Racer.size(10) == 70 && Racer.size(500) == 100, "race: the battery's size");
    }

    /** the schedule Smart charging and other apps share (core/Handover) */
    static void handover() {
        ChargePlan sent = new ChargePlan(), got = new ChargePlan();
        sent.weekday = new int[] { 260, 540 }; sent.weekend = new int[] { 260, 540 };
        got.weekday = new int[] { 260, 540 }; got.weekend = new int[] { 0, 0 };
        String same = Changes.offPeakSaid(sent, got);
        sent.weekend = new int[] { 0, 420 };
        String apart = Changes.offPeakSaid(sent, got);
        got.weekday = new int[] { 0, 360 };
        check(same.equals("Off-peak hours set") && apart.startsWith("Sent") && apart.contains("none for weekends") && Changes.offPeakSaid(sent, got).contains("the car shows weekdays 12:00 AM"),
            "off-peak read back: one window for all days (#81), one the car didn't take: " + apart);
        int[] z = new int[12], zd = new int[28], e = { 23, 0, 7, 0, 0, 0, 0, 0, 0, 0, 0, 0 };
        check(Handover.unread(z, zd, false, 1000) && Handover.unread(z, zd, false, 900000), "zeros with the car off: never a schedule");
        check(!Handover.unread(e, zd, false, 1000), "one schedule set: read");
        check(Handover.unread(z, zd, true, 1000) && Handover.unread(z, zd, true, 9000) && !Handover.unread(z, zd, true, 17000), "zeros for 15 s while READY: a car without schedules");
        check(!Handover.unread(z, zd, false, 20000), "and it stays so once switched off");
        check(!Handover.unread(e, zd, true, 21000) && Handover.unread(z, zd, false, 22000), "until a schedule was seen");
        check(!Handover.unread(e, zd, true, 23000), "seen again");
    }

    static double contrast(int a, int b) {
        double x = Skin.luminance(a) + 0.05, y = Skin.luminance(b) + 0.05;
        return Math.max(x, y) / Math.min(x, y);
    }

    /** another app's theme on Kilowatch's colours (core/Skin) */
    static void skin() {
        Skin.clear();
        check(Skin.map(0xEB1C2A37) == 0xEB1C2A37 && !Skin.on(), "no theme: every colour as it is");
        int[][] themes = { { 0x4FB3E8, 0x101922 }, { 0x6FA8FF, 0x0E1A30 }, { 0x00AAD2, 0x142846 }, { 0xE39A5B, 0x1F3240 }, { 0xD9D9D9, 0x1C1D1F }, { 0x5FE0D0, 0x0B4350 },
            { 0xFF9C6B, 0x4A1F2C }, { 0xB7D96A, 0x183222 }, { 0xFF6B35, 0x3A1A12 }, { 0xFFFFFF, 0x121212 }, { 0xE5484D, 0x000000 }, { 0x0000FF, 0x0000FF }, { 0, 0 } };
        int[] ground = { 0x0F171F, 0x1C2A37, 0x1D2733, 0x18303A, 0x15303B, 0x0C2027, 0x080D12 }, text = { 0xF4F8FB, 0xD0D9E1, 0xB4C0CA, 0x5CD3F2, 0xF5B550, 0x5FD69C, 0xFFA294 };
        double worst = 99, off = 0;
        for (int[] t : themes) {
            Skin.set(t[0], t[1]);
            for (int g : ground) {
                off = Math.max(off, Math.abs(Skin.luminance(Skin.map(g)) - Skin.luminance(g)));
                for (int x : text) worst = Math.min(worst, contrast(Skin.map(x), Skin.map(g)) / Math.min(7, contrast(x, g)));
            }
            for (int keep : new int[] { 0xFFF5B550, 0xFF5FD69C, 0xFFFFA294, 0xFF2AA3C7, 0xFFC9851F, 0xFFF4F8FB, 0xFFFFFFFF, 0x66000000 })
                if (Skin.map(keep) != keep) { check(false, "a colour with a meaning changed: " + Integer.toHexString(keep)); return; }
        }
        check(worst > 0.97, "text stays as readable on every theme (" + worst + ")");
        check(off < 0.004, "surfaces keep their brightness (" + off + ")");
        Skin.set(0xFFFF9C6B, 0xFF4A1F2C);
        int s = Skin.map(0xFF1C2A37);
        check((s >> 16 & 255) > (s & 255), "Sunset: a warm surface, " + Integer.toHexString(s));
        int ac = Skin.map(0x305CD3F2);
        check(ac >>> 24 == 0x30 && (ac >> 16 & 255) == 255 && (ac & 255) < 160, "the accent, with its own alpha: " + Integer.toHexString(ac));
        check(!Skin.set(0xFFFF9C6B, 0xFF4A1F2C) && Skin.clear() && Skin.map(0xFF5CD3F2) == 0xFF5CD3F2, "and back");
        int[] base = { 1, 2 };
        int[] p = Skin.pack("{\"name\":\"X\",\"light\": false,\"colors\":{\"background\":[\"#010203\",\"#040506\",\"#FF070809\",\"#0a0b0c\"],\"accent\":\"#80A1B2C3\"}}", base);
        check(p[0] == 0xA1B2C3 && p[1] == 0x070809, "a theme pack's accent and background");
        p = Skin.pack("{\"light\":true,\"colors\":{\"background\":[\"#ffffff\"],\"accent\":\"#112233\"}}", base);
        check(p[0] == 0x112233 && p[1] == 0xFFFFFF && Skin.lightPack("{\"light\": true}") && !Skin.lightPack("{\"light\":false}"), "a light pack");
        check("wall.jpg".equals(Skin.file("{\"wallpaper\":\"wall.jpg\"}", "wallpaper")) && Skin.file("{\"wallpaper\":\"../x.jpg\"}", "wallpaper") == null
            && Skin.file("{\"wallpaper\":\"/data/x.jpg\"}", "wallpaper") == null, "a pack's file, never outside the pack");
        double day = 99;
        for (int a : new int[] { 0xE07A3C, 0x00AAD2, 0xFFFFFF, 0x112233, 0xFFFF00, 0 }) {
            Skin.set(a, 0xF0F0F0, true);
            for (int g : ground) for (int x : text) day = Math.min(day, contrast(Skin.map(x), Skin.map(g)));
            day = Math.min(day, contrast(Skin.map(0x06161C), Skin.map(0x5CD3F2)));   // a coloured button
        }
        check(day >= 7, "light themes: every text reads on every surface (" + day + ")");
        Skin.set(0xE07A3C, 0xF0F0F0, true);
        check(Skin.fill(0xFF5CD3F2) == 0xFFE07A3C && Skin.map(0xFF5CD3F2) != 0xFFE07A3C, "a bar in the accent as it is, text in it darker");
        check(Skin.set(0xFFFF00, 0xF0F0F0, true) && !Skin.set(0xFFFF00, 0xF0F0F0, true), "another accent is a change");
        Skin.clear();
        check(Skin.pack("not json", base)[1] == 2 && Skin.pack("{\"colors\":{\"background\":[]}}", base)[1] == 2, "a broken one: neither");
    }

    /** the V2L limit and Utility Mode (core/CarPower): what may be sent, and when */
    static void carPower() {
        int good = 0;
        for (int raw = -300; raw < 600; raw++) if (CarPower.limitRaw(raw)) { good++; if (raw < 40 || raw > 160 || raw % 20 != 0) check(false, "V2L limit " + raw); }
        check(good == 7, "V2L limit: only 20 to 80 % in tens (" + good + ")");
        Snapshot s = Decoder.decode(driving().set("VCU_UTILMODUSMSTA", 1).set("MICOM_GEAR_P", 1), 0);
        check(s.v2lStopSoc == 20 && s.carOn && s.park && s.utilityState == CarPower.OFF, "V2L limit and Utility Mode read");
        check(CarPower.limitBlocked(s, true) == null && CarPower.limitBlocked(s, false).contains("off"), "V2L limit: only while changes are allowed");
        check(CarPower.limitBlocked(null, true) != null && CarPower.limitBlocked(Decoder.decode(driving().set("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", 0), 0), true) != null
            && CarPower.limitBlocked(Decoder.decode(driving().set("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", 255), 0), true) != null, "V2L limit: not on a car that doesn't report one, or asleep");
        s.soc = 40;
        check(CarPower.limitNote(s, 30).isEmpty() && CarPower.limitNote(s, 50).contains("won't start"), "V2L limit above the level: said beforehand");
        check(CarPower.limitDone(30, 30).equals("V2L stops at 30%") && CarPower.limitDone(30, 20).contains("shows 20%"), "V2L limit: what the car shows, not what was sent");
        check(CarPower.utilityBlocked(s, true) == null && CarPower.utilityBlocked(s, false).contains("off"), "utility: READY, in Park, allowed");
        s.park = false; check(CarPower.utilityBlocked(s, true).contains("Park"), "utility: not out of Park"); s.park = true;
        s.carOn = false; check(CarPower.utilityBlocked(s, true).contains("READY"), "utility: not without READY"); s.carOn = true;
        s.utilityState = 0; check(CarPower.utilityBlocked(s, true) != null && CarPower.utilityBlocked(null, true) != null, "utility: not on a car that doesn't report it");
        s.utilityState = 2; check(CarPower.utilityBlocked(s, true).contains("already"), "utility: not twice");
        check(CarPower.utilityDone(2, 0).contains("power button") && CarPower.utilityDone(1, 2).contains("didn't") && CarPower.utilityDone(1, 0).contains("doesn't show"), "utility: how it went");
    }

    /** what other apps are told (core/Shared) */
    static void shared() {
        TimeZone tz = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        long now = 1798300000000L / 86400000L * 86400000L + 22 * 3600000L;
        Snapshot s = Decoder.decode(realAc().set("CHG_STS", 0).set("DISPLAY_SOC", 100), now);
        s.charging = false; s.plugged = true;
        Shared x = new Shared();
        x.allowed = true;
        String j = x.json(s, "0.2.0-beta.3", now);
        check(j.contains("\"api\":1,\"version\":\"0.2.0-beta.3\"") && j.contains("\"tonight\":null") && j.contains("\"title\":\"Plugged in\"") && j.contains("\"off_peak\":false"), "shared: nothing planned: " + j);
        Tonight t = new Tonight();
        t.where = "Secret place"; t.start = now + 4 * 3600000L; t.end = now + 8 * 3600000L; t.departure = now + 9 * 3600000L; t.target = 80;
        x.tonight = t; x.schedule = true;
        j = x.json(s, "0.2.0", now);
        check(j.contains("\"off_peak\":true") && j.contains("Charges at 2:00 AM") && j.contains("To 80% by 6:00 AM") && j.contains("\"start\":" + t.start), "shared: tonight: " + j);
        check(!j.contains("Secret"), "never a place's name");
        x.schedule = false;
        j = x.json(s, "0.2.0", now);
        check(j.contains("\"start\":-1") && !j.contains("Charges at"), "a schedule that isn't ours has no start");
        j = x.json(s, "0.2.0", now + 120000);
        check(j.contains("\"live\":false") && !j.contains("\"battery\""), "an old reading isn't given as now");
        check(x.json(null, "0.2.0", now).contains("\"live\":false"), "no reading yet");
        TimeZone.setDefault(tz);
    }

    /** what a charge costs away from the owner's places: when it's asked, what's remembered, and a price given later */
    static void chargeCost() {
        Chargers c = new Chargers();
        check(Float.isNaN(c.rate(40, -74, true)), "chargers: none known");
        c.set(40, -74, true, 0.48f, 1); c.set(40.0005, -74, false, 0.2f, 2);   // 55 m on: the same site
        check(c.size() == 1 && c.rate(40.0003, -74.0003, true) == 0.48f && c.rate(40, -74, false) == 0.2f, "chargers: one site, AC and DC apart");
        check(Float.isNaN(c.rate(40.003, -74, true)), "chargers: 330 m on isn't it");
        c.set(41, -74, true, 0, 3);
        Chargers d = Chargers.decode(c.encode() + "rubbish\n1,2\n");
        check(d.size() == 2 && d.rate(41, -74, true) == 0 && Float.isNaN(d.rate(41, -74, false)) && Math.abs(d.rate(40, -74, true) - 0.48f) < 1e-6, "chargers: kept, free too, rubbish left out");
        c.set(Double.NaN, 1, true, 0.3f, 4); c.set(42, 1, true, Float.NaN, 4); check(c.size() == 2, "chargers: nothing without a position or a price");
        for (int i = 0; i < 300; i++) c.set(10 + i * 0.1, 5, true, 0.3f, 10 + i);
        check(c.size() == 200 && Float.isNaN(c.rate(40, -74, true)) && c.rate(39.9, 5, true) == 0.3f, "chargers: the one used longest ago goes first");

        Sessions.Session x = new Sessions.Session(); x.start = 1000; x.end = 5000; x.kind = "dc"; x.kwh = 10;
        CostAsk a = new CostAsk(); Chargers none = new Chargers();
        check(a.step(null, true, 1, 1, none, true, 1) == 0 && a.step(x, false, 0, 0, none, true, 2000) == 0 && a.done == 0, "ask: not while the position doesn't say");
        check(a.step(x, true, 1, 1, none, true, 3000) == CostAsk.ASK && a.asking == 1000 && a.here(1000), "ask: then once");
        check(a.step(x, true, 1, 1, none, true, 4000) == 0 && a.asking == 1000, "ask: not again");
        CostAsk r = CostAsk.decode(a.encode());
        check(r.asking == 1000 && r.step(x, true, 1, 1, none, true, 4000) == 0 && r.here(1000), "ask: after a restart still open, not asked twice, and the position comes back");
        check(CostAsk.decode("").asking == 0 && CostAsk.decode("x,1").done == 0, "ask: rubbish");
        r.step(null, false, 0, 0, none, true, 1000 + CostAsk.KEEP_MS + 1); check(r.asking == 0, "ask: dropped after three days");
        x.where = "Home"; a.step(x, false, 0, 0, none, true, 5000); check(a.asking == 0, "ask: it's one of the owner's places after all");
        x.where = ""; a = new CostAsk(); check(a.step(x, true, 1, 1, none, false, 3000) == 0 && a.asking == 0, "ask: switched off");
        none.set(1, 1, true, 0.4f, 1); a = new CostAsk();
        check(a.step(x, true, 1, 1, none, true, 3000) == CostAsk.KNOWN && a.rate == 0.4f && a.asking == 0, "ask: known here: filled in, not asked");
        x.kind = "ac"; a = new CostAsk(); check(a.step(x, true, 1, 1, none, true, 3000) == CostAsk.ASK, "ask: only its DC price is known: asked for AC");
        x.rate = 0.1f; a = new CostAsk(); check(a.step(x, true, 1, 1, none, true, 3000) == 0, "ask: it has a price already");
        x.kind = "away"; x.kwh = 30; x.start = 0; x.end = 3600000; check(x.fast(), "30 kWh in an hour while off: fast"); x.kwh = 7; check(!x.fast(), "7 isn't");

        Mem m = new Mem(); Sessions s = new Sessions(m); s.homeRate = 0.17f; long t = at(0, 16, 0);
        for (int i = 0; i <= 12; i++) s.update(Decoder.decode(charging(48 + i), t + i * 60000L));
        Sessions.Session o = s.current(); long id = o.start;
        check(s.price(id, 0.5f, Float.NaN) == o && Math.abs(o.cost - o.wallKwh * 0.5f) < 0.02, "price: from the start of a charge that's running");
        for (int i = 13; i <= 24; i++) s.update(Decoder.decode(charging(48 + i), t + i * 60000L));
        check(Math.abs(o.cost - o.wallKwh * 0.5f) < 0.03, "price: and goes on at it");
        Sessions again = new Sessions(m); again.recover();
        again.update(Decoder.decode(charging(74), t + 26 * 60000L));
        check(Math.abs(again.current().cost - again.current().wallKwh * 0.5f) < 0.04, "price: after a restart too");
        s.price(id, Float.NaN, 12.34f);
        for (int i = 25; i <= 30; i++) s.update(Decoder.decode(charging(48 + i), t + i * 60000L));
        s.close();
        Sessions.Session l = s.history().get(0);
        check(Math.abs(l.cost - 12.34f) < 0.001 && Math.abs(l.total - 12.34f) < 0.001 && Float.isNaN(l.rate), "price: a total stays the cost while it charges on, and in the log");
        m.append(Sessions.LOG, "damaged line"); String two = l.csv().replace(id + ",", (id + 99) + ","); m.append(Sessions.LOG, two);
        check(s.price(id, 0, Float.NaN).cost == 0 && s.history().size() == 2 && s.history().get(0).cost == 0 && s.history().get(0).rate == 0
            && m.read(Sessions.LOG).contains("damaged line") && m.read(Sessions.LOG).contains(two), "price: one from the log changed, the others as they were");
        check(Math.abs(s.price(id, Float.NaN, Float.NaN, 6).cost - 3) < 0.001 && s.history().get(0).hourly == 6 && s.history().get(0).priced(), "price an hour: 30 min at $6 is $3, and in the log");
        Mem mh = new Mem(); Sessions sh = new Sessions(mh);
        for (int i = 0; i <= 12; i++) sh.update(Decoder.decode(charging(48 + i), t + i * 60000L));
        sh.price(sh.current().start, Float.NaN, Float.NaN, 6);
        for (int i = 13; i <= 20; i++) sh.update(Decoder.decode(charging(48 + i), t + i * 60000L));
        check(Math.abs(sh.current().cost - 2) < 0.01, "price an hour: goes on with the time");
        Sessions ah = new Sessions(mh); ah.recover(); ah.update(Decoder.decode(charging(69), t + 21 * 60000L));
        check(Math.abs(ah.current().cost - 2.1f) < 0.01, "price an hour: after a restart too");
        Chargers hc = new Chargers(); hc.set(1, 1, false, 0.3f, 1); hc.set(1, 1, false, 2.5f, true, 2); hc = Chargers.decode(hc.encode());
        check(Float.isNaN(hc.rate(1, 1, false)) && hc.hourly(1, 1, false) == 2.5f && Float.isNaN(hc.hourly(1, 1, true)), "chargers: an hour's price takes the kWh's place, and is kept");
        Sessions.Session hx = new Sessions.Session(); hx.start = 1000; hx.end = 5000; hx.kind = "ac"; CostAsk ha = new CostAsk();
        check(ha.step(hx, true, 1, 1, hc, true, 3000) == CostAsk.KNOWN && ha.hourly == 2.5f, "ask: an hour's price is known here");
        check(s.price(5, 1, Float.NaN) == null, "price: a charge that isn't there");
    }

    static long on(int year, int month, int day, int h, int m) { Calendar c = Calendar.getInstance(); c.clear(); c.set(year, month - 1, day, h, m, 0); return c.getTimeInMillis(); }

    /** a charge over the night at 1 % per 6 min from 9 PM, at Home; cut: the app restarts at midnight */
    static Sessions.Session night(ChargePlan h, long from, boolean cut) {
        Mem m = new Mem(); Sessions s = null; Sessions.Session e = null;
        for (int i = 0; i <= 361; i++) {
            if (s == null || cut && i == 180) { s = new Sessions(m); s.where = "Home"; s.whereRate = h.rate; s.whereTou = h.tou.on ? h.tou : null; s.whereWinter = h.winter; if (i > 0) { s.recover(); s.resumePrices(h); } }
            long t = from + i * 60000L;
            if (i < 361) s.update(Decoder.decode(realAc().set("DISPLAY_SOC", 40 + i / 3), t));
            else e = s.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 160), t));
        }
        return e;
    }

    static void holidays() {
        int all = Holidays.ALL & ~Holidays.CANADA, n = 0;
        int[][] is = { { 2026, 1, 1 }, { 2026, 1, 19 }, { 2026, 2, 16 }, { 2026, 5, 25 }, { 2026, 6, 19 }, { 2026, 7, 4 }, { 2026, 9, 7 }, { 2026, 10, 12 }, { 2026, 11, 11 }, { 2026, 11, 26 }, { 2026, 11, 27 }, { 2026, 12, 25 },
            { 2027, 7, 5 }, { 2027, 5, 31 }, { 2023, 1, 2 }, { 2028, 11, 23 }, { 2028, 11, 24 }, { 2022, 12, 26 } };   // July 4, 2027, New Year's 2023 and Christmas 2022 are Sundays
        for (int i = 0; i < is.length; i++) { Calendar c = Calendar.getInstance(); c.setTimeInMillis(on(is[i][0], is[i][1], is[i][2], 12, 0));
            check(Holidays.on(all, c) && (i >= 12 || Holidays.on(1 << i, c) && !Holidays.on(all & ~(1 << i), c)), "holidays: " + is[i][1] + "/" + is[i][2] + "/" + is[i][0]); }
        Calendar c = Calendar.getInstance(); c.setTimeInMillis(on(2026, 1, 1, 12, 0));
        for (; c.get(Calendar.YEAR) == 2026; c.add(Calendar.DATE, 1)) if (Holidays.on(all, c)) n++;
        check(n == 12 && Integer.bitCount(Holidays.US_USUAL) == 8, "holidays: twelve in a year, no other day: " + n);

        // the Ontario Energy Board's own lists: 2012, 2013, 2025, and holidays on a weekend in 2005, 2006, 2021, 2022
        int[][] oeb = { { 2012, 102, 220, 406, 521, 702, 806, 903, 1008, 1225, 1226 }, { 2013, 101, 218, 329, 520, 701, 805, 902, 1014, 1225, 1226 }, { 2025, 101, 217, 418, 519, 701, 804, 901, 1013, 1225, 1226 } };
        for (int[] y : oeb) {
            StringBuilder got = new StringBuilder(), want = new StringBuilder();
            for (int i = 1; i < y.length; i++) want.append(y[i]).append(' ');
            c.setTimeInMillis(on(y[0], 1, 1, 12, 0));
            for (; c.get(Calendar.YEAR) == y[0]; c.add(Calendar.DATE, 1)) { int w = c.get(Calendar.DAY_OF_WEEK); if (w != Calendar.SATURDAY && w != Calendar.SUNDAY && Holidays.on(Holidays.CA_USUAL, c)) got.append((c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DATE)).append(' '); }
            check(got.toString().equals(want.toString()), "holidays, Ontario " + y[0] + ": " + got);
        }
        int[][] moved = { { 2005, 12, 26, 1 }, { 2005, 12, 27, 1 }, { 2005, 12, 28, 0 }, { 2006, 1, 2, 1 }, { 2006, 1, 3, 0 }, { 2006, 7, 3, 1 }, { 2021, 12, 27, 1 }, { 2021, 12, 28, 1 }, { 2021, 12, 29, 0 }, { 2022, 1, 3, 1 }, { 2022, 1, 4, 0 }, { 2026, 12, 25, 1 }, { 2026, 12, 28, 1 }, { 2026, 12, 29, 0 } };
        for (int[] d : moved) { c.setTimeInMillis(on(d[0], d[1], d[2], 12, 0)); check(Holidays.on(Holidays.CA_USUAL, c) == (d[3] == 1), "holidays, Canada: " + d[1] + "/" + d[2] + "/" + d[0]); }
        check(Holidays.goodFriday(2024) == 329 && Holidays.goodFriday(2026) == 403 && Holidays.goodFriday(2027) == 326 && Holidays.goodFriday(2038) == 423, "holidays: Good Friday");
        check(Holidays.US.length == 12 && Holidays.CA.length == 12 && Integer.bitCount(Holidays.CA_USUAL) == 11 && !Holidays.on(Holidays.CANADA, c), "holidays: twelve each, ten ticked for Canada, none ticked is none");
        TimeOfUse on = new TimeOfUse(); on.on = true; on.holidays = Holidays.CA_USUAL;
        check(TimeOfUse.decode(on.encode()).holidays == Holidays.CA_USUAL, "holidays: the country is kept");

        // PG&E's E-TOU-D: peak 5 to 8 PM on weekdays, none on holidays
        TimeOfUse t = new TimeOfUse(); t.on = true; t.start = 17 * 60; t.end = 20 * 60; t.rate = 0.48f; t.days[5] = t.days[6] = false;
        String plain = t.encode();
        check(t.rateAt(on(2026, 12, 25, 18, 0), 0.34f) == 0.48f, "holidays: not asked for, a Friday is a Friday");
        t.holidays = Holidays.US_USUAL;
        check(t.rateAt(on(2026, 12, 25, 18, 0), 0.34f) == 0.34f && t.rateAt(on(2026, 12, 24, 18, 0), 0.34f) == 0.48f && t.rateAt(on(2026, 6, 19, 18, 0), 0.34f) == 0.48f && t.rateAt(on(2027, 7, 5, 18, 0), 0.34f) == 0.34f,
            "holidays: no peak on Christmas, nor on the Monday after a Sunday July 4; one that isn't ticked is a weekday");
        check(t.shares(on(2026, 12, 24, 0, 0), on(2026, 12, 26, 0, 0))[0] == 3 / 48f, "holidays: also for a charge while off");
        TimeOfUse b = TimeOfUse.decode(t.encode()); t.add();
        check(b.holidays == t.holidays && b.encode().startsWith(plain) && t.copy().holidays == t.holidays && TimeOfUse.decode(t.encode()).more.size() == 1 && t.cheaper(9).holidays == t.holidays && TimeOfUse.decode(plain).holidays == 0 && TimeOfUse.decode(plain).encode().equals(plain),
            "holidays: saved, copied, and a place without them saved as before");
        t.remove(0); check(t.holidays == Holidays.US_USUAL, "holidays: stay when the first time is removed");
        // a weekday night into the holiday belongs to the day it began on; a Sunday-only night begins on the holiday
        TimeOfUse w = new TimeOfUse(); w.on = true; w.start = 22 * 60; w.end = 6 * 60; w.rate = 0.1f; w.days[5] = w.days[6] = false; w.holidays = Holidays.US_USUAL;
        check(w.inside(on(2026, 12, 25, 3, 0)) && !w.inside(on(2026, 12, 25, 23, 0)) && !w.inside(on(2026, 12, 26, 3, 0)), "holidays: a night counts by the day it began on");
        ChargePlan h = new ChargePlan(); h.name = "Home"; h.tou = b; h.winter.on = true; h.winter.tou = b.copy();
        check(ChargePlan.decode(h.encode()).winter.tou.holidays == Holidays.US_USUAL && ChargePlan.decode(h.encode()).tou.holidays == Holidays.US_USUAL, "holidays: kept in both seasons");
    }

    static void seasons() {
        Winter w = new Winter();
        check(!w.at(on(2026, 12, 1, 0, 0)), "seasons: off, never winter");
        w.on = true;
        check(w.at(on(2026, 12, 29, 12, 0)) && w.at(on(2027, 5, 31, 23, 59)) && !w.at(on(2027, 6, 1, 0, 0)) && !w.at(on(2027, 9, 30, 23, 59)) && w.at(on(2027, 10, 1, 0, 0)), "seasons: from midnight on each first day");
        w.summer = 1201; w.winter = 301;
        check(!w.at(on(2026, 12, 29, 12, 0)) && !w.at(on(2027, 2, 28, 12, 0)) && w.at(on(2027, 3, 1, 0, 0)), "seasons: south of the equator, summer over New Year");
        check(Winter.span(601, 1001).equals("Jun 1 to Sep 30") && Winter.span(1001, 601).equals("Oct 1 to May 31") && Winter.span(1201, 301).equals("Dec 1 to end of Feb") && Winter.span(616, 101).equals("Jun 16 to Dec 31"), "seasons: the days said");
        check(Winter.step(601, 1) == 616 && Winter.step(616, 1) == 701 && Winter.step(101, -1) == 1216 && Winter.step(1216, 1) == 101 && Winter.step(610, -1) == 601 && Winter.step(610, 1) == 616, "seasons: steps, round the year");

        ChargePlan h = new ChargePlan(); h.name = "Home"; h.rate = 0.4f; h.tou.on = true; h.tou.start = 0; h.tou.end = 6 * 60; h.tou.rate = 0.2f;
        String plain = h.encode();
        check(ChargePlan.decode(plain).encode().equals(plain) && !ChargePlan.decode(plain).winter.on && plain.split("\\|", -1).length == 12, "seasons: a place without them is saved as before");
        h.winter.on = true; h.winter.rate = 0.1f; h.winter.tou.on = true; h.winter.tou.start = 0; h.winter.tou.end = 180; h.winter.tou.rate = 0;
        TimeOfUse x = h.winter.tou.add(); x.rate = 0.3f;
        ChargePlan b = ChargePlan.decode(h.encode());
        check(b.encode().equals(h.encode()) && b.copy().encode().equals(h.encode()) && b.winter.rate == 0.1f && b.winter.tou.more.size() == 1 && b.rate == 0.4f, "seasons: saved, read back and copied");
        check(b.pricedAt(on(2027, 1, 1, 0, 0)).rate == 0.1f && b.pricedAt(on(2027, 7, 1, 0, 0)).rate == 0.4f && b.rate == 0.4f, "seasons: the prices of the day");
        check(!Winter.decode("1301,601,0.1:").on && !Winter.decode("601,601,:").on && !Winter.decode("rubbish").on && !Winter.decode("601:").on && Float.isNaN(Winter.decode("601,1001,:").rate), "seasons: rubbish is left out");

        // 9 PM to 3 AM, half of it before midnight
        for (int cut = 0; cut < 2; cut++) {
            Sessions.Session e = night(h, on(2027, 9, 30, 21, 0), cut == 1);
            check(e != null && Math.abs(e.cost / e.wallKwh - 0.2f) < 0.005 && Math.abs(e.freeKwh / e.kwh - 0.5f) < 0.02, "seasons: into winter at midnight: summer's 40 cents, then winter's free hours" + (cut == 1 ? ", over a restart" : ""));
            e = night(h, on(2027, 5, 31, 21, 0), cut == 1);
            check(e != null && Math.abs(e.cost / e.wallKwh - 0.15f) < 0.005, "seasons: into summer: 10 cents, then 20 at night" + (cut == 1 ? ", over a restart" : "") + ": " + e.cost / e.wallKwh);
        }
        Sessions.Session e = night(h, on(2027, 7, 10, 21, 0), false);
        check(Math.abs(e.cost / e.wallKwh - 0.3f) < 0.005 && e.rate == 0.4f, "seasons: a summer night");
        e = night(h, on(2027, 1, 10, 21, 0), true);
        check(Math.abs(e.cost / e.wallKwh - 0.05f) < 0.005 && e.rate == 0.1f, "seasons: a winter night");
        // the owner's own price stays over the change, also after a restart
        for (int cut = 0; cut < 2; cut++) {
            Mem m = new Mem(); Sessions s = new Sessions(m); s.where = "Home"; s.whereRate = h.rate; s.whereTou = h.tou; s.whereWinter = h.winter; long t0 = on(2027, 9, 30, 23, 0);
            for (int i = 0; i <= 120; i++) {
                if (i == 30) s.price(s.current().start, 0.5f, Float.NaN);
                if (i == 50 && cut == 1) { s = new Sessions(m); s.where = "Home"; s.whereRate = h.rate; s.whereTou = h.tou; s.whereWinter = h.winter; s.recover(); s.resumePrices(h); }
                s.update(Decoder.decode(realAc().set("DISPLAY_SOC", 100 + i / 4), t0 + i * 60000L));
            }
            check(Math.abs(s.current().cost / s.current().wallKwh - 0.5f) < 0.005, "seasons: a price the owner gave stays" + (cut == 1 ? ", after a restart too" : ""));
        }
        // charged while the head unit was off
        for (int k = 0; k < 2; k++) {
            Mem m = new Mem(); Sessions s = new Sessions(m); s.where = "Home"; s.whereRate = 0.4f; s.whereWinter = new Winter(); s.whereWinter.on = true; s.whereWinter.rate = 0.1f;
            long t = on(2027, 9, 30, k == 0 ? 12 : 22, 0);
            for (int i = 0; i < 3; i++) s.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 80), t + i * 5000));
            for (int i = 0; i < 40; i++) s.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 120), t + 6 * 3600000L + i * 5000));
            Sessions.Session a = s.history().get(0);
            check(Math.abs(a.cost / a.wallKwh - (k == 0 ? 0.4f : 0.1f)) < 0.005, "seasons: a charge while off goes by the season most of it was in");
        }
    }

    /** the charge log kept in memory, and signals.csv with only what changed */
    static void lighter() {
        final int[] reads = { 0 };
        Mem m = new Mem() { public String read(String n) { if (n.equals(Sessions.LOG)) reads[0]++; return super.read(n); } };
        Sessions x = new Sessions(m);
        long t0 = 1798000000000L;
        String l = ",ac,50.0,60.0,7.74,1.30,6.6,1,Home,Home,0.170,,,1000.0,,,,,";
        m.append(Sessions.LOG, t0 + "," + (t0 + 3600000) + l);
        check(x.history().size() == 1, "charge log: read");
        int n = reads[0];
        for (int i = 0; i < 1000; i++) x.history();
        check(reads[0] == n, "asked for a thousand times: not read again");
        x.history().clear();
        check(x.history().size() == 1, "each gets a list of its own");
        x.price(t0, 0.5f, Float.NaN);
        check(Math.abs(x.history().get(0).rate - 0.5f) < 0.001f, "a price changed: the log is read again");
        m.append(Sessions.LOG, (t0 + 86400000) + "," + (t0 + 90000000) + l);
        x.reload();
        check(x.history().size() == 2, "a backup put back: read again");

        com.nemesis.kilowatch.core.RawLog r = new com.nemesis.kilowatch.core.RawLog();
        Map<String, String> s = new java.util.LinkedHashMap<String, String>();
        s.put("A", "1"); s.put("B", "2"); s.put("getG", "1:2:3");
        check("1000,AC,A=1 B=2 getG=1:2:3".equals(r.line(1000, "AC", s, false)), "signals: the first line whole");
        check(r.line(2000, "AC", s, false) == null, "nothing changed: no line");
        s.put("B", "3");
        check("3000,AC,+ B=3".equals(r.line(3000, "AC", s, false)), "then only what changed");
        s.remove("A"); s.put("C", "-4");
        check("4000,DONE,+ C=-4 -A".equals(r.line(4000, "DONE", s, false)), "one gone, one new");
        check("5000,DONE,B=3 getG=1:2:3 C=-4".equals(r.line(5000, "DONE", s, true)), "a new file starts with a whole line");
        s.put("B", "5");
        check(r.line(5000 + com.nemesis.kilowatch.core.RawLog.WHOLE_MS, "DONE", s, false).endsWith(",B=5 getG=1:2:3 C=-4"), "and one every half hour");
        s.put("B", "6");
        check("10,DONE,B=6 getG=1:2:3 C=-4".equals(r.line(10, "DONE", s, false)), "the clock put back: whole");
    }

    /** the hours typed for the cost are the ones to charge in */
    static void cheapest() {
        TimeOfUse t = new TimeOfUse();
        check(t.cheapest(0.3f) == null, "cheapest hours: none without other rates");
        t.on = true; t.start = 23 * 60; t.end = 7 * 60; t.rate = 0.12f;
        int[][] c = t.cheapest(0.3f);
        check(c[0][0] == 23 * 60 && c[0][1] == 7 * 60 && c[1][0] == 23 * 60, "cheapest hours: a night rate, over midnight");
        // off-peak 11 PM to 7 AM every day, super off-peak 1 to 5 AM on weekdays, first in the list so it counts
        t.start = 60; t.end = 300; t.rate = 0.08f; t.days = new boolean[] { true, true, true, true, true, false, false };
        TimeOfUse n = t.add(); n.start = 23 * 60; n.end = 7 * 60; n.rate = 0.15f; n.days = new boolean[] { true, true, true, true, true, true, true };
        c = t.cheapest(0.3f);
        check(c[0][0] == 60 && c[0][1] == 300, "cheapest hours: super off-peak on weekdays");
        check(c[1][0] == 23 * 60 && c[1][1] == 7 * 60, "cheapest hours: off-peak at the weekend");
        t.more.clear(); c = t.cheapest(0.3f);
        check(c[1][0] == 60 && c[1][1] == 300, "cheapest hours: a weekend at one price takes the weekday's");
        t.rate = 0.45f; t.start = 16 * 60; t.end = 21 * 60;
        c = t.cheapest(0.2f);
        check(c[0][0] == 21 * 60 && c[0][1] == 16 * 60, "cheapest hours: a peak rate only, all but the peak");
        t.rate = 0.2f;
        check(t.cheapest(0.2f) == null, "cheapest hours: the same price all day, nothing to pick");
    }

    public static void main(String[] a) {
        cheapest();
        lighter();
        seasons();
        holidays();
        chargeCost();
        handover();
        skin();
        shared();
        carPower();
        racer();
        privacy();
        trips();
        // the first build's bug: V2L the whole time, driving and charging
        Snapshot s = Decoder.decode(driving(), 0);
        check(s.state == Snapshot.State.UNPLUGGED, "real log, driving: UNPLUGGED, not V2L");
        check(s.soc == 97f && s.targetAc == 100, "real log: 194 -> 97 %, limit 200 -> 100 %");
        check(s.miles && Math.abs(s.rangeKm - 270 * 1.609344f) < 0.01, "real log: TRIP_UNIT 2 -> miles, 270 mi");
        check(Math.abs(s.rangeAtTargetKm - 460) < 0.01, "real log: range at the limit 460 km");
        check(Math.abs(s.capacityKwh - 77.4f) < 0.01, "real log: capacity 38700 -> 77.4 kWh");
        packSize();
        packMeasure();
        homeNet();
        check(s.v2lStopSoc == 20, "real log: V2L stop 40 -> 20 %");
        check(Float.isNaN(s.powerKw) && s.minutesLeft == -1 && s.carOn, "real log, driving: no power, no time left, car on");
        s = Decoder.decode(driving().set("STD_CHA", 1).set("VCMS_CHGALARM_STA", 2).set("EV_RDY", 0), 0);
        check(s.state == Snapshot.State.WAITING, "real log, plugged before charging starts: WAITING, not STOPPED");
        s = Decoder.decode(realAc(), 0);
        check(s.state == Snapshot.State.AC, "real log, Level 2: AC");
        check(Math.abs(s.powerKw - 6.6f) < 0.01, "real log: OBC_ACPWRDIS 66 -> 6.6 kW");
        check(s.minutesLeft == 45 && !s.carOn, "real log: 45 min left, car not ready while charging");
        check(s.alarmCode == 0 && s.state == Snapshot.State.AC, "real log: VCMS_CHGALARM_STA 8 while charging is not a fault");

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
        check(s.state == Snapshot.State.WAITING && s.raw.get("VCMS_CHGSTOP_STA") == 3, "unverified stop status stays in diagnostics");
        s = Decoder.decode(notCharging(ac()).set("VCMS_CHGSTOP_STA", 1), 0);
        check(s.state == Snapshot.State.WAITING, "Stop button availability is not a stop reason");
        s = Decoder.decode(notCharging(ac()).set("ALRAM_QUCKCHAR_FAIL", 3), 0);
        check(s.state == Snapshot.State.STOPPED && s.alarmCode == 3, "a failed fast charge below the limit -> STOPPED");
        s = Decoder.decode(driving().set("EV_RDY", 0).set("VCMS_V2L_EST_DISCHG_RMNTIME", 300).set("VCMS_CHGALARM_STA", 9), 0);
        check(s.state == Snapshot.State.V2L && s.v2lMinutesLeft == 300, "charging status 9 -> V2L, as the car's EV app logs it");
        s = Decoder.decode(driving().set("VCMS_V2L_EST_DISCHG_RMNTIME", 300).set("VCU_DTE_V2L_VAL", 420), 0);
        check(s.state == Snapshot.State.UNPLUGGED, "V2L estimates alone aren't V2L (#71)");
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
        check(e != null && Math.abs(e.cost - e.wallKwh * 0.17f) < 0.001, "AC cost at the home rate");
        check(t.history().size() == 1, "logged once");
        losses();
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
        moreHours();
        pauses();
        gaps();
        randomDays();
        recover();
        lostPlace();
        energyNow();
        drives(); batteryTotal();
        style();
        glide();
        ride();
        java.util.List<String> set = java.util.Arrays.asList(Signals.SETTERS);
        check(set.contains("setVCMSCurrent") && !set.contains("setOBCCurrent"), "current: the command the car's EV app uses on these cars");
        added();
        readyBy();
        backup();
        limitUnits();
        odometer();
        odometerFix();
        chargeEnd();
        dcRate();
        plugReminder();
        keepConditioning();
        wakes();
        coldCharge();
        askConditioning();
        said();
        energy();
        portDoor();
        habits();
        justInTime();
        justEnough();
        tonight();
        climateTemp();
        care();
        exactMode();
        dcService();
        offPeakMode();
        tempUnit();
        geofence();
        parking();
        status();
        mqtt();
        samples();

        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }

    /** a charge at kw from the wall with this share reaching the battery, read every 5 s; asleep from..to % */
    private static Sessions.Session charge(Sessions t, long at, float from, float to, float kw, float share, float gapFrom, float gapTo) {
        float soc = from;
        while (soc < to) {
            if (!(soc >= gapFrom && soc < gapTo)) t.update(Decoder.decode(realAc().set("DISPLAY_SOC", (int) (soc * 2)).set("OBC_ACPWRDIS", Math.round(kw * 10)), at));
            soc += kw * share * 5 / 3600 / 77.4f * 100;
            at += 5000;
        }
        return t.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", Math.round(to * 2)), at));
    }

    /** what comes from the wall: measured on AC, remembered for charges it can't watch, none on DC */
    private static void losses() {
        long day = 24 * 3600000L, t0 = 1796680907864L;
        Mem m = new Mem();
        Sessions t = new Sessions(m);
        t.homeRate = 0.20f;
        Sessions.Session e = charge(t, t0, 50, 52, 7, 0.87f, 0, 0);
        check(e != null && Math.abs(e.wallKwh / e.kwh - 1.15f) < 0.001 && Float.isNaN(e.wallFull), "wall: a short charge uses the usual 15 %");
        check(Math.abs(e.cost - e.wallKwh * 0.20f) < 0.001, "wall: the cost is for what came from the wall");
        e = charge(t, t0 + day, 40, 70, 7, 0.80f, 0, 0);
        check(e != null && Math.abs(e.wallKwh / e.kwh - 1.25f) < 0.01, "wall: 80 % reaching the battery is measured: " + e.wallKwh / e.kwh);
        Sessions.Session r = Sessions.Session.parse(e.csv());
        check(Math.abs(r.wallKwh - e.wallKwh) < 0.01 && Math.abs(r.wallFull - e.wallFull) < 0.1, "wall: kept with the session");
        e = charge(t, t0 + 2 * day, 50, 52, 7, 0.95f, 0, 0);
        check(Math.abs(e.wallKwh / e.kwh - 1.25f) < 0.01, "wall: a short charge after it uses what was measured");
        // climate running through the only charge measured: that one's own cost, but not the pattern for others
        Sessions w = new Sessions(new Mem());
        e = charge(w, t0, 40, 60, 7, 0.55f, 0, 0);
        check(e != null && Math.abs(e.wallKwh / e.kwh - 1 / 0.55f) < 0.03, "wall: a charge with the heater running costs what it took");
        e = charge(w, t0 + day, 50, 52, 7, 0.55f, 0, 0);
        check(e != null && Math.abs(e.wallKwh / e.kwh - 1.35f) < 0.01, "wall: and the next one isn't priced like it");
        Sessions.Session bad = Sessions.Session.parse(e.csv() + "x");
        check(bad != null && bad.kwh > 0, "wall: a damaged loss figure doesn't cost the session");
        // asleep from 48 % to 62 %: measured from the part it saw, used for all of it
        e = charge(t, t0 + 3 * day, 40, 70, 7, 0.90f, 48, 62);
        check(e != null && Math.abs(e.kwh - 0.30f * 77.4f) < 0.5 && Math.abs(e.wallKwh / e.kwh - 1 / 0.9f) < 0.01, "wall: a gap doesn't count as a loss: " + e.wallKwh / e.kwh);
        // the car's reading below what the battery gained can't be right: not used, not remembered
        e = charge(new Sessions(new Mem()), t0, 40, 60, 7, 1.3f, 0, 0);
        check(e != null && Float.isNaN(e.wallFull) && Math.abs(e.wallKwh / e.kwh - 1.15f) < 0.001, "wall: an impossible reading isn't used");
        Sessions.Session old = Sessions.Session.parse("1,2,ac,50.0,60.0,7.74,1.32,,0,Daily");
        check(old != null && Float.isNaN(old.wallKwh) && old.cost == 1.32f, "wall: sessions from before keep their cost");
        // DC: the cost stays energy x rate
        Mem d = new Mem();
        Sessions q = new Sessions(d);
        for (int i = 0; i <= 40; i++) q.update(Decoder.decode(realAc().set("FAST_CHARGING", 1).set("DISPLAY_SOC", 60 + i), t0 + i * 10000L));
        e = q.close();
        check(e != null && "dc".equals(e.kind) && Float.isNaN(e.wallKwh) && Math.abs(e.cost - e.kwh * q.publicRate) < 0.001, "wall: nothing added on DC");
        // a fast charge whose start wasn't seen: that part at the DC rate too
        Sessions z = new Sessions(new Mem());
        z.homeRate = 0.10f; z.publicRate = 0.50f;
        for (int i = 0; i < 3; i++) z.update(Decoder.decode(unplugged(realAc()).set("DISPLAY_SOC", 60).set("ODOMETER", 100000), t0 - 15000 + i * 5000L));
        for (int i = 0; i <= 40; i++) z.update(Decoder.decode(realAc().set("FAST_CHARGING", 1).set("DISPLAY_SOC", 80 + i).set("ODOMETER", 100000), t0 + 6 * 60000L + i * 10000L));
        e = z.close();
        check(e != null && "dc".equals(e.kind) && e.soc0 == 30 && Math.abs(e.cost - e.kwh * 0.50f) < 0.01, "a fast charge seen late: all of it at the DC rate: " + (e == null ? "none" : e.soc0 + " " + e.cost / e.kwh));
        // free hours stay free
        t.where = "Work"; t.whereRate = 0f;
        e = charge(t, t0 + 5 * day, 40, 60, 7, 0.85f, 0, 0);
        check(e != null && e.cost == 0f && e.wallKwh > e.kwh, "wall: a free place stays free");
    }
}
