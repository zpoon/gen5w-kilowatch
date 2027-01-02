package com.nemesis.kilowatch.core;

/**
 * Raw EV signals to numbers a person reads.
 *
 * KNOWN (from HMG-API's map and the stock apps): DISPLAY_SOC is half-percent steps.
 * SEEN on a car (Ioniq 5 US 260903, driving then Level 2 AC, 2026-12-07): the plug, charging,
 * AC power, time left, limits, unit and V2L rules below say what changed in that log.
 * PROVISIONAL (marked "TO CHECK"): every other scaling and every state rule below is a
 * best guess from the signal names and the stock EV app's code, until the EV data dump
 * from a parked, an AC-charging and a DC-charging car confirms it. The Signals page
 * shows every raw value next to its decoded one so a wrong guess is easy to spot, and
 * all of them live in this one file.
 */
public final class Decoder {
    private Decoder() {}

    public static final float DEFAULT_CAPACITY_KWH = 77.4f; // 2023 Ioniq 5 long range, usable

    /** which of the car's two sources for the charge port door counts: 0 the first, 1 the second, only when just that one says open or closed (1 or 2) */
    public static int door(Integer first, Integer second) {
        boolean a = first != null && (first == 1 || first == 2), b = second != null && (second == 1 || second == 2);
        return !a && (b || first == null) ? 1 : 0;
    }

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
        // 0 is what it reads before the car has said anything: with the head unit woken by its timer and
        // the car asleep, every signal stayed 0 for minutes, and the drive after it looked like a charge from
        // 0 % (2026-12-22). A battery really at 0 % shows again from 0.5 %.
        if (soc2 > 0 && soc2 <= 200) s.soc = soc2 / 2f;
        s.asleep = soc2 == 0 && Integer.valueOf(0).equals(s.raw.get("ODOMETER"));

        s.targetAc = percent(get(s, "TARGET_SOC_SLOW"));      // 200 on a car set to 100 %: half steps
        s.targetDc = percent(get(s, "TARGET_SOC_QUICK"));

        // 38700 on a 77.4 kWh Ioniq 5 (2023 SEL): 2 Wh steps. TO CHECK on a second car.
        int cap = get(s, "BMS_EVENERGYCAPA");
        s.capacityKwh = sane(cap, 30, 130) ? cap : sane(cap, 300, 1300) ? cap / 10f
            : sane(cap, 15000, 65000) ? cap / 500f : Float.NaN;
        // that's the size when new: 77.4 on an EV6 whose OBD app says about 65 (owner report, 2026-12-22)
        s.capacityRead = !Float.isNaN(s.capacityKwh);
        if (!s.capacityRead) s.capacityKwh = CarKind.newKwh();   // a Niro EV gives 0
        s.capacityNewKwh = s.capacityKwh;
        PackSize.seen(get(s, "HS_BMS_SOH"));
        s.capacityKwh = PackSize.usable(s.capacityNewKwh);

        // Plugged in and charging, from an Ioniq 5 US 260903 log (Level 2 AC, 2026-12-07):
        // at plug-in STD_CHA 0 -> 1, then CHG_STS 0 -> 1 and OBC_ACPWRDIS ramping to 66.
        // CHARGE_STATE (10) and both inlet types (255, 5) stayed the same driving and charging,
        // so they say nothing about the plug.
        s.fast = get(s, "FAST_CHARGING") > 0;                 // TO CHECK on a DC charger
        s.plugged = get(s, "STD_CHA") > 0 || get(s, "STD_CHA_120V") > 0 || s.fast;
        int acPower = get(s, "OBC_ACPWRDIS");                 // 255 no value (a Niro EV read as 25.5 kW all through); 0.1 kW: 66 = 6.6 kW on a 6.6 kW wallbox
        s.charging = get(s, "CHG_STS") > 0 || (s.plugged && sane(acPower, 1, 254));
        if (s.charging) s.plugged = true;
        s.carOn = get(s, "EV_RDY") > 0;                       // 1 driving, 0 once charging; VCU_RDY stayed 1

