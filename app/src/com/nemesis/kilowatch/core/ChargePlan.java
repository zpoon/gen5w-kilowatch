package com.nemesis.kilowatch.core;

import java.util.Arrays;

/**
 * The car's charge settings, or a wanted set of them (a preset or a place).
 *
 * Layouts are from the car's own EV service (automotive-service, HEVService, 260903):
 * getLastEconomicChargeTime() holds 12 values, the first 9 of which setEconomicChargeTime
 * takes back (weekday start hour, start minute, end hour, end minute, the same for the
 * weekend, then CR_EV_ChgCtrMode); getLastDepartTimeNClimateSet() holds the 28 values
 * setDepartTimeNClimateSet takes (see DEP_*). Minutes are 3-bit fields in the car's
 * message, so a "minute" here is a 10-minute step (0..5). TO CHECK against the car.
 *
 * In a wanted plan, -1 / null means "leave as the car has it". Values Kilowatch can't
 * decode yet (the off-peak mode, the climate temperature) are always carried over as read.
 */
public final class ChargePlan {
    public static final int ECON_LEN = 9, DEPART_LEN = 28;
    // getLastDepartTimeNClimateSet layout, per departure k (0 or 1): base 10*k
    static final int DEP_HOUR = 0, DEP_MIN = 1, DEP_DAYS = 2, DEP_ON = 9;
    static final int[] PRECOND = { 20, 24 }, TEMP = { 21, 25 }, TEMP_UNIT = { 22, 26 }, DEFROST = { 23, 27 };

    public static final String[] CURRENT = { "100%", "90%", "60%" };   // as the car's EV settings say it (Ioniq 5 US 260903); 60 %: 6.6 -> 3.9 kW there
    public static final String[] DAYS = { "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun" };

    /**
     * Departure climate temperature, as the car's EV app codes it (its data/e tables): 2-36 is
     * 58-92 °F in 1 °F steps, the same as 15-32 °C in 0.5 °C steps; the unit field beside it only
     * says how the car shows it. TEMP_DEFAULT is the app's own default (20: 76 °F, 24 °C).
     */
    public static final int TEMP_MIN = 2, TEMP_MAX = 36, TEMP_DEFAULT = 20;
    /** how temperatures are shown (Decoder sets it from the car's own setting) */
    public static volatile boolean showF = true;

    public static boolean tempOk(int raw) { return raw >= TEMP_MIN && raw <= TEMP_MAX; }

    /** "72°F" or "22°C" / "22.5°C"; "car's" when not a coded temperature */
    public static String temp(int raw, boolean f) {
        if (!tempOk(raw)) return "car's";
        if (f) return (raw + 56) + "°F";
        int half = 30 + raw - 2;   // 15.0 °C at 2, in halves
        return (half / 2) + (half % 2 == 1 ? ".5" : "") + "°C";
    }

    public static final class Departure {
        public int minutes = -1;           // minute of the day, 10-minute steps
        public boolean[] days = new boolean[7];   // Mon..Sun
        public boolean on, climate, defrost;
        /** climate temperature as the car codes it (TEMP_MIN..TEMP_MAX = 58-92 °F, 15-32 °C); -1: as the car has it */
        public int temp = -1;
        public boolean set;                // false in a wanted plan: leave as is

        Departure copy() {
            Departure d = new Departure();
            d.minutes = minutes; d.days = days.clone(); d.on = on; d.climate = climate; d.defrost = defrost; d.set = set; d.temp = temp;
            return d;
        }

        public boolean same(Departure o) {
            return minutes == o.minutes && Arrays.equals(days, o.days) && on == o.on && climate == o.climate && defrost == o.defrost
                && (temp < 0 || o.temp < 0 || temp == o.temp);
        }

        public String days() {
            StringBuilder b = new StringBuilder();
            int n = 0;
            for (boolean x : days) if (x) n++;
            if (n == 7) return "Every day";
            if (n == 5 && days[0] && days[1] && days[2] && days[3] && days[4]) return "Weekdays";
            if (n == 2 && days[5] && days[6]) return "Weekends";
            for (int i = 0; i < 7; i++) if (days[i]) b.append(b.length() > 0 ? " " : "").append(DAYS[i]);
            return n == 0 ? "No days" : b.toString();
        }
    }

    public String name = "";
    public int acLimit = -1, dcLimit = -1;     // %
    public int current = -1;                   // index in CURRENT
    public int[] weekday, weekend;             // { start, end } minutes of the day; null = leave
    /**
     * CR_EV_ChgCtrMode, as the car's EV app uses it (HKMC_TAppEV3, 260903): 2 = prioritize
     * off-peak (may go on past the window to reach the limit), 3 = charge only during off-peak;
     * 0 and 1 = off-peak charging off (the app hides the window). A plan can switch between 2
     * and 3 only; -1 leaves it as the car has it.
     */
    public int offPeakMode = -1;
    public static final int MODE_PRIORITY = 2, MODE_ONLY = 3;

