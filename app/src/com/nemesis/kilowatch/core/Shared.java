package com.nemesis.kilowatch.core;

import java.util.Locale;

/**
 * What Kilowatch tells other apps on the head unit (ShareProvider, docs/integration.md): what it's
 * looking after in the car right now, so they can show it instead of changing it, tonight's plan, and
 * the charge. No place names, no position, no drives, no costs. Fields may be added; none change
 * meaning without a new api number.
 */
public final class Shared {
    public static final int API = 1;

    public boolean allowed;                      // the owner lets Kilowatch change charge settings
    public boolean schedule, limit, departure;   // Smart charging's own are in the car, to be put back later
    public String fullCharge = "none";           // "once" or "monthly" while the limits are raised for one, or asked for
    public String precondition = "off";          // "off", "starting", "on", "stopping": Kilowatch's own request
    public boolean stopped, lowered;             // a charge stopped, until Resume or unplugging; by lowering a limit
    public Tonight tonight;                      // null: nothing planned
    public long lastEnd = -1;                    // the last charge
    public float lastKwh = Float.NaN;

    public String json(Snapshot s, String version, long now) {
        this.now = now;
        StringBuilder b = new StringBuilder("{");
        b.append("\"api\":").append(API).append(",\"version\":\"").append(version.replaceAll("[^0-9A-Za-z.\\-]", "")).append("\",");
        boolean live = s != null && !Float.isNaN(s.soc) && now - s.time < 60000 && s.time - now < 60000;
        b.append("\"live\":").append(live).append(",\"changes_allowed\":").append(allowed).append(',');
        b.append("\"manages\":{\"off_peak\":").append(schedule).append(",\"limit_ac\":").append(limit || !fullCharge.equals("none") || lowered)
            .append(",\"departure\":").append(departure).append(",\"precondition\":").append(!precondition.equals("off")).append("},");
        b.append("\"full_charge\":\"").append(fullCharge).append("\",\"precondition\":\"").append(precondition).append("\",\"stopped\":").append(stopped).append(',');
        b.append("\"tonight\":");
        if (tonight == null) b.append("null,");
        else {
            Tonight t = tonight;
            b.append("{\"start\":").append(schedule ? t.start : -1).append(",\"end\":").append(schedule ? t.end : -1)
                .append(",\"leave\":").append(t.departure).append(",\"limit\":").append(t.target).append(",\"warm\":").append(t.warm).append("},");
        }
        b.append("\"title\":\"").append(title(s, live)).append("\",\"line\":\"").append(line(s, live)).append("\",");
        if (live) {
            b.append("\"battery\":").append(num(s.soc)).append(",\"limit_ac\":").append(s.targetAc).append(",\"limit_dc\":").append(s.targetDc)
                .append(",\"plugged\":").append(s.plugged).append(",\"charging\":").append(s.charging).append(",\"fast\":").append(s.fast)
                .append(",\"power_kw\":").append(num(s.powerKw)).append(",\"power_estimated\":").append(s.powerEstimated)
                .append(",\"minutes_left\":").append(s.minutesLeft).append(',');
        }
        b.append("\"last_charge_end\":").append(lastEnd).append(",\"last_charge_kwh\":").append(num(lastKwh)).append('}');
        return b.toString();
    }

    private long now;

    private boolean waiting(Snapshot s, boolean live) {
        return tonight != null && schedule && tonight.start > now && !(live && (s.charging || !s.plugged));
    }

    /** Smart charging holds the charge back for later tonight */
    public boolean waits(Snapshot s, long now) { this.now = now; return s != null && s.plugged && waiting(s, true); }

    /** ccNC's widget: the level, then two lines, the second being the one its Home has room for. s: null without a fresh reading */
    public String[] card(Snapshot s, long now) {
        this.now = now;
        boolean live = s != null;
        if (!live && !waiting(null, false)) return new String[] { "—", "", "No reading from the car" };
        String at = live ? Math.round(s.soc) + "%" : "—", title = title(s, live);
        if (live && s.charging) {
            int to = s.fast ? s.targetDc : s.targetAc;
            String kw = Float.isNaN(s.powerKw) ? "" : (s.powerEstimated ? "About " : "") + num(s.powerKw) + " kW", time = s.minutesLeft > 0 ? left(s.minutesLeft) + " left" : "";
            return new String[] { at, "Charging" + (to > 0 ? " to " + to + "%" : ""), kw.isEmpty() ? time.isEmpty() ? "Charging" : time : time.isEmpty() ? kw : kw + " · " + time };
        }
        return new String[] { at, waiting(s, live) ? line(s, live) : "", title };
    }

    /** two short lines for a card, in Kilowatch's words */
    String title(Snapshot s, boolean live) {
        if (live && s.charging) return "Charging" + (Float.isNaN(s.powerKw) ? "" : " · " + (s.powerEstimated ? "about " : "") + num(s.powerKw) + " kW");
        if (precondition.equals("starting") || precondition.equals("on")) return "Warming the battery";
        if (waiting(s, live)) return "Charges at " + clock(tonight.start);
        if (tonight != null && live && s.plugged && tonight.target > 0 && s.soc >= tonight.target - 0.5f) return "Ready for tomorrow";
        return live && s.plugged ? "Plugged in" : "Not plugged in";
    }

    String line(Snapshot s, boolean live) {
        int at = live ? Math.round(s.soc) : -1;
        if (live && s.charging) {
            int to = s.fast ? s.targetDc : s.targetAc;
            return at + "%" + (to > 0 ? " of " + to + "%" : "") + (s.minutesLeft > 0 ? " · " + left(s.minutesLeft) + " left" : "");
        }
        if (waiting(s, live)) return (tonight.target > 0 ? "To " + tonight.target + "%" : "Ready") + (tonight.end > 0 ? " by " + clock(tonight.end) : "");
        return at < 0 ? "" : at + "% battery";
    }

    private static String left(int m) { return m < 60 ? m + " min" : m / 60 + " h" + (m % 60 > 0 ? " " + m % 60 + " min" : ""); }

    private static String clock(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        return ChargePlan.clock(c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE));
    }

    private static String num(float v) { return Float.isNaN(v) || Float.isInfinite(v) ? "null" : String.format(Locale.US, "%.1f", v); }
}