        int mins = get(s, "CHARGING_INTEGRATED_REM_TIME");    // minutes: 45 at 95.5 % -> 100 % on 6.6 kW
        if (s.fast) {
            int q = get(s, "VCRM_QCHCHRGRMNTIMEVALCUSTOM");   // TO CHECK: also changes while driving
            if (q > 0) mins = q;
        }
        s.minutesLeft = s.charging && sane(mins, 1, 6000) ? mins : -1;

        // DC: no live power reading in the EV service (VCRM_QCKCHRGPWR_CUSTOM didn't follow a real
        // fast charge, 2026-12-21; still logged). Monitor fills it in from the level's rise (DcRate).
        if (!s.fast && s.charging && sane(acPower, 0, 254)) {
            s.powerKw = acPower / 10f;
        }
        // DC: the charger's power from the telematics CAN service, as the car's telematics app
        // reports it (ChargeInfo). When it isn't there, Monitor estimates it (DcRate).
        if (s.fast && s.charging) s.powerKw = dcPower(get(s, "HS_CCM_EVSEMAINSPWR"), get(s, "HS_VCMS_EVSEPWRDIS"));
        s.derated = s.charging && get(s, "BCM_VCMS_CHGPWRDERATING") > 0;

        s.miles = get(s, "TRIP_UNIT") == 2;                   // 2 on a US car showing miles; TO CHECK which is km
        s.rangeKm = range(get(s, "ELECTRIC_DTE"), s.miles);
        if (s.rangeKm == 0 && s.soc > 5) s.rangeKm = Float.NaN;   // 0 for a moment as the car goes on or off (two owners' logs): not read
        s.odoKm = odometer(get(s, "ODOMETER"));
        Integer out = s.raw.get("DATC_OUTSIDE_TEMP");
        s.outsideC = out != null && sane(out, -399, 550)   // -40 is no reading (an owner's car gave nothing else)
             ? out / 10f : Float.NaN;
        // °C or °F: the climate service's setting (1 C, 2 F), else the region, else the distance unit
        int tu = get(s, "DATC_TEMP_UNIT"), us = get(s, "HU_REGION_US");
        if (tu == 1 || tu == 2) { s.fahrenheit = tu == 2; s.tempUnitFrom = "car"; }
        else if (us == 0 || us == 1) { s.fahrenheit = us == 1; s.tempUnitFrom = "region"; }
        else { s.fahrenheit = s.miles; s.tempUnitFrom = "distance"; }
        ChargePlan.showF = s.fahrenheit;
        // ELECTRIC_DTE read 0 for 3 s at 95 % (17:14:13 in the log): a blip, not an empty battery
        if (s.rangeKm == 0 && !(s.soc < 5)) s.rangeKm = Float.NaN;
        // 460 at 100 % while ELECTRIC_DTE said 270 mi at 97 %: km whatever the unit. TO CHECK
        s.rangeAtTargetKm = range(get(s, s.fast ? "DTE_QUICK_CHARGER_SOC" : "DTE_SLOW_CHARGER_SOC"), false);

        boolean older = s.raw.containsKey("HEV_CANDB_GEN") && CarKind.older(get(s, "HEV_CANDB_GEN"));
        // No range of its own there (65535), only at the limits: 450 km at 100 %, 404 at 90 %, so the same for each percent
        if (older && get(s, "ELECTRIC_DTE") == 65535 && !Float.isNaN(s.soc)) {
            int at = s.targetDc > 0 ? get(s, "DTE_QUICK_CHARGER_SOC") : -1, limit = s.targetDc;
            if (!sane(at, 1, 1022)) { at = s.targetAc > 0 ? get(s, "DTE_SLOW_CHARGER_SOC") : -1; limit = s.targetAc; }
            if (sane(at, 1, 1022)) s.rangeKm = at * s.soc / limit;
        }