    public static String modeName(int m) {
        switch (m) {
            case 0: case 1: return "Off";
            case MODE_PRIORITY: return "Prioritize off-peak";
            case MODE_ONLY: return "Off-peak only";
            default: return m < 0 ? "not reported" : "unknown (" + m + ")";
        }
    }

    public static boolean modeOn(int m) { return m == MODE_PRIORITY || m == MODE_ONLY; }

    /**
     * Smart charging only (SmartCharge): send offPeakMode as given, any of 0-3 as the car's EV app
     * does, to turn "charge only during off-peak" on and later put back exactly the mode the car
     * had (0 or 1 when the owner had off-peak charging off). Plans and places never set it.
     */
    public boolean exactMode;
    public int conditioning = -1;              // battery conditioning: 1 on, 0 off, -1 leave / not reported
    public final Departure[] deps = { new Departure(), new Departure() };
    int[] econRaw, departRaw;                  // as read, carried into what is sent
    public double lat = Double.NaN, lon = Double.NaN;   // a place's spot (geofence), on the car only
    public int radius = 150;                   // metres
    public float rate = Float.NaN;             // a place's charging cost, $/kWh; NaN: the owner's AC/DC rates
    public Winter winter = new Winter();       // other prices in winter; then rate and tou are summer's
    public TimeOfUse tou = new TimeOfUse();    // a place's hours with another rate (e.g. free from solar), off by default

    /** what the car has now; fields it doesn't report stay unset */
    public static ChargePlan fromCar(Snapshot s) {
        ChargePlan p = new ChargePlan();
        p.name = "In the car";
        p.acLimit = s.targetAc;
        p.dcLimit = s.targetDc;
        int cur = s.raw.containsKey("VCMS_CHGINCURRMODSTA") ? s.raw.get("VCMS_CHGINCURRMODSTA") : -1;
        p.current = cur >= 1 && cur <= 3 ? cur - 1 : -1;   // the service sends mode+1 (getInCurrModeValue). TO CHECK
        int bc = s.raw.containsKey("EV_BATTERYCONDITIONING") ? s.raw.get("EV_BATTERYCONDITIONING") : -1;
        p.conditioning = bc == 2 ? 1 : bc == 1 ? 0 : -1;   // the car's EV app: 2 on, 1 off
        int[] e = s.groups.get("getLastEconomicChargeTime");
        int[] d = s.groups.get("getLastDepartTimeNClimateSet");
        if (e != null && d != null && Handover.unread(e, d, s.carOn, s.time)) e = d = null;   // nothing but zeros: not from the car yet
        if (e != null && e.length >= ECON_LEN) {
            p.econRaw = Arrays.copyOf(e, ECON_LEN);
            p.weekday = new int[] { time(e[0], e[1]), time(e[2], e[3]) };
            p.weekend = new int[] { time(e[4], e[5]), time(e[6], e[7]) };
            p.offPeakMode = e[8];
        }
        if (d != null && d.length >= DEPART_LEN) {
            p.departRaw = Arrays.copyOf(d, DEPART_LEN);
            for (int k = 0; k < 2; k++) {
                Departure x = p.deps[k];
                int b = 10 * k;
                x.minutes = time(d[b + DEP_HOUR], d[b + DEP_MIN]);
                for (int i = 0; i < 7; i++) x.days[i] = (d[b + DEP_DAYS + i] & 1) == 1;
                x.on = (d[b + DEP_ON] & 1) == 1;
                x.climate = (d[PRECOND[k]] & 1) == 1;
                x.defrost = (d[DEFROST[k]] & 1) == 1;
                x.temp = d[TEMP[k]];
                x.set = true;
            }
        }
        return p;
    }

    /** hour + 10-minute step to minutes of the day; -1 if out of range */
    static int time(int hour, int step) {
        return hour >= 0 && hour <= 23 && step >= 0 && step <= 5 ? hour * 60 + step * 10 : -1;
    }

    /** Projected charging session, not the configured off-peak hours.
     * HEVManager.RealSchedChgIndex stores start at 0/1/5 and end at 3/4/2.
     * Day 7, hour 31 and minute 63 are unset in the factory EV app. */
    public static int[] sessionTimes(int[] real) {
        if (real == null || real.length < 6) return null;
        for (int i = 0; i <= 3; i += 3) {
            if (real[i] < 0 || real[i] > 6 || real[i+1] < 0 || real[i+1] > 23
                    || real[i+2] < 0 || real[i+2] > 59) return null;
        }
        int start = real[1] * 60 + real[5], end = real[4] * 60 + real[2];
        return start == end ? null : new int[] {start, end};
    }

