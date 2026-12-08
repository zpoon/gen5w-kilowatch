package com.nemesis.kilowatch.core;

import java.util.Locale;

/**
 * The car's status as JSON, for the remote page, its /api/status and Home Assistant (MQTT).
 * Only decoded charging values: no raw signals, no location, nothing that names the car.
 */
public final class StatusJson {
    private StatusJson() {}

    public static String of(Snapshot s, Sessions.Session open, Sessions.Session last) {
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
        num(b, "minutes_left", s.minutesLeft);
        float r = s.rangeKm;
        num(b, "range", Float.isNaN(r) ? r : s.miles ? r / 1.609344f : r);
        str(b, "range_unit", s.miles ? "mi" : "km");
        num(b, "session_kwh", open == null ? Float.NaN : open.kwh);
        num(b, "battery_temp_c", s.battTempC == Integer.MIN_VALUE ? Float.NaN : s.battTempC);
        if (s.condActive >= 0) bool(b, "conditioning", s.condActive == 1);
        else b.append("\"conditioning\":null,");
        if (last != null) {
            num(b, "last_session_end", last.end);
            num(b, "last_session_kwh", last.kwh);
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
