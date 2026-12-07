import com.nemesis.kilowatch.core.*;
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
    static Fake ac() { return realAc().set("DISPLAY_SOC", 104).set("TARGET_SOC_SLOW", 160).set("TARGET_SOC_QUICK", 180)
        .set("ELECTRIC_DTE", 158); }
    static Fake notCharging(Fake f) { return f.set("CHG_STS", 0).set("OBC_ACPWRDIS", 0).set("CHARGING_INTEGRATED_REM_TIME", 0); }

    public static void main(String[] a) {
        // the bug in 0.1.0: V2L the whole time, driving and charging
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
        check(s.state == Snapshot.State.DC && Math.abs(s.powerKw - 198f) < 0.01, "DC, power 1980 -> 198 kW (0.1 kW guess)");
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
        Sessions.Session e = t.update(Decoder.decode(notCharging(ac()).set("DISPLAY_SOC", 134), 31 * min));
        check(e != null && "ac".equals(e.kind), "a session ends when charging stops");
        check(e != null && Math.abs(e.kwh - 15 / 100f * Decoder.DEFAULT_CAPACITY_KWH) < 0.01, "energy from 52 -> 67 % of 77.4 kWh");
        check(e != null && Math.abs(e.cost - e.kwh * 0.17f) < 0.001, "AC cost at the home rate");
        check(t.history().size() == 1, "logged once");
        Sessions t2 = new Sessions(m);
        check(t2.update(Decoder.decode(notCharging(ac()).set("DISPLAY_SOC", 134), 32 * min)) == null, "no session from one non-charging look");

        Sessions.Session away = t2.away(Decoder.decode(new Fake().set("DISPLAY_SOC", 160), 600 * min));
        check(away != null && away.estimated && away.soc0 == 67f && away.soc1 == 80f, "battery rose while off -> estimated 'away' session");
        check(t2.history().size() == 2, "away session logged");
        Sessions t3 = new Sessions(new Mem());
        check(t3.away(Decoder.decode(new Fake().set("DISPLAY_SOC", 160), 0)) == null, "no last snapshot -> no away session");

        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
