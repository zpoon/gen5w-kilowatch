package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What sending a plan would change in the car, line by line for the "Send to car?" sheet,
 * and which of the car's setters that takes. Only a setter with a real difference is called.
 */
public final class Changes {
    public static final int LIMITS = 1, CURRENT = 2, OFFPEAK = 4, DEPARTURE = 8, CONDITIONING = 16;

    public static final class Change {
        public final String what, from, to;
        Change(String what, String from, String to) { this.what = what; this.from = from; this.to = to; }
    }

    public final List<Change> list = new ArrayList<Change>();
    public int commands;
    public final ChargePlan car, result;
    /** fields the plan wants but the car doesn't report yet, so they can't be sent */
    public final List<String> skipped = new ArrayList<String>();

    private Changes(ChargePlan car, ChargePlan result) { this.car = car; this.result = result; }

    public static Changes between(ChargePlan car, ChargePlan want) {
        ChargePlan to = car.with(want);
        Changes c = new Changes(car, to);
        if (to.acLimit != car.acLimit) c.add(LIMITS, "AC charge limit", pct(car.acLimit), pct(to.acLimit));
        if (to.dcLimit != car.dcLimit) c.add(LIMITS, "DC charge limit", pct(car.dcLimit), pct(to.dcLimit));
        if ((c.commands & LIMITS) != 0 && (car.acLimit <= 0 || car.dcLimit <= 0)) {
            c.drop(LIMITS, "charge limits (the car hasn't reported both yet)");
        }
        if (to.current != car.current) {
            if (car.current < 0) c.skipped.add("charging current (the car hasn't reported it yet)");
            else c.add(CURRENT, "AC charging current", ChargePlan.CURRENT[car.current], ChargePlan.CURRENT[to.current]);
        }
        if (to.conditioning != car.conditioning && to.conditioning >= 0) {
            if (car.conditioning < 0) c.skipped.add("battery conditioning (the car hasn't reported it yet)");
            else c.add(CONDITIONING, "Battery conditioning", onOff(car.conditioning), onOff(to.conditioning));
        }
        boolean win = !Arrays.equals(to.weekday, car.weekday) || !Arrays.equals(to.weekend, car.weekend);
        if (win && !car.hasOffPeak()) c.skipped.add("off-peak hours (the car hasn't reported them yet)");
        else if (win) {
            if (!Arrays.equals(to.weekday, car.weekday)) c.add(OFFPEAK, "Off-peak, weekdays", window(car.weekday), window(to.weekday));
            if (!Arrays.equals(to.weekend, car.weekend)) c.add(OFFPEAK, "Off-peak, weekends", window(car.weekend), window(to.weekend));
        }
        if (to.offPeakMode != car.offPeakMode) {
            if (!car.hasOffPeak()) c.skipped.add("off-peak option (the car hasn't reported it yet)");
            else c.add(OFFPEAK, "Off-peak option", ChargePlan.modeName(car.offPeakMode), ChargePlan.modeName(to.offPeakMode));
        }
        for (int k = 0; k < 2; k++) {
            if (to.deps[k].same(car.deps[k])) continue;
            if (!car.hasDepartures()) { c.skipped.add("departure " + (k + 1) + " (the car hasn't reported it yet)"); continue; }
            c.add(DEPARTURE, "Departure " + (k + 1), dep(car.deps[k]), dep(to.deps[k]));
        }
        return c;
    }

    private void add(int cmd, String what, String from, String to) {
        list.add(new Change(what, from, to));
        commands |= cmd;
    }

    private void drop(int cmd, String why) {
        commands &= ~cmd;
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).what.contains("charge limit")) list.remove(i);
        skipped.add(why);
    }

    public boolean none() { return commands == 0; }

    static String onOff(int v) { return v == 1 ? "On" : v == 0 ? "Off" : "—"; }

    static String pct(int p) { return p > 0 ? p + "%" : "—"; }

    public static String window(int[] w) {
        return w == null ? "—" : ChargePlan.clock(w[0]) + " – " + ChargePlan.clock(w[1]);
    }

    public static String dep(ChargePlan.Departure d) {
        if (!d.on) return "Off";
        return ChargePlan.clock(d.minutes) + " · " + d.days()
            + (d.climate ? " · climate" + (ChargePlan.tempOk(d.temp) ? " " + ChargePlan.temp(d.temp, ChargePlan.showF) : "") : "")
            + (d.defrost ? " · defrost" : "");
    }

    /** setTargetSOC: "leave this one as it is", as the car's EV app sends for the limit that wasn't changed */
    public static final int KEEP = 255;

    /** the AC and DC limits in the car's own units (0.5 % steps: 200 = 100 %) for setTargetSOC; only one that changes is sent */
    public int[] limitsRaw() {
        return new int[] { result.acLimit == car.acLimit ? KEEP : result.acLimit * 2, result.dcLimit == car.dcLimit ? KEEP : result.dcLimit * 2 };
    }
}
