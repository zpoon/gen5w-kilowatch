package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.Habits;
import com.nemesis.kilowatch.core.JustInTime;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * Smart charging (Settings > Smart charging, each part off by default).
 *
 * Always: plug-ins and unplugs go to trips.csv (time, place name, level; never the position), so
 * Kilowatch can learn when the owner usually leaves each place and how much a day out from it
 * takes (core/Habits).
 *
 * On arriving at one of the owner's places (30 s later, after the place's own settings went
 * out) or on plugging in there, with changes allowed and a usual departure in the next day:
 * - Just enough for tomorrow: the AC limit goes down to that weekday's usual use plus a margin
 *   (core/JustInTime.enough, at least 50 %), so the battery isn't held high for nothing; when
 *   the level already covers it, the car doesn't charge at all that night.
 * - Ready just in time: the car's own off-peak schedule is set to "charge only during off-peak"
 *   from the start JustInTime works out, so the charge ends shortly before the departure; the
 *   car waits by itself while the head unit sleeps.
 * - Warm the car: on a cold night (outside temperature below the owner's choice), a departure
 *   with climate (and defrost below freezing) at the usual time, in a free departure slot, so the
 *   car warms up from the wall.
 *
 * What the car had is kept, and put back on unplugging or leaving the place unplugged (all of it)
 * or when a part's switch goes off (that part). A limit changed since (by hand, a place, a full
 * charge) is left as it is, and so is a schedule changed since in the car's own screen, ccNC or
 * Bluelink (handsOff). Only setTargetSOC, setEconomicChargeTime and setDepartTimeNClimateSet,
 * through CarWriter (logged, read back).
 */
final class SmartCharge {
    private SmartCharge() { }

    /** charging ends this long before the usual departure (min) */
    static final int BUFFER = 30;

    /** what the Smart charging section and the Charging page show */
    static volatile String status = "";
    /** the plan the car has now (null: none of ours) */
    static volatile JustInTime.Plan active;
    /** tonight as a picture: on its own vs. with Smart charging (null: nothing planned) */
    private static volatile com.nemesis.kilowatch.core.Tonight tonight;
    private static volatile boolean tonightRead;

    /** the preview's own picture (no car) */
    static void showTonight(com.nemesis.kilowatch.core.Tonight t) { tonight = t; tonightRead = true; }

    static com.nemesis.kilowatch.core.Tonight tonight(Context c) {
        if (!tonightRead) { tonight = com.nemesis.kilowatch.core.Tonight.decode(prefs(c).getString("smartTonight", null)); tonightRead = true; }
        return tonight;
    }

    private static volatile boolean busy;
    private static long pendingAt;          // an arrival's plan, due then
    private static String lastWhere = "";
    private static long restoreTried;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean on(Context c) { return prefs(c).getBoolean("smartOn", false); }

    /** no longer a choice; a longer one picked in 0.1.0 stays */
    static int buffer(Context c) { return Math.max(BUFFER, prefs(c).getInt("smartBuffer", BUFFER)); }

