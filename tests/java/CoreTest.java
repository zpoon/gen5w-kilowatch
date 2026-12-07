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
    static Fake ac() { return new Fake().set("DISPLAY_SOC", 104).set("TARGET_SOC_SLOW", 160).set("TARGET_SOC_QUICK", 90)
        .set("OBC_CHRGINLETTYP", 1).set("CHARGE_STATE", 1).set("ELECTRIC_DTE", 158).set("TRIP_UNIT", 1).set("EV_RDY", 1); }

    public static void main(String[] a) {
        Snapshot s = Decoder.decode(ac(), 0);
        check(s.soc == 52f, "DISPLAY_SOC half steps: 104 -> 52 %");
        check(s.targetAc == 80, "AC limit given in half steps: 160 -> 80 %");
        check(s.targetDc == 90, "DC limit given in %: 90 -> 90 %");
        check(s.state == Snapshot.State.AC, "plugged + charging, not fast -> AC");
        check(Math.abs(s.rangeKm - 158 * 1.609344f) < 0.01, "range in miles converted to km");
        check(Float.isNaN(s.powerKw), "AC power unknown -> NaN (a dash), not 0");

        Fake dc = ac().set("FAST_CHARGING", 1).set("VCRM_QCKCHRGPWR_CUSTOM", 1980);
        s = Decoder.decode(dc, 0);
        check(s.state == Snapshot.State.DC && Math.abs(s.powerKw - 198f) < 0.01, "DC, power 1980 -> 198 kW (0.1 kW guess)");

        s = Decoder.decode(ac().set("CHARGE_STATE", 0).set("DISPLAY_SOC", 160), 0);
        check(s.state == Snapshot.State.DONE, "plugged, not charging, at the limit -> DONE");
        s = Decoder.decode(ac().set("CHARGE_STATE", 0), 0);
        check(s.state == Snapshot.State.WAITING, "plugged, not charging, below the limit -> WAITING");
        s = Decoder.decode(ac().set("CHARGE_STATE", 0).set("VCMS_CHGSTOP_STA", 3), 0);
        check(s.state == Snapshot.State.STOPPED, "stop code while below the limit -> STOPPED");
        s = Decoder.decode(ac().set("VCMS_V2LMODE", 1).set("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", 20), 0);
        check(s.state == Snapshot.State.V2L && s.v2lStopSoc == 20, "V2L mode -> V2L, stops at 20 %");
        s = Decoder.decode(new Fake().set("DISPLAY_SOC", 100).set("DATC_CLMTPWRCNSMPTN_W", 1700), 0);
        check(s.state == Snapshot.State.IDLE, "not plugged, climate 1.7 kW -> IDLE");
        s = Decoder.decode(new Fake().set("DISPLAY_SOC", 100), 0);
        check(s.state == Snapshot.State.UNPLUGGED, "not plugged -> UNPLUGGED");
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
        Sessions.Session e = t.update(Decoder.decode(ac().set("CHARGE_STATE", 0).set("DISPLAY_SOC", 134), 31 * min));
        check(e != null && "ac".equals(e.kind), "a session ends when charging stops");
        check(e != null && Math.abs(e.kwh - 15 / 100f * Decoder.DEFAULT_CAPACITY_KWH) < 0.01, "energy from 52 -> 67 % of 77.4 kWh");
        check(e != null && Math.abs(e.cost - e.kwh * 0.17f) < 0.001, "AC cost at the home rate");
        check(t.history().size() == 1, "logged once");
        Sessions t2 = new Sessions(m);
        check(t2.update(Decoder.decode(ac().set("CHARGE_STATE", 0).set("DISPLAY_SOC", 134), 32 * min)) == null, "no session from one non-charging look");

        Sessions.Session away = t2.away(Decoder.decode(new Fake().set("DISPLAY_SOC", 160), 600 * min));
        check(away != null && away.estimated && away.soc0 == 67f && away.soc1 == 80f, "battery rose while off -> estimated 'away' session");
        check(t2.history().size() == 2, "away session logged");
        Sessions t3 = new Sessions(new Mem());
        check(t3.away(Decoder.decode(new Fake().set("DISPLAY_SOC", 160), 0)) == null, "no last snapshot -> no away session");

        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