    public boolean hasOffPeak() { return econRaw != null; }
    public boolean hasDepartures() { return departRaw != null; }

    /** this plan (the car's) with every field the wanted plan sets put in */
    public ChargePlan with(ChargePlan want) {
        ChargePlan p = copy();
        p.name = want.name;
        if (want.acLimit > 0) p.acLimit = want.acLimit;
        if (want.dcLimit > 0) p.dcLimit = want.dcLimit;
        if (want.current >= 0) p.current = want.current;
        if (want.conditioning >= 0) p.conditioning = want.conditioning;
        if (want.weekday != null) p.weekday = want.weekday.clone();
        if (want.weekend != null) p.weekend = want.weekend.clone();
        if (want.exactMode && want.offPeakMode >= 0 && want.offPeakMode <= 3) { p.offPeakMode = want.offPeakMode; p.exactMode = true; }
        else if (modeOn(want.offPeakMode) && modeOn(offPeakMode)) p.offPeakMode = want.offPeakMode;   // only between the two known ones
        for (int k = 0; k < 2; k++) {
            if (!want.deps[k].set) continue;
            int keep = p.deps[k].minutes, keepTemp = p.deps[k].temp;
            p.deps[k] = want.deps[k].copy();
            p.deps[k].set = true;
            if (p.deps[k].minutes < 0) p.deps[k].minutes = keep;   // no time given: the car's stays
            if (p.deps[k].temp < 0) p.deps[k].temp = keepTemp;     // no temperature given: the car's stays
        }
        return p;
    }

    public ChargePlan copy() {
        ChargePlan p = new ChargePlan();
        p.name = name; p.acLimit = acLimit; p.dcLimit = dcLimit; p.current = current;
        p.weekday = weekday == null ? null : weekday.clone();
        p.weekend = weekend == null ? null : weekend.clone();
        p.offPeakMode = offPeakMode; p.conditioning = conditioning; p.exactMode = exactMode;
        for (int k = 0; k < 2; k++) p.deps[k] = deps[k].copy();
        p.lat = lat; p.lon = lon; p.radius = radius; p.rate = rate; p.tou = tou.copy(); p.winter = winter.copy();
        p.econRaw = econRaw == null ? null : econRaw.clone();
        p.departRaw = departRaw == null ? null : departRaw.clone();
        return p;
    }

    /** the 9 values for setEconomicChargeTime: the car's, with our windows put in */
    public int[] econArray() {
        if (econRaw == null || weekday == null || weekend == null) return null;
        int[] a = econRaw.clone();
        put(a, 0, weekday[0]); put(a, 2, weekday[1]);
        put(a, 4, weekend[0]); put(a, 6, weekend[1]);
        if (modeOn(offPeakMode) || (exactMode && offPeakMode >= 0 && offPeakMode <= 3)) a[8] = offPeakMode;
        return a;
    }

    /** the 28 values for setDepartTimeNClimateSet: the car's, with our departures put in */
    public int[] departArray() {
        if (departRaw == null) return null;
        int[] a = departRaw.clone();
        for (int k = 0; k < 2; k++) {
            Departure x = deps[k];
            int b = 10 * k;
            if (x.minutes >= 0) put(a, b + DEP_HOUR, x.minutes);
            for (int i = 0; i < 7; i++) a[b + DEP_DAYS + i] = x.days[i] ? 1 : 0;
            a[b + DEP_ON] = x.on ? 1 : 0;
            a[PRECOND[k]] = x.climate ? 1 : 0;
            a[DEFROST[k]] = x.defrost ? 1 : 0;
            if (x.temp >= 0 && x.temp <= 63) a[TEMP[k]] = x.temp;   // -1: as read
        }
        return a;
    }

    private static void put(int[] a, int i, int minutes) {
        if (minutes < 0) return;
        a[i] = (minutes / 60) % 24;
        a[i + 1] = (minutes % 60) / 10;
    }

    // ------------------------------------------------------------ saving presets and places