        // VCMS_V2LMODE was 1 the whole time (driving and charging), so it isn't "V2L on".
        // Nor are its estimates of time and range: an Ioniq 6 gives them with V2L off (#71). The car's own EV app
        // starts a V2L entry in its log when the charging status is 9 (V2L) or 11 (V2G). TO CHECK with V2L on.
        int vm = get(s, "VCMS_V2L_EST_DISCHG_RMNTIME");
        int vr = get(s, "VCU_DTE_V2L_VAL");
        int status = s.raw.containsKey("VCMS_CHGALARM_STA") ? get(s, "VCMS_CHGALARM_STA") : -1;
        boolean v2l = !s.charging && (status >= 0 ? status == 9 || status == 11 : !s.carOn && (sane(vm, 1, 6000) || sane(vr, 1, 1500)));
        // 40 on a car whose other limits come in half steps: 20 % (the car's lowest V2L limit). TO CHECK
        int vs = get(s, "CHRG_V2XDISCHRGLIMSOCVAL_SYNC");
        s.v2lStopSoc = sane(vs, 2, 200) && vs % 2 == 0 ? vs / 2 : -1;
        s.v2lMinutesLeft = sane(vm, 1, 6000) ? vm : -1;

        // power now, with the steps the car's own Electricity use screen takes (HKMC_TAppEV3, the method that
        // fills ElectricPowerData, cars of data generation 2 on). Climate 20 W: checked against the car's own
        // energy counter (DATC_CLMTPWRSUM_W) in four logs, 19.6 to 20.1 W. The others: TO CHECK on a car
        boolean gen2 = get(s, "HEV_CANDB_GEN") >= 2;
        s.climateW = watts(get(s, "DATC_CLMTPWRCNSMPTN_W"), 20, 1000);
        s.heaterW = watts(get(s, "XEV_BATHEATPWRMONCON_W"), 100, 254);
        s.electronicsW = gen2 ? watts(get(s, "PWR_OTHER_ECU"), 10, 1000) : Float.NaN;
        int m1 = get(s, "MCU_MG1PWRAVNKWVAL"), m2 = get(s, "MCU_MG2PWRAVNKWVAL");
        if (gen2 && (sane(m1, 0, 1023) || sane(m2, 0, 1023))) s.driveW = (motor(m1) + motor(m2)) * 1000f;
        // this drive's totals in Wh, from the same method; the car starts them again when it's switched on
        int c1 = get(s, "DATC_CLMTPWRSUM_W"), e1 = get(s, "LDC_LOADPWRSUMVAL"), h1 = get(s, "XEV_BATHEATPWRSUM_WH"), h2 = get(s, "DATC_BATTERYPOWSUM_WH");
        int w1 = get(s, "MCU_MG1MOTPOWER_WH"), w2 = get(s, "MCU_MG2MOTPOWER_WH");
        if (gen2 && sane(c1, 0, 65534) && sane(e1, 0, 65534) && (sane(w1, 0, 65534) || sane(w2, 0, 65534)))
            s.driveWh = new float[] { motorWh(w1) + motorWh(w2), c1, e1 * 10f, (sane(h1, 0, 254) ? h1 * 100f : 0) + (sane(h2, 0, 65534) ? h2 : 0), 0 };
        // all that left the battery, losses included, net of regen: tenths of a kWh, in whole kWh, cut off (an owner's log, 2026-12-27)
        int bat = get(s, "XEV_BATPWRSUM_KWH");
        s.batteryWh = sane(bat, 0, 2000) ? bat * 100f : Float.NaN;
        // each motor's own count of what braking gave back (HKMC_TAppService reads the same two, 65535 as none). The car's EV
        // app takes the totals above as they come on these cars, with a sign, so they are net of this: an owner's 48 minutes,
        // 2026-12-27, 7.5 kWh by the totals, 8.0 by the live power with its minus, 9.3 without
        if (s.driveWh != null) { s.motorWh = new int[] { w1, w2 }; s.motorW = new float[] { motor(m1) * 1000f, motor(m2) * 1000f }; }
        int g1 = get(s, "MCU_MG1GENPOWER_WH"), g2 = get(s, "MCU_MG2GENPOWER_WH");
        if (gen2 && (sane(g1, 0, 65534) || sane(g2, 0, 65534))) s.regenWh = (sane(g1, 0, 65534) ? g1 : 0) + (sane(g2, 0, 65534) ? g2 : 0);
        if (older) olderEnergy(s);
        s.conditioning = get(s, "EV_BATTERYCONDITIONING") == 2; // HMG-API: 1 off, 2 on (the setting)
        s.utilityState = Math.max(0, get(s, "VCU_UTILMODUSMSTA"));
        s.utilityWarn = Math.max(0, get(s, "VCU_UTILMODWRNMSGSTA"));
        s.utility = s.utilityState == CarPower.ON;
        s.park = get(s, "MICOM_GEAR_P") == 1;
        int door = get(s, "BCM_CDM_STATE");
        s.portDoor = door == 1 || door == 2 ? door : 0;
        // conditioning status (read only). The indicator: 0 off, 1 active (the car's EV app and
        // Launchpad's tests). The temperature: the cluster's XEV_MIN_BATT_TEMP, whole C.
        int ind = get(s, "BCM_BATTCONDINDSTA");
        s.condActive = ind == 0 || ind == 1 ? ind : -1;
        int bt = get(s, "XEV_MIN_BATT_TEMP");
        if (s.raw.containsKey("XEV_MIN_BATT_TEMP") && bt >= -40 && bt <= 60) s.battTempC = bt;
        s.coolW = watts(get(s, "DATC_BATTERYCOMPPWRCON_W"), 20, 1000);
        s.condFail = s.raw.containsKey("BMS_BATTCONDFAILPOPUP") ? get(s, "BMS_BATTCONDFAILPOPUP") : -1;
        // VCMS_CHGSTOP_STA isn't why a charge stopped: at 1 the car offers its Stop button (notes/vehicle-commands.md). In the log only.
        // VCMS_CHGALARM_STA went 0 -> 2 -> 8 on a normal AC start: a status, not a fault. Shown raw only.
        s.alarmCode = get(s, "ALRAM_QUCKCHAR_FAIL") > 0 ? get(s, "ALRAM_QUCKCHAR_FAIL") : 0;

