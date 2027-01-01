package com.nemesis.kilowatch.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One reading of the car, decoded. A field the car didn't give (or gave out of range)
 * is NaN / -1 / null, and the screens show a dash for it: never a made-up 0.
 */
public final class Snapshot {
    public enum State { AC, DC, WAITING, DONE, STOPPED, V2L, IDLE, UNPLUGGED, UNKNOWN }

    public long time;
    public State state = State.UNKNOWN;

    public boolean asleep;                 // the car is asleep: every signal reads 0, nothing here is a reading
    public float soc = Float.NaN;          // %
    public int targetAc = -1, targetDc = -1; // %
    public boolean plugged, charging, fast, carOn;
    public float powerKw = Float.NaN;      // charging (or V2L output) power
    public boolean powerEstimated;         // DC: estimated from the level's rise (DcRate), not read
    public int minutesLeft = -1;           // to the target
    public float rangeKm = Float.NaN;      // now
    public float outsideC = Float.NaN;     // outside temperature (climate service)
    public float odoKm = Float.NaN;        // odometer (ODOMETER / 10, in the car's distance unit: TO CHECK)
    public float rangeAtTargetKm = Float.NaN;
    public boolean miles;                  // the car shows miles
    public boolean fahrenheit;             // the car shows °F (Decoder: its own setting, else region, else miles)
    public String tempUnitFrom = "";       // "car", "region" or "distance"
    public float capacityKwh = Float.NaN;  // usable pack size now (PackSize)
    public float capacityNewKwh = Float.NaN;   // when new, if the car says
    public int v2lStopSoc = -1;
    public int v2lMinutesLeft = -1;
    public float climateW = Float.NaN, heaterW = Float.NaN;
    /** power now, as on the car's Electricity use screen: the motors (minus: regen) and the electronics */
    public float driveW = Float.NaN, electronicsW = Float.NaN;

    /** this drive's energy in Wh, in Power's order, the losses last (Drives fills them in); null when the car doesn't give it */
    public float[] driveWh;
    /** Wh out of the battery this drive by the car's own total, which counts whole kWh; NaN when it doesn't say */
    public float batteryWh = Float.NaN;
    /** each motor's own total as read, and its power now in W: for a total that has stopped at its top (Drives) */
    public int[] motorWh;
    public float[] motorW;
    /** Wh braking gave back, as the car counts it; NaN when it doesn't say */
    public float regenWh = Float.NaN;

    /** battery care: heating and cooling the battery together; NaN when neither is known */
    public float batteryCareW() {
        return Float.isNaN(heaterW) ? coolW : Float.isNaN(coolW) ? heaterW : heaterW + coolW;
    }

    /** everything the car uses now (minus: more comes back than is used); NaN when any part isn't known */
    public float usingW() { return driveW + climateW + batteryCareW() + electronicsW; }
    public boolean utility;                // utility mode is on
    public int utilityState, utilityWarn;  // CarPower.OFF/ON (0: not reported); CarPower.REFUSED after a refused try
    public boolean conditioning;           // the setting (EV settings › Battery conditioning)
    public boolean derated;                // the car says it's holding the charging power back (BCM_VCMS_CHGPWRDERATING != 0, while charging)
    public int portDoor;                   // the charge port door: 1 open, 2 closed (BCM_CDM_STATE, as the car's telematics app reads it), 0 not known
    public boolean park;                   // in Park (the system service's getGearPStatus, MICOM_GEAR_P = 1)
    public int condActive = -1;            // the car's indicator: 1 conditioning now, 0 not, -1 unknown
    public int battTempC = Integer.MIN_VALUE;   // lowest battery cell temperature, whole C; MIN_VALUE unknown
    public float coolW = Float.NaN;        // battery cooling (climate compressor) power
    public int condFail = -1;              // BMS_BATTCONDFAILPOPUP as read (meanings not known yet)
    public int alarmCode;

    /** every raw signal as read, for the Signals page and the log */
    public final Map<String, Integer> raw = new LinkedHashMap<String, Integer>();
    public final Map<String, int[]> groups = new LinkedHashMap<String, int[]>();

    public boolean atTarget() {
        int target = fast ? targetDc : targetAc;
        return target > 0 && soc >= target;
    }

    public float targetForState() {
        if (state == State.V2L) return v2lStopSoc;
        return fast ? targetDc : targetAc;
    }
}