    /** one line: name|ac|dc|current|wd start,end|we start,end|dep0|dep1|lat,lon,radius|rate|time of use|off-peak mode|winter's prices, if any (dep: set,min,days,on,climate,defrost,temp) */
    public String encode() {
        StringBuilder b = new StringBuilder();
        b.append(name.replace('|', '/')).append('|').append(acLimit).append('|').append(dcLimit).append('|').append(current).append('|');
        b.append(win(weekday)).append('|').append(win(weekend));
        for (Departure x : deps) {
            int days = 0;
            for (int i = 0; i < 7; i++) if (x.days[i]) days |= 1 << i;
            b.append('|').append(x.set ? 1 : 0).append(',').append(x.minutes).append(',').append(days).append(',')
                .append(x.on ? 1 : 0).append(',').append(x.climate ? 1 : 0).append(',').append(x.defrost ? 1 : 0)
                .append(',').append(x.temp);
        }
        b.append('|').append(Double.isNaN(lat) ? "" : String.valueOf(lat)).append(',')
            .append(Double.isNaN(lon) ? "" : String.valueOf(lon)).append(',').append(radius);
        b.append('|').append(Float.isNaN(rate) ? "" : String.valueOf(rate));
        b.append('|').append(tou.encode());
        b.append('|').append(offPeakMode);
        String w = winter.encode();
        if (!w.isEmpty()) b.append('|').append(w);
        return b.toString();
    }

    /** this place with the prices of that time of the year in rate and tou, to show or go by; never to save */
    public ChargePlan pricedAt(long time) {
        if (!winter.at(time)) return this;
        ChargePlan p = copy();
        p.rate = winter.rate; p.tou = winter.tou.copy();
        return p;
    }

    public static ChargePlan decode(String line) {
        try {
            String[] p = line.split("\\|", -1);
            ChargePlan c = new ChargePlan();
            c.name = p[0];
            c.acLimit = Integer.parseInt(p[1]); c.dcLimit = Integer.parseInt(p[2]); c.current = Integer.parseInt(p[3]);
            c.weekday = win(p[4]); c.weekend = win(p[5]);
            for (int k = 0; k < 2 && 6 + k < p.length; k++) {
                String[] d = p[6 + k].split(",");
                Departure x = c.deps[k];
                x.set = "1".equals(d[0]); x.minutes = Integer.parseInt(d[1]);
                int days = Integer.parseInt(d[2]);
                for (int i = 0; i < 7; i++) x.days[i] = (days >> i & 1) == 1;
                x.on = "1".equals(d[3]); x.climate = "1".equals(d[4]); x.defrost = "1".equals(d[5]);
                if (d.length > 6) { int t = Integer.parseInt(d[6]); x.temp = tempOk(t) ? t : -1; }   // older lines: none
            }
            if (p.length > 8) {
                String[] g = p[8].split(",", -1);
                if (!g[0].isEmpty()) c.lat = Double.parseDouble(g[0]);
                if (!g[1].isEmpty()) c.lon = Double.parseDouble(g[1]);
                c.radius = Integer.parseInt(g[2]);
            }
            if (p.length > 9 && !p[9].isEmpty()) {
                float r = Float.parseFloat(p[9]);
                if (r >= 0 && r < 100) c.rate = r;
            }
            if (p.length > 10) c.tou = TimeOfUse.decode(p[10]);
            if (p.length > 11 && !p[11].isEmpty()) { int m = Integer.parseInt(p[11]); c.offPeakMode = modeOn(m) ? m : -1; }
            if (p.length > 12) c.winter = Winter.decode(p[12]);
            return c.sane();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** a line from a file (a backup, the setup page): nothing the car or a screen can't take, whatever is in it */
    private ChargePlan sane() {
        acLimit = limit(acLimit); dcLimit = limit(dcLimit);
        if (current < 0 || current >= CURRENT.length) current = -1;
        if (weekday != null && !day(weekday) || weekend != null && !day(weekend)) weekday = weekend = null;   // both or neither: left as the car has them
        for (Departure d : deps) if (d.minutes < 0 || d.minutes >= 1440) d.minutes = -1;
        if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) lat = lon = Double.NaN;
        radius = Math.max(50, Math.min(1000, radius));
        return this;
    }

    private static int limit(int v) { return v < 0 ? -1 : Math.max(50, Math.min(100, v)); }

    private static boolean day(int[] w) { return w[0] >= 0 && w[0] < 1440 && w[1] >= 0 && w[1] < 1440; }

    private static String win(int[] w) {
        return w == null ? "" : w[0] + "," + w[1];
    }

    private static int[] win(String s) {
        if (s.isEmpty()) return null;
        String[] p = s.split(",");
        return new int[] { Integer.parseInt(p[0]), Integer.parseInt(p[1]) };
    }

    public static String clock(int minutes) {
        if (minutes < 0) return "—";
        int h = minutes / 60 % 24, m = minutes % 60;
        return (h % 12 == 0 ? 12 : h % 12) + ":" + (m < 10 ? "0" : "") + m + (h < 12 ? " AM" : " PM");
    }
}
