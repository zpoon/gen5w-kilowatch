package com.nemesis.kilowatch.core;

import java.util.Arrays;
import java.util.TimeZone;

/** Read-only comparison of the saved plan and one vehicle sample. */
public final class PlanStatus {
    public enum Hours { NONE, UNKNOWN, SAVED, CONFIRMED, DIFFERENT }
    public final Hours hours;
    public final boolean configuredChanged, limitChanged, waiting, hold, earlyCharge, offPeakWait;
    public final int[] effective, expected;
    public final int limit, plannedLimit;
    public final long start;

    public PlanStatus(Snapshot s, Tonight t, JustInTime.Plan plan) {
        hold = t != null && t.holdUntil > 0;
        start = plan != null && !hold ? plan.start : -1;
        expected = hold ? DepartureSchedule.holdWindow(t.holdUntil, TimeZone.getDefault())
            : plan != null ? new int[] {plan.startMin, plan.endMin} : null;
        limit = s == null || s.fast || s.asleep || s.state == Snapshot.State.V2L ? -1 : s.targetAc;
        plannedLimit = t == null ? -1 : t.target;
        limitChanged = plannedLimit > 0 && limit > 0 && plannedLimit != limit;
        effective = s == null ? null : ChargePlan.sessionTimes(s.groups.get("getRealSchedInfo"));
        ChargePlan car = s == null || s.asleep || s.fast ? null : ChargePlan.fromCar(s);
        // An effective schedule may shift without the driver editing their settings.
        // Only valid changes to the saved hours count as a manual override.
        configuredChanged = expected != null && car != null && car.hasOffPeak()
            && car.offPeakMode >= 0 && car.offPeakMode <= 3
            && (car.offPeakMode != ChargePlan.MODE_ONLY
                || valid(car.weekday) && !Arrays.equals(expected, car.weekday)
                || valid(car.weekend) && !empty(car.weekend) && !Arrays.equals(expected, car.weekend));
        if (expected == null) hours = Hours.NONE;
        else if (car == null || !car.hasOffPeak() || car.offPeakMode < 0 || car.offPeakMode > 3)
            hours = Hours.UNKNOWN;
        else if (configuredChanged) hours = Hours.DIFFERENT;
        else if (!valid(car.weekday) || !valid(car.weekend)) hours = Hours.UNKNOWN;
        else if (Arrays.equals(expected, effective)) hours = Hours.CONFIRMED;
        else if (Arrays.equals(expected, car.weekend) || empty(car.weekend)) hours = Hours.SAVED;
        else hours = Hours.UNKNOWN;
        boolean scheduled = hours == Hours.CONFIRMED || hours == Hours.SAVED;
        boolean before = scheduled && s.plugged && limit > 0 && !s.atTarget()
            && s.state != Snapshot.State.V2L
            && (hold ? s.time < t.holdUntil && !Tonight.inside(expected, JustInTime.minuteOfDay(s.time, TimeZone.getDefault()))
                     : s.time < start);
        offPeakWait = !before && car != null && car.offPeakMode == ChargePlan.MODE_ONLY && effective != null
            && s.plugged && !s.charging && !s.atTarget() && s.state != Snapshot.State.V2L
            && !Tonight.inside(effective, JustInTime.minuteOfDay(s.time, TimeZone.getDefault()));
        waiting = before && !s.charging;
        earlyCharge = before && s.charging;
    }

    private static boolean valid(int[] w) { return w != null && w[0] >= 0 && w[1] >= 0; }

    public static boolean empty(int[] w) {
        return w != null && w[0] == 0 && w[1] == 0;
    }

    /** When the saved timeline no longer applies, show the current vehicle schedule instead. */
    public boolean useCarSchedule() { return hours == Hours.DIFFERENT || earlyCharge; }
}