        s.state = classify(s, v2l, get(s, "OBC_CHG_FINISHED") > 0);
        return s;
    }

    static Snapshot.State classify(Snapshot s, boolean v2l, boolean finished) {
        if (v2l) return Snapshot.State.V2L;
        if (s.plugged) {
            if (s.charging) return s.fast ? Snapshot.State.DC : Snapshot.State.AC;
            float target = s.fast ? s.targetDc : s.targetAc;
            if (finished || (!Float.isNaN(s.soc) && target > 0 && s.soc >= target - 0.5f)) return Snapshot.State.DONE;
            if (s.alarmCode > 0) return Snapshot.State.STOPPED;
            return Snapshot.State.WAITING;
        }
        // "using power while parked": not while the car is ready to drive (the log's driving part). TO CHECK
        if (!s.carOn && !Float.isNaN(s.climateW) && s.climateW >= 100) return Snapshot.State.IDLE;
        return Snapshot.State.UNPLUGGED;
    }

    /**
     * DC power in kW from the telematics service's two charger readings (x100 of its numbers):
     * mains power, else EVSE power when that's 0, as the car's telematics app takes them. Its unit
     * is TO CHECK: kW is assumed; a number too big for kW is taken as W. NaN when neither is there.
     */
    public static float dcPower(int mainsX100, int evseX100) {
        int v = mainsX100 > 0 ? mainsX100 : evseX100;
        if (v <= 0) return Float.NaN;
        float kw = v / 100f;
        if (kw > 400) kw /= 1000f;   // watts
        return kw >= 0.5f && kw <= 400 ? kw : Float.NaN;
    }

    static int get(Snapshot s, String name) {
        Integer v = s.raw.get(name);
        return v == null ? -1 : v;
    }

    /**
     * A charge limit as the car reports it: 0.5 % steps (200 = 100 %; the service copies the byte setTargetSOC
     * sends), so 100 is 50 %, not 100 % (read that way, a 50 % limit showed as 100 %). An odd value (a half percent) rounds down.
     */
    public static int percent(int raw) {
        return raw >= 2 && raw <= 200 ? raw / 2 : -1;   // under 50 % too: the car's screen doesn't offer those, another app may have set one
    }

    /**
     * ODOMETER: tenths of a km, whatever unit the car shows. The car's EV app divides it by 10
     * and turns a distance from it into miles only for a car showing miles (its utils.j.b(F, 2):
     * × 0.6214). 0 is "not known". (Until 2026-12-18 it was taken to be in the shown unit, so a
     * car showing miles read 1.609× too high; Sessions.scaleOdometer corrects what was logged.)
     */
    static float odometer(int raw) {
        if (!sane(raw, 1, 20000000)) return Float.NaN;
        return raw / 10f;
    }

    /**
     * Where the energy goes on a car of an older data generation, as the car's own Electricity use screen has it (HKMC_TAppEV3, the
     * method that fills ElectricPowerData, its branch for generations under 2). Cooling the battery stays in climate, which the car counts it in:
     * taken out, as that screen does, climate could go down by itself, and Drives takes that for a new drive. TO CHECK on a car.
     */
    private static void olderEnergy(Snapshot s) {
        int[] e = s.groups.get("getLastEconomicChargeTime"), h = s.groups.get("getDrivingHistory"), c = s.groups.get("getCO2Rdc");
        int drive = s.raw.containsKey("MOTER_PWR_AVN") ? get(s, "MOTER_PWR_AVN") : -1, ac = s.raw.containsKey("PWR_E_COMPRESSOR") ? get(s, "PWR_E_COMPRESSOR") : -1;
        int heat = e != null && e.length > 10 ? e[10] : -1, other = get(s, "PWR_OTHER_ECU");   // in with the off-peak hours: tens of W
        if (sane(drive, 0, 1023) && sane(ac, 0, 1000) && sane(heat, 0, 1000) && sane(other, 0, 1000)) {
            s.driveW = motor(drive) * 1000f;
            s.climateW = (ac + heat) * 10f;
            s.electronicsW = other * 10f;
            s.heaterW = c != null && c.length > 2 && sane(c[2], 0, 1000) ? c[2] * 10f : 0;
        }
        if (h == null || h.length < 4) return;
        for (int i = 0; i < 4; i++) if (!sane(h[i], 0, 65534)) return;
        s.driveWh = new float[] { h[0] - h[1], h[2], h[3] * 10f, c != null && c.length > 3 && sane(c[3], 0, 6000) ? c[3] * 10f : 0, 0 };
        s.regenWh = h[1];
    }

    static float range(int raw, boolean miles) {
        if (!sane(raw, 0, 1500)) return Float.NaN;
        return miles ? raw * 1.609344f : raw;
    }

    /** a power reading in steps of so many watts; NaN when it's missing or a "no value" code */
    static float watts(int raw, int step, int max) {
        return sane(raw, 0, max) ? raw * (float) step : Float.NaN;
    }

    /** one motor's power in kW: ten bits with a sign, minus = regen; above that no value (a car without that motor) */
    static int motor(int raw) {
        return !sane(raw, 0, 1023) ? 0 : raw >= 512 ? raw - 1024 : raw;
    }

    /** one motor's energy this drive in Wh: sixteen bits with a sign; 65535 no value */
    static int motorWh(int raw) {
        return !sane(raw, 0, 65534) ? 0 : raw >= 32768 ? raw - 65536 : raw;
    }

    static boolean sane(int v, int lo, int hi) {
        return v >= lo && v <= hi;
    }
}
