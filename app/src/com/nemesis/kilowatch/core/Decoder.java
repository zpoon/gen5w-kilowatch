package com.nemesis.kilowatch.core;

/**
 * Raw EV signals to numbers a person reads.
 *
 * KNOWN (from HMG-API's map and the stock apps): DISPLAY_SOC is half-percent steps.
 * PROVISIONAL (marked "TO CHECK"): every other scaling and every state rule below is a
 * best guess from the signal names and the stock EV app's code, until the EV data dump
 * from a parked, an AC-charging and a DC-charging car confirms it. The Signals page
 * shows every raw value next to its decoded one so a wrong guess is easy to spot, and
 * all of them live in this one file.
 */
public final class Decoder {
    private Decoder() {}

    public static final float DEFAULT_CAPACITY_KWH = 77.4f; // 2023 Ioniq 5 long range, usable

    public static Snapshot decode(CarSource car, long now) {
        Snapshot s = new Snapshot();
        s.time = now;
        for (String f : Signals.FLAGS) {
            if (Signals.forbidden(f)) continue;
            Integer v = car.flag(f);
            if (v != null) s.raw.put(f, v);
        }
        for (String g : Signals.GROUPS) {
            int[] v = car.group(g);
            if (v != null) s.groups.put(g, v);
        }

        int soc2 = get(s, "DISPLAY_SOC");
        if (soc2 >= 0 && soc2 <= 200) s.soc = soc2 / 2f;

        s.targetAc = percent(get(s, "TARGET_SOC_SLOW"));      // TO CHECK: % or half-%
        s.targetDc = percent(get(s, "TARGET_SOC_QUICK"));     // TO CHECK

        int cap = get(s, "BMS_EVENERGYCAPA");                 // TO CHECK: kWh, 0.1 kWh or Wh
        s.capacityKwh = sane(cap, 30, 130) ? cap : sane(cap, 300, 1300) ? cap / 10f : Float.NaN;

        int inlet = Math.max(get(s, "OBC_CHRGINLETTYP"), get(s, "VCMS_CHRGINLETTYP")); // TO CHECK: 0 = nothing in
        s.plugged = inlet > 0;
        s.fast = get(s, "FAST_CHARGING") > 0;                 // TO CHECK
        int cs = get(s, "CHARGE_STATE");                      // TO CHECK: non-zero while charging
        s.charging = s.plugged && cs > 0;
        s.carOn = get(s, "EV_RDY") > 0 || get(s, "VCU_RDY") > 0;

        int mins = get(s, "CHARGING_INTEGRATED_REM_TIME");    // TO CHECK: minutes
        if (s.fast) {
            int q = get(s, "VCRM_QCHCHRGRMNTIMEVALCUSTOM");
            if (q > 0) mins = q;
        }
        s.minutesLeft = sane(mins, 1, 6000) ? mins : -1;

        int dcPower = get(s, "VCRM_QCKCHRGPWR_CUSTOM");       // TO CHECK: kW or 0.1 kW
        if (s.fast && dcPower > 0) s.powerKw = dcPower > 400 ? dcPower / 10f : dcPower;
        // AC power: not known which signal carries it yet (the dump will tell); left as a dash

        s.miles = get(s, "TRIP_UNIT") == 1;                   // TO CHECK: 0 km, 1 mi
        s.rangeKm = range(get(s, "ELECTRIC_DTE"), s.miles);
        s.rangeAtTargetKm = range(get(s, s.fast ? "DTE_QUICK_CHARGER_SOC" : "DTE_SLOW_CHARGER_SOC"), s.miles);

        boolean v2l = get(s, "VCMS_V2LMODE") > 0;             // TO CHECK
        s.v2lStopSoc = percent(get(s, "CHRG_V2XDISCHRGLIMSOCVAL_SYNC"));
        int vm = get(s, "VCMS_V2L_EST_DISCHG_RMNTIME");
        s.v2lMinutesLeft = sane(vm, 1, 6000) ? vm : -1;

        s.climateW = watts(get(s, "DATC_CLMTPWRCNSMPTN_W"));
        s.heaterW = watts(get(s, "XEV_BATHEATPWRMONCON_W"));
        s.lowVoltW = watts(get(s, "LDC_LOADPWRSUMVAL"));
        s.conditioning = get(s, "EV_BATTERYCONDITIONING") == 2; // HMG-API: 1 off, 2 on (the setting)
        s.stopCode = Math.max(0, get(s, "VCMS_CHGSTOP_STA"));
        s.alarmCode = Math.max(0, get(s, "VCMS_CHGALARM_STA"));

        s.state = classify(s, v2l, get(s, "OBC_CHG_FINISHED") > 0);
        return s;
    }

    static Snapshot.State classify(Snapshot s, boolean v2l, boolean finished) {
        if (v2l) return Snapshot.State.V2L;
        if (s.plugged) {
            if (s.charging) return s.fast ? Snapshot.State.DC : Snapshot.State.AC;
            float target = s.fast ? s.targetDc : s.targetAc;
            if (finished || (!Float.isNaN(s.soc) && target > 0 && s.soc >= target - 0.5f)) return Snapshot.State.DONE;
            if (s.stopCode > 0 || s.alarmCode > 0) return Snapshot.State.STOPPED;
            return Snapshot.State.WAITING;
        }
        if (!Float.isNaN(s.climateW) && s.climateW >= 500) return Snapshot.State.IDLE;
        return Snapshot.State.UNPLUGGED;
    }

    static int get(Snapshot s, String name) {
        Integer v = s.raw.get(name);
        return v == null ? -1 : v;
    }

    /** a limit in % (50-100), whether the car gives % or half-% steps */
    static int percent(int raw) {
        if (raw >= 1 && raw <= 100) return raw;
        if (raw > 100 && raw <= 200 && raw % 2 == 0) return raw / 2;
        return -1;
    }

    static float range(int raw, boolean miles) {
        if (!sane(raw, 0, 1500)) return Float.NaN;
        return miles ? raw * 1.609344f : raw;
    }

    static float watts(int raw) {
        return sane(raw, 0, 20000) ? raw : Float.NaN;
    }

    static boolean sane(int v, int lo, int hi) {
        return v >= lo && v <= hi;
    }
}
