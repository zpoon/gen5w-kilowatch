package com.nemesis.kilowatch;

import com.nemesis.kilowatch.core.CarSource;
import java.util.*;

/** stand-in car for the Smart charging simulation: applies the reviewed setters to its own readings */
final class HevSource implements CarSource {
    static final Map<String, Integer> f = new HashMap<String, Integer>();
    static final Map<String, int[]> g = new HashMap<String, int[]>();
    static final List<String> sent = new ArrayList<String>();

    /** the car takes the V2L limit and Utility Mode requests but does nothing with them */
    static boolean deaf;

    /** off-peak hours it leaves unanswered from now on (an EV6 does, in the second it's plugged in) */
    static int ignore;
    /** the last hours it left unanswered */
    static int[] missed;
    /** the same for limits; and the service not there at all */
    static int lost;
    static boolean off;

    String error = "";
    boolean connect() { return !off; }
    public Integer flag(String name) { return f.get(name); }
    public int[] group(String getter) { int[] v = g.get(getter); return v == null ? null : v.clone(); }

    void set(String name, Class<?>[] types, Object[] args) {
        synchronized (f) {
            if (name.equals("setTargetSOC") && lost > 0) { lost--; sent.add("ignored limits"); }
            else if (name.equals("setTargetSOC")) { if ((Integer) args[0] != 255) f.put("TARGET_SOC_SLOW", (Integer) args[0]); if ((Integer) args[1] != 255) f.put("TARGET_SOC_QUICK", (Integer) args[1]); sent.add(name + " " + args[0] + "/" + args[1]); }
            else if (name.equals("setEconomicChargeTime") && ignore > 0) { ignore--; missed = ((int[]) args[0]).clone(); sent.add("ignored " + Arrays.toString((int[]) args[0])); }
            else if (name.equals("setEconomicChargeTime")) { int[] e = (int[]) args[0]; int[] o = g.get("getLastEconomicChargeTime"); int[] n = o.clone(); System.arraycopy(e, 0, n, 0, e.length); g.put("getLastEconomicChargeTime", n); sent.add(name + " " + Arrays.toString(e)); }
            else if (name.equals("setDepartTimeNClimateSet")) { g.put("getLastDepartTimeNClimateSet", ((int[]) args[0]).clone()); sent.add(name + " " + Arrays.toString((int[]) args[0])); }
            else if (name.equals("setV2XDischrgLimSocVal")) { sent.add(name + " " + args[0]); if (!deaf) f.put("CHRG_V2XDISCHRGLIMSOCVAL_SYNC", (Integer) args[0]); }
            else if (name.equals("setUtilModeSet")) { sent.add(name + " " + args[0]); if (deaf) f.put("VCU_UTILMODWRNMSGSTA", 2); else f.put("VCU_UTILMODUSMSTA", (Integer) args[0]); }
            else sent.add("OTHER " + name);
        }
    }

    static String root(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
    }
}
