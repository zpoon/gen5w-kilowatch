package com.nemesis.kilowatch.core;

import java.util.Locale;

/**
 * The car's status as JSON, for the remote page, its /api/status and Home Assistant (MQTT).
 * Only decoded charging values: no raw signals, no location, nothing that names the car.
 */
public final class StatusJson {
    private StatusJson() {}

    /** what the app adds beyond the car's readings (all read-only) */
    public static final class Extra {
        public String place = "";            // the saved place the car is at ("" none)
        public String precondition = "";     // "off", "starting", "on", "stopping" ("" not offered)
        public String fullCharge = "";       // "once", "monthly" or "" (none under way)
        public String fullChargeBack = "";   // the limits that go back once full, e.g. "AC 80%, DC 90%"
        public float monthKwh = Float.NaN, monthCost = Float.NaN, monthFreeKwh = Float.NaN;
        public float driveKm = Float.NaN, driveKwh = Float.NaN;   // driving between the last charges (Sessions.recent)
    }

    public static String of(Snapshot s, Sessions.Session open, Sessions.Session last) {
        return of(s, open, last, null);
    }

    public static String of(Snapshot s, Sessions.Session open, Sessions.Session last, Extra x) {
        StringBuilder b = new StringBuilder("{");
        if (s == null) return b.append("\"state\":\"unknown\"}").toString();
        str(b, "state", s.state.name().toLowerCase(Locale.US));
        num(b, "time", s.time);
        num(b, "battery", s.soc);
        num(b, "limit_ac", s.targetAc);
        num(b, "limit_dc", s.targetDc);
        bool(b, "plugged", s.plugged);
        bool(b, "charging", s.charging);
        num(b, "power_kw", s.powerKw);
        bool(b, "power_estimated", s.powerEstimated);   // DC: from the level's rise (DcRate)
        num(b, "minutes_left", s.minutesLeft);
        float r = s.rangeKm;
        num(b, "range", Float.isNaN(r) ? r : s.miles ? r / 1.609344f : r);
        str(b, "range_unit", s.miles ? "mi" : "km");
        str(b, "temp_unit", s.fahrenheit ? "F" : "C");
        float o = s.odoKm;
        num(b, "odometer", Float.isNaN(o) ? o : s.miles ? o / 1.609344f : o);   // in range_unit
        num(b, "outside_temp_c", s.outsideC);
        num(b, "session_kwh", open == null ? Float.NaN : open.kwh);
        num(b, "battery_temp_c", s.battTempC == Integer.MIN_VALUE ? Float.NaN : s.battTempC);
        if (s.condActive >= 0) bool(b, "conditioning", s.condActive == 1);
        else b.append("\"conditioning\":null,");
        if (last != null) {
            num(b, "last_session_end", last.end);
            num(b, "last_session_kwh", last.kwh);
        }
        if (x != null) {
            str(b, "place", x.place);
            if (!x.precondition.isEmpty()) str(b, "precondition", x.precondition);
            str(b, "full_charge", x.fullCharge.isEmpty() ? "none" : x.fullCharge);
            if (!x.fullChargeBack.isEmpty()) str(b, "full_charge_back", x.fullChargeBack);
            num(b, "month_kwh", x.monthKwh);
            num(b, "month_cost", x.monthCost);
            num(b, "month_free_kwh", x.monthFreeKwh);
            // driving efficiency over about the last 300 miles: mi/kWh, or kWh/100 km
            float km = x.driveKm, kwh = x.driveKwh;
            boolean ok = km > 0 && kwh > 0;
            num(b, "efficiency", !ok ? Float.NaN : s.miles ? km / 1.609344f / kwh : kwh / km * 100);
            str(b, "efficiency_unit", s.miles ? "mi/kWh" : "kWh/100 km");
        }
        b.setLength(b.length() - 1);
        return b.append('}').toString();
    }

    private static void str(StringBuilder b, String k, String v) {
        b.append('"').append(k).append("\":\"").append(v.replace("\\", "\\\\").replace("\"", "\\\"")).append("\",");
    }

    private static void num(StringBuilder b, String k, float v) {
        b.append('"').append(k).append("\":");
        if (Float.isNaN(v) || Float.isInfinite(v)) b.append("null");
        else b.append(String.format(Locale.US, "%.1f", v));
        b.append(',');
    }

    private static void num(StringBuilder b, String k, long v) {
        b.append('"').append(k).append("\":");
        if (v < 0) b.append("null"); else b.append(v);
        b.append(',');
    }

    private static void bool(StringBuilder b, String k, boolean v) {
        b.append('"').append(k).append("\":").append(v).append(',');
    }
}
