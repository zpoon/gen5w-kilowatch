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
        public Drives.Drive drive;           // the last one, null: none, or the drive log is off
        public int driveUsual = Integer.MIN_VALUE, driveStyle = Integer.MIN_VALUE;   // % against the usual, and the driving's part
        public float monthKm = Float.NaN, monthDriveKwh = Float.NaN;   // driven this month
        public String nextTo = "";           // the usual next outing from here
        public int nextNeed = -1;            // % of the battery it takes
        public int health;                   // the battery's, %; 0 not known
        public String smart = "";            // "off", "on", or "planned" for tonight ("" not known)
        public long smartStart = -1, smartReady = -1;
        public int smartLimit = -1;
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
            money(b, "month_cost", x.monthCost);
            num(b, "month_free_kwh", x.monthFreeKwh);
            // driving efficiency over about the last 300 miles: mi/kWh, or kWh/100 km
            float km = x.driveKm, kwh = x.driveKwh;
            boolean ok = km > 0 && kwh > 0;
            num(b, "efficiency", !ok ? Float.NaN : s.miles ? km / 1.609344f / kwh : kwh / km * 100);
            str(b, "efficiency_unit", s.miles ? "mi/kWh" : "kWh/100 km");
            num(b, "battery_health", x.health > 0 ? x.health : -1);
            if (s.portDoor != 0) str(b, "charge_port", s.portDoor == 1 ? "open" : "closed");
            float u = s.miles ? 1.609344f : 1;
            num(b, "month_drive_distance", x.monthKm / u);
            num(b, "month_drive_kwh", x.monthDriveKwh);
            if (x.nextNeed >= 0) { str(b, "next_trip_to", x.nextTo); num(b, "next_trip_battery", x.nextNeed); }
            if (!x.smart.isEmpty()) str(b, "smart_charging", x.smart);
            if (x.smartStart > 0) num(b, "smart_start", x.smartStart);
            if (x.smartReady > 0) num(b, "smart_ready", x.smartReady);
            if (x.smartLimit > 0) num(b, "smart_limit", x.smartLimit);
            if (x.drive != null) {
                Drives.Drive d = x.drive;
                num(b, "last_drive_end", d.end);
                str(b, "last_drive_from", d.from);
                str(b, "last_drive_to", d.to);
                num(b, "last_drive_distance", d.km() / u);
                num(b, "last_drive_minutes", (d.end - d.start) / 60000);
                num(b, "last_drive_kwh", d.kwh());
                num(b, "last_drive_efficiency", eff(d.km(), d.kwh(), s.miles));
                money(b, "last_drive_cost", Float.isNaN(d.rate) ? Float.NaN : d.cost());
                if (x.driveUsual != Integer.MIN_VALUE) num(b, "last_drive_vs_usual", (float) x.driveUsual);
                if (x.driveStyle != Integer.MIN_VALUE) num(b, "last_drive_driving", (float) x.driveStyle);
                money(b, "last_drive_recovered_kwh", d.regen / 1000);
            }
        }
        b.setLength(b.length() - 1);
        return b.append('}').toString();
    }

    private static float eff(float km, float kwh, boolean miles) { return km <= 0 || kwh <= 0 ? Float.NaN : miles ? km / 1.609344f / kwh : kwh / km * 100; }

    /** one drive for the owner's server: km and kWh, whatever the car shows */
    public static String drive(Drives.Drive d, int usual, int driving) {
        StringBuilder b = new StringBuilder("{");
        num(b, "start", d.start); num(b, "end", d.end);
        num(b, "km", d.km());
        String[] n = { "drive_kwh", "climate_kwh", "electronics_kwh", "battery_kwh" };
        for (int i = 0; i < 4; i++) money(b, n[i], d.wh[i] / 1000);
        money(b, "kwh", d.kwh());
        money(b, "recovered_kwh", d.regen / 1000);
        num(b, "soc0", d.soc0); num(b, "soc1", d.soc1); num(b, "outside_c", d.outC);
        money(b, "cost", Float.isNaN(d.rate) ? Float.NaN : d.cost());
        str(b, "from", d.from); str(b, "to", d.to);
        if (usual != Integer.MIN_VALUE) num(b, "vs_usual", (float) usual);
        if (driving != Integer.MIN_VALUE) num(b, "driving", (float) driving);
        if (Style.known(d)) { num(b, "hard_starts", d.style.go); num(b, "hard_braking", d.style.brake); }
        b.setLength(b.length() - 1);
        return b.append('}').toString();
    }

    /** two decimals */
    private static void money(StringBuilder b, String k, float v) {
        b.append('"').append(k).append("\":").append(Float.isNaN(v) || Float.isInfinite(v) ? "null" : String.format(Locale.US, "%.2f", v)).append(',');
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