    static final int[] EXTRAS = { 20, 30, 40 };
    /** "Ready just in time" never holds a charge back below this level: the car's own schedule decides, as without Kilowatch */
    static final int FLOOR_MIN = 30, FLOOR_MAX = 80;
    static int floor(Context c) { return Math.max(FLOOR_MIN, Math.min(FLOOR_MAX, prefs(c).getInt("smartFloor", FLOOR_MIN))); }
    /** the home charger's speed as the owner typed it (kW), NaN: learned */
    static float ownKw(Context c) { return prefs(c).getFloat("smartKw", Float.NaN); }
    /** just enough for tomorrow: the AC limit lowered to a usual day's use plus extra */
    static boolean enough(Context c) { return prefs(c).getBoolean("smartEnough", false); }
    static int extra(Context c) { return Math.max(EXTRAS[0], prefs(c).getInt("smartExtra", EXTRAS[0])); }
    /** warm the car before leaving, when the outside temperature is below warmBelow (°C; WARM_ALWAYS: always) */
    static boolean warm(Context c) { return prefs(c).getBoolean("smartWarm", false); }
    static int warmBelow(Context c) { return prefs(c).getInt("smartWarmBelow", 10); }
    /** the climate temperature to warm to (ChargePlan coding); -1: the car's own for that departure */
    static int warmTemp(Context c) { int t = prefs(c).getInt("smartWarmTemp", -1); return ChargePlan.tempOk(t) ? t : -1; }
    static boolean any(Context c) { return on(c) || enough(c) || warm(c); }
    /** the owner's home: the first place (it can be renamed) */
    static String home(Context c) { return Plans.all(c)[0].name; }
    static boolean homeSpot(Context c) { return com.nemesis.kilowatch.core.Geofence.hasSpot(Plans.all(c)[0]); }
    /** any of the owner's places has a spot (the other parts work at all of them) */
    static boolean anySpot(Context c) {
        ChargePlan[] all = Plans.all(c);
        for (int i = 0; i < all.length - 1; i++) if (com.nemesis.kilowatch.core.Geofence.hasSpot(all[i])) return true;
        return false;
    }
    /** "Ready just in time" holds a charge back at home only: a shared charger may end an idle session or charge for it */
    static boolean holdsAt(Context c, String where) { return where.equals(home(c)); }
    /** the car's schedule or limit is ours now and not skipped: "Skip tonight" is offered */
    static boolean holding(Context c) {
        SharedPreferences p = prefs(c);
        int pend = pending(p) & (p.contains("smartHands") ? LIMIT : SCHED | LIMIT);
        return (active != null || pend != 0) && !p.contains("smartSkip");
    }
    /** a night of ours that ended this far under its limit pauses "Ready just in time" at that place */
    static final int MISS_MARGIN = 5;
    /** unplugged, the warm-up runs on the battery: only set then at this level or more */
    static final int WARM_UNPLUGGED_MIN = 50;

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
            if (unplugged) {
                missedCheck(c, p, s);
                p.edit().remove("smartSkip").remove("smartReplan").apply();   // "smartHands" goes once the schedule is dealt with (clear)
            }
            // an unplug is seen on one sample only: keep it until everything is back
            if (unplugged && (pending(p) != 0 || busy)) p.edit().putBoolean("smartBack", true).apply();
        }

        // putting the car's settings back: all of them on unplugging or leaving, or before changes are
        // switched off; a part when its switch goes off; schedule and limit on "Skip tonight"
        int pend = pending(p);
        String at = p.getString("smartPlace", "");
        String skip = p.getString("smartSkip", "");
        if (!skip.isEmpty() && !s.plugged && !skip.equals(where)) { p.edit().remove("smartSkip").apply(); skip = ""; }
        if (pend == 0 && !busy && p.getBoolean("smartBack", false)) p.edit().remove("smartBack").apply();
        if (pend == 0 && !busy && p.getBoolean("smartOffAfter", false)) changesOff(c, p);
        if (pend != 0 && !busy) {
            int parts = p.getBoolean("smartBack", false) || p.getBoolean("smartOffAfter", false) || (!s.plugged && !at.equals(where)) ? pend
                : (on(c) ? 0 : SCHED) | (enough(c) ? 0 : LIMIT) | (warm(c) ? 0 : DEP) | (!skip.isEmpty() && skip.equals(at) ? SCHED | LIMIT : 0);
            if ((parts & pend) != 0) {
                if (s.time - restoreTried > 60000) { restoreTried = s.time; restore(c, s, parts); }
                return;
            }
        }

        // someone else changed the schedule (the car's own screen, ccNC, Bluelink): it's theirs tonight
        if ((pend & SCHED) != 0 && !busy) handsOff(c, p, s);

        // tonight's start no longer fits: the limit went up since it was planned (by hand, a preset,
        // "100% once"): the car's own schedule back, then the schedule planned again for the new limit
        if ((pend & SCHED) != 0 && !busy && s.plugged && at.equals(where) && !p.contains("smartHands")) {
            int forL = p.getInt("smartFor", -1);
            if (forL > 0 && s.targetAc > forL && s.time - p.getLong("smartAt", 0) > 120000 && s.time - restoreTried > 60000) {
                restoreTried = s.time;
                p.edit().putBoolean("smartReplan", true).apply();
                CarWriter.log(c, "smart charging: the limit is now " + s.targetAc + "%, tonight was planned for " + forL + "%: planning again");
                restore(c, s, SCHED);
                return;
            }
        }
        if (p.getBoolean("smartReplan", false) && !busy && (pend & SCHED) == 0) {
            p.edit().remove("smartReplan").apply();
            if (s.plugged && own && on(c) && skip.isEmpty()) plan(c, s, where, SCHED);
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
        if (busy && any(c) && own) { pendingAt = s.time + 5000; return; }   // a change still going out: shortly
        if (!any(c) || !own || s.fast) return;
        if (where.equals(skip)) { status = "Skipped tonight at " + where + ": the car's own schedule and limit"; return; }
        if (pend != 0 && at.equals(where)) {
            // already planned for this stay; planned on arriving, the warm-up may have waited for the plug
            if (pluggedIn && warm(c) && (pend & DEP) == 0 && p.getBoolean("smartWarmLater", false)) plan(c, s, where, DEP);
            return;
        }
        plan(c, s, where, SCHED | LIMIT | DEP);
    }

    /** our schedule read back differently for this long, on readings in a row, before it counts as changed */
    static final long HANDS_MS = 10000;
    private static long handsSince;

    /**
     * Whether the off-peak schedule Smart charging sent is still in the car. Only judged once the car
     * has shown it (so a slow or refused change isn't taken for someone else's), and never on a
     * schedule the car isn't reporting. Changed: the plan is over, nothing is planned again this
     * stay, and what was set elsewhere isn't undone later (core/Handover).
     */
    private static void handsOff(Context c, SharedPreferences p, Snapshot s) {
        if (p.contains("smartHands")) return;
        ChargePlan sent = parsePrev(p.getString("smartSched", ""));
        ChargePlan car = ChargePlan.fromCar(s);
        if (sent == null || !car.hasOffPeak()) { handsSince = 0; return; }
        if (com.nemesis.kilowatch.core.Handover.ours(car, sent)) {
            handsSince = 0;
            if (!p.getBoolean("smartSeen", false)) p.edit().putBoolean("smartSeen", true).apply();
            return;
        }
        if (!p.getBoolean("smartSeen", false)) return;
        if (handsSince == 0 || s.time < handsSince) { handsSince = s.time; return; }
        if (s.time - handsSince < HANDS_MS) return;
        handsSince = 0;
        active = null;
        tonight = null; tonightRead = true;
        p.edit().putBoolean("smartHands", true).remove("smartActive").remove("smartTonight").remove("smartReplan").apply();
        status = "Off-peak hours were changed elsewhere, so Smart charging leaves them alone tonight";
        CarWriter.log(c, "smart charging: the off-peak schedule was changed elsewhere (" + prev(car) + "): left as it is");
        Monitor.notice(status);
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
        return Habits.planKw(where.equals(home(c)) ? ownKw(c) : Float.NaN, learnedRate(c, where));
    }

    private static float learnedRate(Context c, String where) {
        try {
            Snapshot s = Monitor.latest;
            return Habits.rateKw(Monitor.sessions(c).history(), where, s == null || Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh);
        } catch (Throwable t) {
            return Float.NaN;
        }
    }

    /** the parts of the car's settings Smart charging has changed, to put back */
    static final int SCHED = 1, LIMIT = 2, DEP = 4;

    static int pending(SharedPreferences p) {
        return (p.contains("smartPrev") ? SCHED : 0) | (p.contains("smartLimitSet") ? LIMIT : 0) | (p.contains("smartDepPrev") ? DEP : 0);
    }

    private static void plan(final Context c, final Snapshot s, final String where, final int parts) {
        if (!CarWriter.allowed(c)) { status = "Not set: changing settings is off"; return; }
        TimeZone tz = TimeZone.getDefault();
        final long dep = Habits.next(departures(c, where, s.time), s.time, tz);
        final ChargePlan car = ChargePlan.fromCar(s);
        final ChargePlan want = new ChargePlan();
        want.name = "Smart charging";
        final List<String> said = new ArrayList<String>(), why = new ArrayList<String>();
        java.util.Calendar k = java.util.Calendar.getInstance(tz);
        k.setTimeInMillis(dep > 0 ? dep : s.time);
        final int day = Habits.day(k);

        // just enough for tomorrow: the AC limit for the usual day out from here
        int chargeTo = s.targetAc;
        int lowered = -1;
        if ((parts & LIMIT) != 0 && enough(c)) {
            com.nemesis.kilowatch.core.FullCharge fc = FullChargeControl.get(c);
            if (dep < 0) why.add("no usual departure in the next day");
            else if (fc.active() || fc.once) why.add("a full charge is under way");
            else if (s.targetAc <= 0) why.add("the car hasn't reported its limit yet");
            else {
                float need = Habits.dayNeed(events(c), where, s.time, tz)[day];
                int t = JustInTime.enough(need, extra(c), s.targetAc);
                if (Float.isNaN(need)) why.add("a usual day's use still to learn");
                else if (t < 0) why.add("tomorrow usually needs your whole limit");
                else {
                    lowered = t; chargeTo = t; want.acLimit = t;
                    said.add(s.soc >= t - 0.5f ? "no charge needed: " + Math.round(s.soc) + "% covers tomorrow (usually " + Math.round(need) + "%)"
                        : "AC limit " + t + "% for tomorrow (usually uses " + Math.round(need) + "%)");
                }
            }
        }

        // ready just in time: the car's own off-peak schedule, only charge from the start worked out
        JustInTime.Plan plan = null;
        String paused = paused(c, where);
        if ((parts & SCHED) == 0 || !on(c)) {
            // not this part
        } else if (!holdsAt(c, where)) {
            why.add("ready just in time works at " + home(c) + " only");
        } else if (paused != null) {
            why.add(paused);
        } else if (s.soc < floor(c)) {
            // the battery is low: leave it to the car's own schedule (at once, or its own off-peak hours). The car's schedule can't
            // "charge to the floor, then wait" without the head unit awake to change it mid-charge,
            // so below the floor the charge isn't held back at all
            why.add(Math.round(s.soc) + "% is below " + floor(c) + "%, so the car's own schedule decides");
        } else if (s.soc < chargeTo - 0.5f) {
            if (!car.hasOffPeak()) why.add("the car hasn't reported its off-peak schedule yet");
            else {
                int[] owner = null;
                boolean ownerOnly = false;
                if (ChargePlan.modeOn(car.offPeakMode)) {
                    owner = day >= 5 ? car.weekend : car.weekday;
                    ownerOnly = car.offPeakMode == ChargePlan.MODE_ONLY;
                }
                float cap = Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
                plan = JustInTime.plan(s.time, s.soc, chargeTo, cap, rate(c, where), dep, buffer(c), owner, ownerOnly, tz);
                if (plan == null) why.add(JustInTime.why);
                else {
                    want.weekday = new int[] { plan.startMin, plan.endMin };
                    want.weekend = new int[] { plan.startMin, plan.endMin };
                    want.offPeakMode = ChargePlan.MODE_ONLY;
                    want.exactMode = true;
                    said.add("starts " + Habits.clock(plan.startMin) + ", ready by " + Format.clock(plan.ready));
                }
            }
        }

        // warm the car before leaving: a departure with climate at the usual time, on a cold night
        int slot = -1;
        boolean warmLater = false;
        if ((parts & DEP) != 0 && warm(c) && dep > 0) {
            int below = warmBelow(c);
            float out = s.outsideC;
            if (!s.plugged && s.soc < WARM_UNPLUGGED_MIN) {
                // unplugged it would run on the battery: wait for the plug
                why.add("not plugged in at " + Math.round(s.soc) + "%: the warm-up waits for the plug");
                warmLater = true;
            } else if (below < WARM_ALWAYS && Float.isNaN(out)) why.add("no outside temperature yet");
            else if (below < WARM_ALWAYS && out >= below) why.add("not cold enough to warm the car (" + temp(out, s.fahrenheit) + ")");
            else if (!car.hasDepartures()) why.add("the car hasn't reported its departures yet");
            else {
                ChargePlan.Departure d = new ChargePlan.Departure();
                d.set = true; d.on = true; d.climate = true;
                d.defrost = !Float.isNaN(out) && out < 0;
                d.temp = warmTemp(c);
                k.setTimeInMillis(dep);
                d.minutes = (k.get(java.util.Calendar.HOUR_OF_DAY) * 60 + k.get(java.util.Calendar.MINUTE)) / 10 * 10;
                d.days[day] = true;
                if (covered(car, d)) why.add("your own departure already warms the car then");
                else if (car.deps[0].on && car.deps[1].on) why.add("both of the car's departures are in use");
                else {
                    slot = !car.deps[0].on ? 0 : 1;
                    want.deps[slot] = d;
                    said.add("warms the car" + (ChargePlan.tempOk(d.temp) ? " to " + ChargePlan.temp(d.temp, s.fahrenheit) : "")
                        + " for " + Format.clock(dep) + (d.defrost ? " with defrost" : ""));
                }
            }
        }

        if (said.isEmpty()) {
            status = "At " + where + ": charging as usual" + (why.isEmpty() ? "" : " (" + join(why, "; ") + ")");
            return;
        }
        final Changes ch = Changes.between(car, want);
        final JustInTime.Plan fPlan = plan;
        int[] ownerWin = car.hasOffPeak() && ChargePlan.modeOn(car.offPeakMode) ? (day >= 5 ? car.weekend : car.weekday) : null;
        float capKwh = Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
        // the picture: tonight's schedule (planned now, or kept from before) and the warm-up (now, or kept)
        com.nemesis.kilowatch.core.Tonight old = tonight(c);
        final com.nemesis.kilowatch.core.Tonight pic = com.nemesis.kilowatch.core.Tonight.build(where, s.time, s.soc, s.targetAc,
            lowered > 0 ? lowered : s.targetAc, capKwh, rate(c, where), dep, ownerWin, (parts & SCHED) != 0 ? plan : active, tz);
        if (slot >= 0) { pic.warm = true; pic.defrost = want.deps[slot].defrost; pic.warmTemp = want.deps[slot].temp; }
        else if ((parts & DEP) == 0 && old != null && old.warm) { pic.warm = true; pic.defrost = old.defrost; pic.warmTemp = old.warmTemp; }
        final int fLowered = lowered, fSlot = slot, fFor = chargeTo;
        final boolean fWarmLater = warmLater;
        final String what = join(said, "; ") + (dep > 0 ? " (you usually leave at " + Format.clock(dep) + ")" : "");
        final String skipped = why.isEmpty() ? "" : " · not: " + join(why, "; ");
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    // what the car had, to put back (kept until it is)
                    SharedPreferences p = prefs(c);
                    SharedPreferences.Editor e = p.edit();
                    if (fPlan != null) {
                        if (!p.contains("smartPrev")) e.putString("smartPrev", prev(car));
                        e.putString("smartSched", prev(want)).remove("smartSeen").remove("smartHands");
                    }
                    if (fLowered > 0) {
                        if (!p.contains("smartLimitPrev")) e.putInt("smartLimitPrev", car.acLimit);
                        e.putInt("smartLimitSet", fLowered);
                    }
                    if (fSlot >= 0) {
                        if (!p.contains("smartDepPrev")) e.putString("smartDepPrev", depStr(car.deps[fSlot])).putInt("smartDepSlot", fSlot);
                        e.putInt("smartDepSet", want.deps[fSlot].minutes);
                    }
                    e.apply();
                    CarWriter.log(c, "smart charging: " + where + ", " + what + (fPlan == null ? "" : String.format(java.util.Locale.US,
                        "; %.1f kWh at %.1f kW", fPlan.kwh, fPlan.kwh / fPlan.hours * 1.15f)));
                    List<String> r = ch.none() ? null : CarWriter.send(c, new HevSource(), ch);
                    e = p.edit().putString("smartPlace", where).putString("smartTonight", pic.encode());
                    tonight = pic; tonightRead = true;
                    if (fPlan != null) e.putString("smartActive", save(fPlan)).putInt("smartFor", fFor).putLong("smartAt", s.time);
                    if (fSlot >= 0) e.remove("smartWarmLater");
                    else if (fWarmLater) e.putBoolean("smartWarmLater", true);
                    e.apply();
                    if (fPlan != null) active = fPlan;
                    status = "At " + where + ": " + what + skipped;
                    Monitor.notice("Smart charging: " + what + (r == null || r.isEmpty() ? "" : ". " + r.get(r.size() - 1)));
                } finally {
                    busy = false;
                }
            }
        }, "kilowatch-smart").start();
    }

    /**
     * "Skip tonight" (the Charging page, while Smart charging holds the car): the car's own schedule
     * and limit go back on the next sample, and nothing is held back again until the car is
     * unplugged or leaves. The warm-up stays.
     */
    static void skip(Context c) {
        SharedPreferences p = prefs(c);
        String at = p.getString("smartPlace", "");
        if (at.isEmpty()) at = Monitor.place;
        p.edit().putString("smartSkip", at).remove("smartReplan").apply();
        restoreTried = 0;
        status = "Skipped tonight at " + at + ": the car's own schedule and limit";
        CarWriter.log(c, "smart charging: skipped tonight at " + at);
    }

    /**
     * Before "Let Kilowatch change charge settings" goes off: whatever Smart charging changed goes
     * back first (afterwards it couldn't, and the car would keep, say, "charge only 3-10 AM" at
     * every charger), then the switch goes off. False when there's nothing to put back.
     */
    static boolean putBackThenOff(Context c) {
        SharedPreferences p = prefs(c);
        if (pending(p) == 0) return false;
        p.edit().putBoolean("smartOffAfter", true).apply();
        restoreTried = 0;
        status = "Putting Smart charging's changes back, then changes go off";
        return true;
    }

    static boolean offPending(Context c) { return prefs(c).getBoolean("smartOffAfter", false); }

    private static void changesOff(Context c, SharedPreferences p) {
        p.edit().remove("smartOffAfter").putBoolean("allowChanges", false).apply();
        CarWriter.log(c, "changes off (after Smart charging put the car's settings back)");
        status = "";
    }

    /**
     * At unplugging: a night of ours that should have been ready by now but is well under the limit
     * it planned for (the charger or the car didn't start, or it charged slower than learned) pauses
     * "Ready just in time" at that place until the owner resumes it. An unplug
     * seen before the planned end isn't counted: the charge hadn't had its time.
     */
    static void missedCheck(Context c, SharedPreferences p, Snapshot s) {
        JustInTime.Plan a = active;
        int forL = p.getInt("smartFor", -1);
        String at = p.getString("smartPlace", "");
        if (a == null || !p.contains("smartPrev") || forL <= 0 || at.isEmpty() || s.time < a.ready) return;
        if (CarWriter.cancelled(c)) return;   // the owner stopped it: not the charger's doing
        int want = s.targetAc > 0 ? Math.min(forL, s.targetAc) : forL;   // a limit lowered since (a stop) counts
        if (s.soc >= want - MISS_MARGIN) return;
        p.edit().putString("smartPaused:" + at, s.time + "," + Math.round(s.soc) + "," + want).apply();
        CarWriter.log(c, "smart charging: " + at + " ended at " + Math.round(s.soc) + "%, planned " + want + "%: ready just in time paused there");
        Monitor.notice("Smart charging paused at " + at + ": the charge ended at " + Math.round(s.soc) + "%, not " + want + "%");
    }

    /** why "Ready just in time" is paused at a place, or null */
    static String paused(Context c, String where) {
        String t = prefs(c).getString("smartPaused:" + where, null);
        if (t == null) return null;
        try {
            String[] x = t.split(",");
            return "paused at " + where + ": a night ended at " + x[1] + "%, not " + x[2] + "%";
        } catch (RuntimeException e) {
            return "paused at " + where;
        }
    }

    /** the places where it's paused */
    static List<String> pausedPlaces(Context c) {
        List<String> out = new ArrayList<String>();
        for (String k : prefs(c).getAll().keySet()) if (k.startsWith("smartPaused:")) out.add(k.substring(12));
        return out;
    }

    static void resume(Context c, String where) {
        prefs(c).edit().remove("smartPaused:" + where).apply();
        CarWriter.log(c, "smart charging: ready just in time resumed at " + where);
    }

    /** the car's own departure already warms it on that day, within 30 min before */
    static boolean covered(ChargePlan car, ChargePlan.Departure d) {
        int day = 0;
        while (day < 7 && !d.days[day]) day++;
        for (ChargePlan.Departure o : car.deps)
            if (o.on && o.climate && day < 7 && o.days[day] && o.minutes <= d.minutes && d.minutes - o.minutes <= 30) return true;
        return false;
    }

    static final int WARM_ALWAYS = 99;

    static String temp(float c, boolean f) {
        return Float.isNaN(c) ? "" : f ? Math.round(c * 1.8f + 32) + "°F" : Math.round(c) + "°C";
    }

    private static String join(List<String> l, String sep) {
        StringBuilder b = new StringBuilder();
        for (String x : l) b.append(b.length() > 0 ? sep : "").append(x);
        return b.toString();
    }

    /** the car's settings back as they were, for the parts given (only those Smart charging changed) */
    private static void restore(final Context c, Snapshot s, int parts) {
        final SharedPreferences p = prefs(c);
        int now = parts & pending(p);
        if (now == 0) return;
        if (!CarWriter.allowed(c)) { status = "Can't put the car's settings back: changing settings is off"; return; }
        final ChargePlan car = ChargePlan.fromCar(s);
        // what the car isn't reporting right now waits (tried again a minute later): it can't be told
        // whether it's still ours, and forgetting it would leave our night in the car
        if (!car.hasOffPeak()) now &= ~SCHED;
        if (!car.hasDepartures()) now &= ~DEP;
        if (car.acLimit <= 0) now &= ~LIMIT;
        final int todo = now;
        if (todo == 0) return;
        final ChargePlan back = new ChargePlan();
        back.name = "The car's own settings";
        final List<String> what = new ArrayList<String>();
        if ((todo & SCHED) != 0) {
            ChargePlan b = parsePrev(p.getString("smartPrev", ""));
            ChargePlan sent = parsePrev(p.getString("smartSched", ""));
            if (b != null && sent != null && p.getBoolean("smartSeen", false)) {
                boolean ours = com.nemesis.kilowatch.core.Handover.ours(car, sent);
                b = com.nemesis.kilowatch.core.Handover.back(car, sent, b);   // not what was changed elsewhere since
                if (ours) what.add("off-peak schedule (" + ChargePlan.modeName(b.offPeakMode) + ")");
                else if (!Changes.between(car, b).none()) what.add("your off-peak hours, with the option chosen since (" + ChargePlan.modeName(car.offPeakMode) + ")");
            } else if (b != null) what.add("off-peak schedule (" + ChargePlan.modeName(b.offPeakMode) + ")");
            if (b != null) { back.weekday = b.weekday; back.weekend = b.weekend; back.offPeakMode = b.offPeakMode; back.exactMode = true; }
        }
        if ((todo & LIMIT) != 0) {
            int was = p.getInt("smartLimitPrev", -1), set = p.getInt("smartLimitSet", -1);
            // only while the car still has ours: a limit changed since (by hand, a place, a full charge) stays
            if (was > 0 && car.acLimit == set) { back.acLimit = was; what.add("AC limit " + was + "%"); }
        }
        if ((todo & DEP) != 0) {
            int k = p.getInt("smartDepSlot", 0);
            ChargePlan.Departure d = parseDep(p.getString("smartDepPrev", ""));
            // only while the slot still has ours: a departure changed in the car since stays
            int set = p.getInt("smartDepSet", -1);
            if (d != null && car.hasDepartures() && k >= 0 && k < 2 && car.deps[k].on && car.deps[k].minutes == set) {
                back.deps[k] = d; what.add("departure " + (k + 1));
            }
        }
        final Changes ch = Changes.between(car, back);
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    List<String> r = ch.none() ? null : CarWriter.send(c, new HevSource(), ch);
                    CarWriter.log(c, "smart charging: put back " + (what.isEmpty() ? "nothing (changed since)" : join(what, ", ")));
                    clear(p, todo);
                    status = what.isEmpty() ? "" : "Put back: " + join(what, ", ");
                    if (r != null && !r.isEmpty()) Monitor.notice("Smart charging: " + r.get(r.size() - 1));
                } finally {
                    busy = false;
                }
            }
        }, "kilowatch-smart").start();
    }

    private static void clear(SharedPreferences p, int parts) {
        SharedPreferences.Editor e = p.edit();
        if ((parts & SCHED) != 0) { e.remove("smartPrev").remove("smartActive").remove("smartFor").remove("smartAt").remove("smartSched").remove("smartSeen").remove("smartHands"); active = null; handsSince = 0; }
        if ((parts & LIMIT) != 0) e.remove("smartLimitPrev").remove("smartLimitSet");
        if ((parts & DEP) != 0) e.remove("smartDepPrev").remove("smartDepSlot").remove("smartDepSet");
        e.apply();
        if (pending(p) == 0) {
            p.edit().remove("smartPlace").remove("smartBack").remove("smartTonight").remove("smartWarmLater").apply();
            tonight = null; tonightRead = true;
        }
    }

    /** a departure as "on,minutes,days(1/0 x7),climate,defrost,temp" (temp as the car had it, any value) */
    static String depStr(ChargePlan.Departure d) {
        StringBuilder b = new StringBuilder();
        for (boolean x : d.days) b.append(x ? '1' : '0');
        return (d.on ? 1 : 0) + "," + d.minutes + "," + b + "," + (d.climate ? 1 : 0) + "," + (d.defrost ? 1 : 0) + "," + d.temp;
    }

    static ChargePlan.Departure parseDep(String t) {
        try {
            String[] x = t.split(",");
            ChargePlan.Departure d = new ChargePlan.Departure();
            d.on = x[0].equals("1");
            d.minutes = Integer.parseInt(x[1]);
            for (int i = 0; i < 7; i++) d.days[i] = x[2].charAt(i) == '1';
            d.climate = x[3].equals("1");
            d.defrost = x[4].equals("1");
            if (x.length > 5) d.temp = Integer.parseInt(x[5]);   // put back exactly as it was
            d.set = true;
            return d;
        } catch (RuntimeException e) {
            return null;
        }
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
