package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Habits;
import com.nemesis.kilowatch.core.JustInTime;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.List;
import java.util.TimeZone;

/**
 * Smart charging (Settings > Smart charging, off by default): "ready just in time".
 *
 * Always: plug-ins and unplugs go to trips.csv (time, place name, level; never the position), so
 * Kilowatch can learn when the owner usually leaves each place (core/Habits).
 *
 * With the switch on and changes allowed: on arriving at one of the owner's places (30 s later,
 * after the place's own settings went out) or on plugging in there, if a usual departure lies in
 * the next day and the place's charging speed is known, the car's own off-peak schedule is set to
 * "charge only during off-peak" from the start JustInTime works out until 2 h after the departure.
 * The car then waits by itself while the head unit sleeps, and the charge ends the chosen margin
 * before the departure instead of the battery sitting full all night.
 *
 * The car's schedule as it was (mode and both windows) is kept, and put back on unplugging, on
 * leaving the place unplugged, or when the switch goes off. Only setEconomicChargeTime, through
 * CarWriter (logged, read back).
 */
final class SmartCharge {
    private SmartCharge() { }

    static final int[] BUFFERS = { 15, 30, 60 };

    /** what the Smart charging section and the Charging page show */
    static volatile String status = "";
    /** the plan the car has now (null: none of ours) */
    static volatile JustInTime.Plan active;

    private static volatile boolean busy;
    private static long pendingAt;          // an arrival's plan, due then
    private static String lastWhere = "";
    private static long restoreTried;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean on(Context c) { return prefs(c).getBoolean("smartOn", false); }

    static int buffer(Context c) { return prefs(c).getInt("smartBuffer", 30); }

    /** every sample, from Monitor */
    static void step(Context c, Snapshot s) {
        if (Float.isNaN(s.soc)) return;
        SharedPreferences p = prefs(c);
        if (active == null) active = load(p);
        String where = Monitor.place;
        boolean own = own(c, where);

        // plug-ins and unplugs, for learning
        boolean unplugged = false, pluggedIn = false;
        if (!p.contains("evPlugged")) p.edit().putBoolean("evPlugged", s.plugged).apply();
        else if (p.getBoolean("evPlugged", false) != s.plugged) {
            p.edit().putBoolean("evPlugged", s.plugged).apply();
            Monitor.FileStore store = new Monitor.FileStore(c.getFilesDir());
            store.append(Habits.LOG, new Habits.Event(s.time, s.plugged, where, s.soc).line());
            trim(store);
            unplugged = !s.plugged;
            pluggedIn = s.plugged;
        }

        // putting the car's schedule back
        JustInTime.Plan a = active;
        String at = p.getString("smartPlace", "");
        if (a != null && !busy && (unplugged || (!s.plugged && !at.equals(where)) || !on(c))) {
            if (s.time - restoreTried > 60000) { restoreTried = s.time; restore(c, s); }
            return;
        }

        // arriving at a place: plan 30 s later, after the place's own settings went out
        if (!where.equals(lastWhere)) {
            lastWhere = where;
            pendingAt = own && !s.plugged ? s.time + 30000 : 0;
        }
        boolean due = (pendingAt > 0 && s.time >= pendingAt) || pluggedIn;
        if (!due) return;
        pendingAt = 0;
        if (!on(c) || !own || s.fast || busy) return;
        if (a != null && at.equals(where)) return;   // already planned for this stay
        plan(c, s, where);
    }

    /** one of the owner's places (not "Anywhere else") */
    static boolean own(Context c, String where) {
        if (where == null || where.isEmpty()) return false;
        ChargePlan[] all = Plans.all(c);
        for (int i = 0; i < all.length - 1; i++) if (where.equals(all[i].name)) return true;
        return false;
    }

    static List<Habits.Event> events(Context c) {
        return Habits.parse(new Monitor.FileStore(c.getFilesDir()).read(Habits.LOG));
    }

    /** the usual departures from a place, the next one and the place's charging speed */
    static Habits.Departures departures(Context c, String where, long now) {
        return Habits.departures(events(c), where, now, TimeZone.getDefault());
    }

    static float rate(Context c, String where) {
        try {
            return Habits.rateKw(Monitor.sessions(c).history(), where);
        } catch (Throwable t) {
            return Float.NaN;
        }
    }

