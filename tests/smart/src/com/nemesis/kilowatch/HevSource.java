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

    static boolean ignoreHours, wrongStart, singleWindow, startAcInstead;
    static int[] scheduleReply;
    /** off-peak hours it leaves unanswered from now on (an EV6 does, in the second it's plugged in) */
    static int ignore;

    String error = "";
    boolean connect() { return true; }
    public Integer flag(String name) { return f.get(name); }
    public int[] group(String getter) { int[] v = g.get(getter); return v == null ? null : v.clone(); }

    void set(String name, Class<?>[] types, Object[] args) {
        synchronized (f) {
            if (name.equals("setTargetSOC")) { if ((Integer) args[0] != 255) f.put("TARGET_SOC_SLOW", (Integer) args[0]); if ((Integer) args[1] != 255) f.put("TARGET_SOC_QUICK", (Integer) args[1]); sent.add(name + " " + args[0] + "/" + args[1]); }
            else if (name.equals("setVCMSCurrent")) {
                sent.add(name + " " + args[0]);
                f.put("VCMS_CHGINCURRMODSTA", (Integer) args[0] + 1);
            }
            else if (name.equals("setEconomicChargeTime") && ignore > 0) { ignore--; sent.add("ignored " + Arrays.toString((int[]) args[0])); }
            else if (name.equals("setEconomicChargeTime") && startAcInstead) {
                startAcInstead = false;
                f.put("CHG_STS", 1);
                sent.add(name + " ignored on plug-in");
            }
            else if (name.equals("setEconomicChargeTime") && ignoreHours) sent.add(name + " ignored");
            else if (name.equals("setEconomicChargeTime")) {
                int[] e = (int[]) args[0];
                int[] n = g.get("getLastEconomicChargeTime").clone();
                System.arraycopy(e, 0, n, 0, e.length);
                if (wrongStart && e[8] == 3) n[0] = (n[0] + 1) % 24;
                if (singleWindow) {
                    // Observed on Saturday: second window stays zero, the projected
                    // session stores minutes at 5 (start) and 2 (end).
                    Arrays.fill(n, 4, 8, 0);
                    g.put("getRealSchedInfo", e[8] == 3
                        ? scheduleReply != null ? scheduleReply.clone() : new int[] {0,e[0],10*e[3],0,e[2],10*e[1],87,0,1}
                        : new int[] {7,31,63,7,31,63,87,0,1});
                }
                g.put("getLastEconomicChargeTime", n);
                sent.add(name + " " + Arrays.toString(e));
            }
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