    private static void plan(final Context c, final Snapshot s, final String where) {
        if (!CarWriter.allowed(c)) { status = "Not set: changing settings is off"; return; }
        TimeZone tz = TimeZone.getDefault();
        long dep = Habits.next(departures(c, where, s.time), s.time, tz);
        final ChargePlan car = ChargePlan.fromCar(s);
        if (!car.hasOffPeak()) { status = "Not set: the car hasn't reported its off-peak schedule yet"; return; }
        int[] owner = null;
        boolean ownerOnly = false;
        if (ChargePlan.modeOn(car.offPeakMode)) {
            java.util.Calendar k = java.util.Calendar.getInstance(tz);
            k.setTimeInMillis(dep > 0 ? dep : s.time);
            int dow = k.get(java.util.Calendar.DAY_OF_WEEK);
            owner = dow == java.util.Calendar.SATURDAY || dow == java.util.Calendar.SUNDAY ? car.weekend : car.weekday;
            ownerOnly = car.offPeakMode == ChargePlan.MODE_ONLY;
        }
        float cap = Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
        final JustInTime.Plan plan = JustInTime.plan(s.time, s.soc, s.targetAc, cap, rate(c, where), dep, buffer(c), owner, ownerOnly, tz);
        if (plan == null) {
            status = "At " + where + ": charging as usual (" + JustInTime.why + ")";
            return;
        }
        final ChargePlan want = new ChargePlan();
        want.name = "Smart charging";
        want.weekday = new int[] { plan.startMin, plan.endMin };
        want.weekend = new int[] { plan.startMin, plan.endMin };
        want.offPeakMode = ChargePlan.MODE_ONLY;
        want.exactMode = true;
        final Changes ch = Changes.between(car, want);
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    // the car's own schedule, to put back (kept until it is)
                    SharedPreferences p = prefs(c);
                    if (!p.contains("smartPrev")) p.edit().putString("smartPrev", prev(car)).apply();
                    String what = "starts " + Habits.clock(plan.startMin) + ", ready by " + Format.clock(plan.ready)
                        + " (you usually leave at " + Format.clock(plan.departure) + ")";
                    CarWriter.log(c, "smart charging: " + where + ", " + what + String.format(java.util.Locale.US,
                        "; %.1f kWh at %.1f kW", plan.kwh, plan.kwh / plan.hours * 1.15f));
                    List<String> r = ch.none() ? null : CarWriter.send(c, new HevSource(), ch);
                    p.edit().putString("smartPlace", where).putString("smartActive", save(plan)).apply();
                    active = plan;
                    status = "At " + where + ": " + what;
                    Monitor.notice("Smart charging: " + what + (r == null || r.isEmpty() ? "" : ". " + r.get(r.size() - 1)));
                } finally {
                    busy = false;
                }
            }
        }, "kilowatch-smart").start();
    }

    /** the car's schedule back as it was before the plan */
    private static void restore(final Context c, Snapshot s) {
        final SharedPreferences p = prefs(c);
        if (!CarWriter.allowed(c)) { status = "Can't put the car's off-peak schedule back: changing settings is off"; return; }
        final ChargePlan car = ChargePlan.fromCar(s);
        final ChargePlan back = parsePrev(p.getString("smartPrev", ""));
        if (back == null || !car.hasOffPeak()) { clear(p); return; }
        final Changes ch = Changes.between(car, back);
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    List<String> r = ch.none() ? null : CarWriter.send(c, new HevSource(), ch);
                    CarWriter.log(c, "smart charging: the car's off-peak schedule put back (" + ChargePlan.modeName(back.offPeakMode) + ")");
                    clear(p);
                    status = "The car's own off-peak schedule is back";
                    if (r != null && !r.isEmpty()) Monitor.notice("Smart charging: " + r.get(r.size() - 1));
                } finally {
                    busy = false;
                }
            }
        }, "kilowatch-smart").start();
    }

    private static void clear(SharedPreferences p) {
        p.edit().remove("smartPrev").remove("smartActive").remove("smartPlace").apply();
        active = null;
    }

    /** "mode|weekdayStart,weekdayEnd|weekendStart,weekendEnd" */
    static String prev(ChargePlan car) {
        return car.offPeakMode + "|" + win(car.weekday) + "|" + win(car.weekend);
    }

    private static String win(int[] w) {
        return w == null ? "-1,-1" : w[0] + "," + w[1];
    }

    static ChargePlan parsePrev(String t) {
        try {
            String[] p = t.split("\\|");
            ChargePlan b = new ChargePlan();
            b.name = "The car's own schedule";
            b.offPeakMode = Integer.parseInt(p[0]);
            b.exactMode = true;
            int[] wd = { Integer.parseInt(p[1].split(",")[0]), Integer.parseInt(p[1].split(",")[1]) };
            int[] we = { Integer.parseInt(p[2].split(",")[0]), Integer.parseInt(p[2].split(",")[1]) };
            // a window the car never had set (it reports it out of range) stays as it is: with the
            // mode back off it isn't used
            if (wd[0] >= 0 && wd[1] >= 0) b.weekday = wd;
            if (we[0] >= 0 && we[1] >= 0) b.weekend = we;
            return b;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String save(JustInTime.Plan a) {
        return a.start + "," + a.end + "," + a.departure + "," + a.ready + "," + a.startMin + "," + a.endMin;
    }

    static JustInTime.Plan load(SharedPreferences p) {
        String t = p.getString("smartActive", null);
        if (t == null) return null;
        try {
            String[] x = t.split(",");
            JustInTime.Plan a = new JustInTime.Plan();
            a.start = Long.parseLong(x[0]); a.end = Long.parseLong(x[1]); a.departure = Long.parseLong(x[2]);
            a.ready = Long.parseLong(x[3]); a.startMin = Integer.parseInt(x[4]); a.endMin = Integer.parseInt(x[5]);
            return a;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** keeps trips.csv to its last 1500 events (about two years of daily charging) */
    private static void trim(Monitor.FileStore store) {
        String t = store.read(Habits.LOG);
        if (t == null) return;
        String[] lines = t.split("\n");
        if (lines.length <= 2000) return;
        StringBuilder b = new StringBuilder();
        for (int i = lines.length - 1500; i < lines.length; i++) b.append(lines[i]).append('\n');
        store.write(Habits.LOG, b.toString());
    }
}
