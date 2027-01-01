package com.nemesis.kilowatch;

import com.nemesis.kilowatch.core.Level;
import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.Decoder;
import com.nemesis.kilowatch.core.DepartureSchedule;
import com.nemesis.kilowatch.core.Habits;
import com.nemesis.kilowatch.core.JustInTime;
import com.nemesis.kilowatch.core.Snapshot;
import com.nemesis.kilowatch.core.Tonight;
import com.nemesis.kilowatch.core.PlanStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * Smart Charging (Settings > Smart Charging, each part off by default).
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
 * Departure Schedule at Home waits for plug-in and reads both slots without changing them.
 * With no departure in 24 h, use Charge Now, a temporary profile or a short recurring window.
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

    /** what the Smart Charging section and the Charging page show */
    static volatile String status = "";
    /** the plan the car has now (null: none of ours) */
    static volatile JustInTime.Plan active;
    /** tonight as a picture: on its own vs. with Smart Charging (null: nothing planned) */
    private static volatile com.nemesis.kilowatch.core.Tonight tonight;
    private static volatile boolean tonightRead;

    /** the preview's own picture (no car) */
    static void showTonight(com.nemesis.kilowatch.core.Tonight t) { tonight = t; tonightRead = true; }

    static com.nemesis.kilowatch.core.Tonight tonight(Context c) {
        if (!tonightRead) { tonight = com.nemesis.kilowatch.core.Tonight.decode(prefs(c).getString("smartTonight", null)); tonightRead = true; }
        return tonight;
    }

    static PlanStatus live(Context c, Snapshot s) {
        return new PlanStatus(s, tonight(c), active);
    }

    private static volatile boolean busy;
    private static long pendingAt;          // an arrival's plan, due then
    private static long lastOutOfPark, parkRequest;

    // A car already in Park at startup isn't an arrival. Allow a late Home fix or place write.
    private static boolean parkDue(Snapshot s) {
        Integer gear = s.raw.get("MICOM_GEAR_P");
        if (s.plugged || s.fast || s.asleep) {
            lastOutOfPark = parkRequest = 0;
        } else if (Integer.valueOf(0).equals(gear)) {
            lastOutOfPark = s.time;
            parkRequest = 0;
        } else if (s.park && lastOutOfPark != 0) {
            long age = s.time - lastOutOfPark;
            lastOutOfPark = 0;
            if (age >= 0 && age <= 30000) parkRequest = s.time;
        }
        return s.park && parkRequest != 0 && s.time >= parkRequest && s.time - parkRequest <= 30000;
    }

    /**
     * ms after a plug-in before anything goes to the car: an EV6 left off-peak hours unanswered four times, each sent in the
     * second it was plugged in, and took every one sent 10 s or more after (its owner's log, 2026-12-29). Only the off-car tests shorten it
     */
    static long plugWait = 10000;
    /** hours the car didn't take are sent again this long after, this many times in all */
    static final long AGAIN_MS = 15000;
    static final int SENDS = 3;
    /** the car can say "unplugged" for a second when its schedule changes (an EV6's log, 2026-12-29): this soon after we sent one, an unplug counts once it lasts */
    static final long BLIP_MS = 120000;
    private static long wroteAt, unplugAt;

    private static String lastWhere = "";
    private static long restoreTried;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    static boolean on(Context c) { return prefs(c).getBoolean("smartOn", false); }

    static boolean scheduled(Context c) { return on(c) && prefs(c).getBoolean("smartScheduled", false); }

    // Explicit requests run on the monitor's next sample, never from a stale UI snapshot.
    private static volatile boolean reapply;

    static void setReady(Context c, boolean enabled) {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit().putBoolean("smartOn", enabled);
        if (enabled && p.getBoolean("smartScheduled", false)) e.remove("smartInputs");
        e.apply();
        reapply = enabled && p.contains("smartHands") && scheduled(c);
    }

    static boolean vehicleHours(Context c, Snapshot s) {
        SharedPreferences p = prefs(c);
        return scheduled(c) && p.contains("smartHands") && s != null && s.plugged && !s.fast
            && holdsAt(c, Monitor.place) && Monitor.place.equals(p.getString("smartPlace", ""))
            && !p.contains("smartSkip") && !p.contains("smartBack") && !offPending(c);
    }

    static void reapply(Context c) {
        if (prefs(c).contains("smartHands")) reapply = true;
    }

    static final int HOLD = -2;
    static boolean stopWait(Context c) { return prefs(c).getInt("smartStopWait", 0) == 1; }

    /** -1 means Charge Now. Otherwise apply the selected quick preset for this plug-in. */
    static int fallback(Context c) {
        int n = prefs(c).getInt("smartFallback", -1);
        return n == HOLD || n >= 0 && n < Plans.PRESETS ? n : -1;
    }

    // Keep the old safety defaults until an owner explicitly selects a smaller value.
    static int buffer(Context c) {
        int old = Math.max(BUFFER, prefs(c).getInt("smartBuffer", BUFFER));
        return Math.max(5, Math.min(60, prefs(c).getInt("readyMargin", old)));
    }

    /** "Ready just in time" never holds a charge back below this level: the car's own schedule decides, as without Kilowatch */
    static final int FLOOR_MIN = 30, FLOOR_MAX = 80;
    static int floor(Context c) { return Math.max(FLOOR_MIN, Math.min(FLOOR_MAX, prefs(c).getInt("smartFloor", FLOOR_MIN))); }
    /** the home charger's speed as the owner typed it (kW), NaN: learned */
    static float ownKw(Context c) { return prefs(c).getFloat("smartKw", Float.NaN); }
    /** just enough for tomorrow: the AC limit lowered to a usual day's use plus extra */
    static boolean enough(Context c) { return prefs(c).getBoolean("smartEnough", false); }
    static int extra(Context c) {
        int old = Math.max(20, prefs(c).getInt("smartExtra", 20));
        return Math.max(10, Math.min(90, prefs(c).getInt("dayBuffer", old)));
    }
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
        int pend = pending(p) & (p.contains("smartHands") ? LIMIT : SCHED | LIMIT | FALLBACK);
        return (p.contains("smartBelow") || active != null || pend != 0) && !p.contains("smartSkip");
    }
    /** a night of ours that ended this far under its limit pauses "Ready just in time" at that place */
    static final int MISS_MARGIN = 5;
    /** unplugged, the warm-up runs on the battery: only set then at this level or more */
    static final int WARM_UNPLUGGED_MIN = 50;

    // A schedule change can drop the plug indication for one or two seconds.
    // Require multiple explicit unplug readings during a hold or just after setting a departure window.
    // A sleep, restart or missing reading cannot count as continuous evidence.
    private static long unplugSince, lastUnplug;
    private static final long UNPLUG_MS = 3000L, REARM_MS = 120000L;

    private static boolean checkingScheduleUnplug(SharedPreferences p, Snapshot s) {
        long age = s.time - p.getLong("smartAt", 0);
        boolean settling = p.contains("smartInputs") && p.contains("smartPrev")
            && (busy || unplugSince != 0 || (age >= 0 && age < REARM_MS));
        if (s.plugged || (!p.contains("smartRelease") && !settling) || !p.getBoolean("evPlugged", false)) {
            unplugSince = lastUnplug = 0;
            return false;
        }
        if (s.asleep || Float.isNaN(s.soc) || !Integer.valueOf(0).equals(s.raw.get("STD_CHA"))) {
            unplugSince = lastUnplug = 0;
            return true;
        }
        if (lastUnplug == 0 || s.time < lastUnplug || s.time - lastUnplug > 10000) {
            unplugSince = s.time;
        }
        lastUnplug = s.time;
        return s.time - unplugSince < UNPLUG_MS;
    }

    /** every sample, from Monitor */
    static void step(Context c, Snapshot s) {
        SharedPreferences p = prefs(c);
        boolean atPark = parkDue(s);
        boolean checking = checkingScheduleUnplug(p, s);
        if (Float.isNaN(s.soc) || s.asleep) return;
        if (active == null) active = load(p);
        String where = Monitor.place;
        boolean own = own(c, where);

        if (s.plugged || !p.getBoolean("evPlugged", false) || wroteAt == 0 || s.time < wroteAt || s.time - wroteAt > BLIP_MS) unplugAt = 0;
        else {
            if (unplugAt == 0 || s.time < unplugAt) unplugAt = s.time;
            if (s.time - unplugAt < UNPLUG_MS) return;   // the next reading says; after a restart it's seen again
        }

        // plug-ins and unplugs, for learning
        boolean unplugged = false, pluggedIn = false;
        if (!p.contains("evPlugged")) p.edit().putBoolean("evPlugged", s.plugged).apply();
        else if (!checking && p.getBoolean("evPlugged", false) != s.plugged) {
            p.edit().putBoolean("evPlugged", s.plugged).apply();
            Monitor.FileStore store = new Monitor.FileStore(c.getFilesDir());
            store.append(Habits.LOG, new Habits.Event(s.time, s.plugged, where, s.soc).line());
            trim(store);
            unplugged = !s.plugged;
            if (s.plugged) p.edit().putLong("smartPlugAt", s.time + plugWait).apply();   // kept: the head unit may go off before
            if (unplugged) {
                reapply = false;
                p.edit().remove("smartPlugAt").apply();
                missedCheck(c, p, s);
                restoreTried = 0;
                p.edit().remove("smartSkip").remove("smartBelow").remove("smartInputs").remove("smartReplan").apply();
            }
            // an unplug is seen on one sample only: keep it until everything is back
            if (unplugged && (pending(p) != 0 || busy)) p.edit().putBoolean("smartBack", true).apply();
        }
        if (s.plugged && !busy && p.contains("smartPlugAt") && s.time >= p.getLong("smartPlugAt", 0)) {
            pluggedIn = true;
            p.edit().remove("smartPlugAt").apply();
        }

        // putting the car's settings back: all of them on unplugging or leaving, or before changes are
        // switched off; a part when its switch goes off; schedule and limit on "Skip tonight"
        int pend = pending(p);
        String at = p.getString("smartPlace", "");
        String skip = p.getString("smartSkip", "");
        if (!s.plugged && !holdsAt(c, where) && p.contains("smartInputs")) p.edit().remove("smartInputs").apply();
        if (!skip.isEmpty() && !s.plugged && !skip.equals(where)) { p.edit().remove("smartSkip").apply(); skip = ""; }
        if (pend == 0 && !busy && p.getBoolean("smartBack", false)) p.edit().remove("smartBack").apply();
        if (p.getBoolean("smartOffAfter", false) && !busy && othersPending(c)) {   // a stop's and a full charge's limits first: they lie over Smart charging's
            if (s.time - othersTried > 60000 || s.time < othersTried) { othersTried = s.time; putBackOthers(c); }
            return;
        }
        if (pend == 0 && !busy && p.getBoolean("smartOffAfter", false)) changesOff(c, p);
        if (pend != 0 && !busy) {
            int parts = p.getBoolean("smartBack", false) || p.getBoolean("smartOffAfter", false) || (!s.plugged && !at.equals(where)) ? pend
                : (on(c) ? 0 : SCHED | FALLBACK) | (enough(c) ? 0 : LIMIT) | (warm(c) ? 0 : DEP) | (!skip.isEmpty() && skip.equals(at) ? SCHED | LIMIT | FALLBACK : 0);
            if ((parts & pend) != 0) {
                if (s.time - restoreTried > 60000) { restoreTried = s.time; restore(c, s, parts); }
                return;
            }
        }

        // someone else changed the schedule (the car's own screen, ccNC, Bluelink): it's theirs tonight
        if ((pend & SCHED) != 0 && !busy) handsOff(c, p, s);
        if ((pend & SCHED) != 0 && !busy && notTaken(c, p, s)) pend = pending(p);

        // Skip, disabling changes and a pending restoration still take priority.
        if (checking) return;
        if (reapply && !busy && !Monitor.sendingPlace) {
            reapply = false;
            if (vehicleHours(c, s) && CarWriter.allowed(c) && !CarWriter.stopped(c)
                    && CarWriter.doing == 0 && paused(c, where) == null) {
                ChargePlan current = ChargePlan.fromCar(s);
                if (!current.hasOffPeak() || current.offPeakMode < 0 || current.offPeakMode > 3
                        || !current.hasDepartures() || s.targetAc <= 0 || Float.isNaN(rate(c, where))) return;
                // Relinquish the old backup without sending it. The next write
                // snapshots the hours the owner just selected in the vehicle.
                clear(p, SCHED);
                p.edit().putString("smartInputs", scheduleInputs(c, current)).apply();
                plan(c, s, where, SCHED | LIMIT);
                return;
            }
        }
        if (p.contains("smartHands") || CarWriter.stopped(c)) return;
        if (!busy && (pend & SCHED) != 0 && s.plugged && live(c, s).configuredChanged) return;

        // Home only. Remember the slots themselves, not the passage of time. A missing
        // reading isn't an empty schedule. Wait for the place's own write and a fresh poll.
        boolean scheduledHome = scheduled(c) && holdsAt(c, where);
        boolean homeAc = s.plugged && !s.fast && own && holdsAt(c, where) && skip.isEmpty() && CarWriter.allowed(c);
        boolean watchFloor = homeAc && (pend == 0 || at.equals(where)) && on(c) && stopWait(c)
            && (pend & (SCHED | FALLBACK)) == 0 && (s.targetAc <= 0 || s.targetAc > floor(c))
            && paused(c, where) == null;
        if (!watchFloor && p.contains("smartBelow")) p.edit().remove("smartBelow").apply();
        if (watchFloor && s.soc < floor(c) && !p.contains("smartBelow")) p.edit().putBoolean("smartBelow", true).apply();
        boolean crossed = watchFloor && s.soc >= floor(c) && p.contains("smartBelow");
        // Use the same planner as plug-in, after any saved-place commands have settled.
        // Charge Now and temporary profiles remain plug-in actions.
        if (atPark && scheduledHome && own && skip.isEmpty() && CarWriter.allowed(c)
                && pend == 0 && !busy && !Monitor.sendingPlace && paused(c, where) == null) {
            ChargePlan car = ChargePlan.fromCar(s);
            long next = DepartureSchedule.next(car, s.time, TimeZone.getDefault());
            if (next == DepartureSchedule.UNAVAILABLE || !car.hasOffPeak()
                    || car.offPeakMode < 0 || car.offPeakMode > 3 || s.targetAc <= 0 || Float.isNaN(rate(c, where))) return;
            parkRequest = 0;
            restoreTried = 0; // A previous visit must not delay restoration if we leave without plugging in.
            if (next > 0 || fallback(c) == HOLD) plan(c, s, where, SCHED | LIMIT);
            return;
        }
        if (homeAc
                && (scheduledHome || p.contains("smartInputs")) && (pend == 0 || at.equals(where))) {
            if (busy || Monitor.sendingPlace) return;
            ChargePlan car = ChargePlan.fromCar(s);
            long next = scheduledHome ? DepartureSchedule.next(car, s.time, TimeZone.getDefault()) : DepartureSchedule.NONE;
            long release = p.getLong("smartRelease", 0);
            if (release > 0 && (FullChargeControl.get(c).active() || FullChargeControl.get(c).once)) {
                restore(c, s, SCHED);
                return;
            }
            if (release > 0 && s.time >= release && scheduledHome && (next == DepartureSchedule.UNAVAILABLE
                    || !car.hasOffPeak() || car.offPeakMode < 0 || car.offPeakMode > 3 || s.targetAc <= 0)) {
                // The first samples on wake can lack the slots. Keep the existing
                // window until a fresh sample can distinguish missing from empty.
                status = "Waiting for the car’s departure and charging settings";
                return;
            }
            if (release > 0 && s.time >= release && car.hasOffPeak()) {
                // Replace the short window in one write. Restoring first could
                // start charging immediately or lose the one available wake.
                ChargePlan original = parsePrev(p.getString("smartPrev", ""));
                Tonight held = tonight(c);
                TimeZone zone = TimeZone.getDefault();
                if (next == DepartureSchedule.NONE && held != null && original != null
                        && fallback(c) == HOLD && scheduledHome && s.targetAc > 0
                        && s.soc >= floor(c) && s.soc < s.targetAc - 0.5f
                        && !Float.isNaN(rate(c, where)) && paused(c, where) == null
                        && held.departure == DepartureSchedule.upcoming(car, s.time, zone)
                        && scheduleInputs(c, car).equals(p.getString("smartInputs", ""))) {
                    Tonight roll = Tonight.hold(where, s.time, s.soc, s.targetAc, held.departure, zone);
                    roll.minimum = held.minimum;
                    do { release = DepartureSchedule.nextCheck(release, zone); } while (release <= s.time);
                    roll.holdUntil = release;
                    applyFallback(c, where, car, HOLD, roll);
                } else if (next > 0 && original != null && fallback(c) == HOLD && s.targetAc > 0 && s.soc >= floor(c)
                        && !Float.isNaN(rate(c, where)) && paused(c, where) == null) {
                    p.edit().putString("smartInputs", scheduleInputs(c, car)).apply();
                    calculate(c, s, where, SCHED | LIMIT, null, original);
                } else {
                    if (next == DepartureSchedule.UNAVAILABLE) p.edit().remove("smartInputs").apply();
                    restore(c, s, SCHED);
                }
                return;
            }
            if (scheduledHome && (next == DepartureSchedule.UNAVAILABLE || !car.hasOffPeak()
                    || car.offPeakMode < 0 || car.offPeakMode > 3 || s.targetAc <= 0
                    || next == DepartureSchedule.NONE && fallback(c) >= 0 && (car.current < 0 || car.dcLimit <= 0))) {
                status = "Waiting for the car’s departure and charging settings";
                return;
            }
            String inputs = scheduledHome ? scheduleInputs(c, car) : "";
            if (!inputs.equals(p.getString("smartInputs", ""))) {
                if (scheduledHome && p.contains("smartInputs") && s.charging && active != null
                        && next > active.departure && next > s.time && s.time >= active.start) {
                    // A later departure shouldn't interrupt a charge already underway.
                    p.edit().putString("smartInputs", inputs).apply();
                    return;
                }
                if (scheduledHome && next > 0 && pend == SCHED && active != null
                        && !Float.isNaN(rate(c, where))) {
                    ChargePlan original = parsePrev(p.getString("smartPrev", ""));
                    if (original != null) {
                        p.edit().putString("smartInputs", inputs).apply();
                        calculate(c, s, where, SCHED | LIMIT, null, original);
                        return;
                    }
                }
                if (pend != 0) {
                    // Restore even a Learn warm-up slot before using the car's departures.
                    p.edit().remove("smartReplan").apply();
                    restore(c, s, pend);
                    return;
                }
                if (scheduledHome) p.edit().putString("smartInputs", inputs).apply();
                else p.edit().remove("smartInputs").apply();
                pendingAt = 0;
                plan(c, s, where, SCHED | LIMIT | DEP);
                if (crossed) p.edit().remove("smartBelow").apply();
                return;
            }
        }

        if (crossed && !busy && !Monitor.sendingPlace && s.targetAc > 0) {
            ChargePlan read = ChargePlan.fromCar(s);
            if (!read.hasOffPeak() || read.offPeakMode < 0 || read.offPeakMode > 3) return;
            plan(c, s, where, SCHED);
            p.edit().remove("smartBelow").apply();
            return;
        }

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
        if (!any(c) || !own || s.fast || scheduledHome) return;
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

    /**
     * The car can leave hours we sent unanswered: it goes on showing exactly what it had. Then they're sent again, SENDS times
     * in all; after that the plan is dropped and said so, instead of showing a start the car knows nothing of. It's planned
     * again at the next plug-in. True: dropped. Hours that are neither ours nor what it had are somebody else's: left alone.
     */
    private static boolean notTaken(final Context c, final SharedPreferences p, Snapshot s) {
        if (p.getBoolean("smartSeen", false) || p.contains("smartHands") || !p.contains("smartSentAt")) return false;
        final ChargePlan sent = parsePrev(p.getString("smartSched", ""));
        final ChargePlan car = ChargePlan.fromCar(s);
        if (sent == null || !car.hasOffPeak()) return false;
        if (com.nemesis.kilowatch.core.Handover.ours(car, sent) || !prev(car).equals(p.getString("smartPrev", ""))) return false;
        long at = p.getLong("smartSentAt", 0);
        if (s.time >= at && s.time - at < AGAIN_MS) return false;
        int n = p.getInt("smartSends", 1);
        String now = (s.plugged ? "plugged in" : "not plugged in") + (s.charging ? ", charging" : "");
        if (n >= SENDS) {
            CarWriter.log(c, "smart charging: the car didn't take tonight's schedule, sent " + n + " times (" + now + "): dropped");
            clear(p, SCHED);
            p.edit().remove("smartTonight").apply();
            tonight = null; tonightRead = true;
            status = "The car didn't take tonight's schedule, so it charges by its own. Plug in again to retry";
            Monitor.notice("Smart charging: the car didn't take tonight's schedule, so it charges by its own");
            return true;
        }
        final Changes ch = Changes.between(car, sent);
        if (ch.none()) return false;
        p.edit().putInt("smartSends", n + 1).putLong("smartSentAt", s.time).apply();
        CarWriter.log(c, "smart charging: the car still shows its own schedule (" + now + "): sending ours again");
        busy = true;
        wroteAt = s.time;
        new Thread(new Runnable() { public void run() {
            try { CarWriter.send(c, new HevSource(), ch); } finally { busy = false; }
        } }, "kilowatch-smart").start();
        return false;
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
            return Habits.rateKw(Monitor.sessions(c).history(), where, s == null || Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh, scheduled(c) && holdsAt(c, where));
        } catch (Throwable t) {
            return Float.NaN;
        }
    }

    /** the parts of the car's settings Smart Charging has changed, to put back */
    static final int SCHED = 1, LIMIT = 2, DEP = 4, FALLBACK = 8;

    static int pending(SharedPreferences p) {
        return (p.contains("smartPrev") ? SCHED : 0) | (p.contains("smartLimitSet") ? LIMIT : 0) | (p.contains("smartDepPrev") ? DEP : 0) | (p.contains("smartFallbackPrev") ? FALLBACK : 0);
    }

    private static String scheduleInputs(Context c, ChargePlan car) {
        StringBuilder key = new StringBuilder();
        for (ChargePlan.Departure d : car.deps) {
            if (d.on) key.append(d.minutes).append(java.util.Arrays.toString(d.days));
            key.append('|');
        }
        return key.toString() + ownKw(c) + "|" + fallback(c) + "|" + enough(c) + "|" + extra(c) + "|" + floor(c) + "|" + buffer(c) + "|" + stopWait(c);
    }

    private static void applyFallback(final Context c, String where, ChargePlan car, int preset, final Tonight hold) {
        ChargePlan want = preset < 0 ? new ChargePlan() : Plans.preset(c, preset);
        String label = preset < 0 ? "Charge Now" : want.name;
        if (hold != null) {
            int[] window = DepartureSchedule.holdWindow(hold.holdUntil, TimeZone.getDefault());
            want.weekday = want.weekend = window;
            want.exactMode = true;
            want.offPeakMode = ChargePlan.MODE_ONLY;
            label = "Hold and Wait · 10 min at " + Habits.clock(window[0]);
        } else if (ChargePlan.modeOn(car.offPeakMode)) {
            want.exactMode = true;
            want.offPeakMode = 0;
        }
        final Changes ch = Changes.between(car, want);
        status = "No departure within 24 hours · " + label;
        if (hold != null) {
            SharedPreferences sp = prefs(c);
            sp.edit().putString("smartPlace", where).putString("smartPrev", sp.getString("smartPrev", prev(car)))
                .putString("smartSched", prev(want)).remove("smartSeen").remove("smartHands")
                .putLong("smartRelease", hold.holdUntil).putString("smartTonight", hold.encode()).apply();
            if (ch.none()) showTonight(hold);
        } else if (!ch.none()) prefs(c).edit().putString("smartPlace", where).putString("smartFallbackPrev", car.encode())
            .putString("smartFallbackSet", ch.result.encode()).apply();
        if (ch.none()) return;
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    CarWriter.log(c, "smart charging: " + status);
                    List<String> result = CarWriter.send(c, new HevSource(), ch);
                    if (hold != null && Monitor.took(result)) {
                        prefs(c).edit().putBoolean("smartSeen", true).apply();
                        showTonight(hold);
                    }
                    else if (hold != null) {
                        showTonight(null);
                        prefs(c).edit().remove("smartTonight").apply();
                        status = "Hold unconfirmed · restoring your schedule";
                        prefs(c).edit().putBoolean("smartHoldRetry", true).putBoolean("smartBack", true).apply();
                    }
                    if (!result.isEmpty()) Monitor.chargingNotice(c, status + " · " + result.get(result.size() - 1));
                } finally { busy = false; }
            }
        }, "kilowatch-fallback").start();
    }

    /** A read-only Home forecast. No vehicle settings or saved active plan are changed. */
    static final class Forecast {
        Tonight picture;
        String reason = "";
        long departure;
    }

    static Forecast forecast(Context c, Snapshot s) {
        Forecast result = new Forecast();
        String home = home(c);
        if (s == null || Float.isNaN(s.soc) || s.targetAc <= 0 || !ChargePlan.fromCar(s).hasOffPeak())
            result.reason = "Waiting for charge settings from the car";
        else if (!homeSpot(c)) result.reason = "Save a Home spot in Plan first";
        else if (!CarWriter.allowed(c)) result.reason = "Changing charge settings is off";
        else if (home.equals(prefs(c).getString("smartSkip", ""))) result.reason = "Skipped tonight";
        else calculate(c, s, home, SCHED | LIMIT | DEP, result, null);
        return result;
    }

    private static void plan(Context c, Snapshot s, String where, int parts) {
        if (!CarWriter.allowed(c)) { status = "Not set: changing settings is off"; return; }
        calculate(c, s, where, parts, null, null);
    }

    // Both paths use exactly the same scheduling, limit, and climate calculations.
    private static synchronized void calculate(final Context c, final Snapshot s, final String where,
                                               final int parts, Forecast preview, ChargePlan original) {
        TimeZone tz = TimeZone.getDefault();
        final ChargePlan car = ChargePlan.fromCar(s);
        final boolean replacing = original != null;
        final boolean crossing = preview == null && prefs(c).contains("smartBelow") && s.soc >= floor(c);
        ChargePlan hours = replacing ? original : car;
        boolean schedule = scheduled(c) && holdsAt(c, where);
        final long dep = schedule ? DepartureSchedule.next(car, s.time, tz)
            : Habits.next(departures(c, where, s.time), s.time, tz);
        final float kw = rate(c, where);
        if (preview != null) preview.departure = dep;
        if (schedule || preview != null) {
            String unavailable = dep == DepartureSchedule.UNAVAILABLE ? "Waiting for the car’s departure schedule"
                : Float.isNaN(kw) ? "Set charger speed or complete an AC charge at " + where
                : !schedule && dep < 0 ? "Still learning when you leave " + where : null;
            if (unavailable != null) {
                if (preview != null) preview.reason = unavailable; else status = unavailable;
                return;
            }
            if (dep == DepartureSchedule.NONE) {
                int n = fallback(c);
                com.nemesis.kilowatch.core.FullCharge fc = FullChargeControl.get(c);
                if (fc.active() || fc.once) n = -1;
                long later = n == HOLD ? DepartureSchedule.upcoming(car, s.time, tz) : 0;
                String reason = paused(c, where) != null ? "Ready just in time is paused"
                    : n != HOLD ? null
                    : later <= 0 ? "No enabled departure · using the car’s schedule"
                    : s.soc < floor(c) ? "Below minimum · using the car’s schedule"
                    : s.soc >= s.targetAc - 0.5f ? "Already at target" : null;
                boolean beforeFloor = s.soc < floor(c) && stopWait(c) && floor(c) < s.targetAc;
                Tonight hold = later > 0 && (reason == null || beforeFloor && paused(c, where) == null)
                    ? Tonight.hold(where, s.time, s.soc, s.targetAc, later, tz) : null;
                if (hold != null) {
                    if (beforeFloor || crossing) hold.minimum = floor(c);
                    // Never request a hold that would leave too little time even
                    // at the planned wake. Allow the whole temporary window.
                    float capacity = Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
                    float level = beforeFloor ? floor(c) : s.soc;
                    long duration = (long) ((s.targetAc - level) / 100f * capacity / kw * 3600000L);
                    if (DepartureSchedule.finalCheck(hold.holdUntil, later, tz) + 10 * 60000L + duration > later - buffer(c) * 60000L) {
                        hold = null;
                        reason = "Too little time for a hold · using the car’s schedule";
                    }
                }
                if (hold != null && !beforeFloor && preview == null) {
                    SharedPreferences p = prefs(c);
                    long elapsed = s.time - p.getLong("smartHoldRestoredAt", 0);
                    boolean rapid = elapsed >= 0 && elapsed < REARM_MS
                        && p.getLong("smartHoldRestoredFor", 0) == hold.holdUntil;
                    // Allow one genuine quick reconnect. Break repeated cycles
                    // or a retry immediately following a rejected hold.
                    if (rapid && p.getBoolean("smartHoldRetry", false)) {
                        p.edit().putString("smartPaused:" + where, "hold").remove("smartBelow").apply();
                        status = paused(c, where);
                        CarWriter.log(c, "smart charging: " + status);
                        Monitor.notice(status);
                        return;
                    }
                    p.edit().putBoolean("smartHoldRetry", rapid).apply();
                }
                if (preview != null) {
                    preview.picture = hold;
                    if (hold != null) preview.departure = later;
                    preview.reason = reason != null ? reason : "No departure within 24 hours · "
                        + (n == HOLD ? "Hold and Wait" : n < 0 ? "Charge Now" : Plans.preset(c, n).name);
                } else if (reason != null) status = reason;
                else if (s.plugged || hold != null) {
                    if (!s.plugged) prefs(c).edit().putString("smartInputs", scheduleInputs(c, car)).apply();
                    applyFallback(c, where, car, n, hold);
                }
                return;
            }
        }
        final ChargePlan want = new ChargePlan();
        want.name = "Smart Charging";
        final List<String> said = new ArrayList<String>(), why = new ArrayList<String>();
        java.util.Calendar k = java.util.Calendar.getInstance(tz);
        k.setTimeInMillis(dep > 0 ? dep : s.time);
        final int day = Habits.day(k);

        // just enough for tomorrow: the AC limit for the usual day out from here
        int chargeTo = s.targetAc;
        // A full charge will raise the target to 100 %: plan the schedule for 100 % from the
        // start so the window is not too short while waiting for the car to read the limit back.
        {
            com.nemesis.kilowatch.core.FullCharge fc0 = FullChargeControl.get(c);
            if ((fc0.active() || fc0.once) && chargeTo < 100) chargeTo = 100;
        }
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
                    said.add(s.soc >= t - 0.5f ? "no charge needed: " + Level.whole(s.soc) + "% covers tomorrow (usually " + Math.round(need) + "%)"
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
            why.add(stopWait(c) ? "checking the schedule again at " + floor(c) + "%"
                : Math.round(s.soc) + "% is below " + floor(c) + "%, so the car's own schedule decides");
        } else if (s.soc < chargeTo - 0.5f) {
            if (!car.hasOffPeak()) why.add("the car hasn't reported its off-peak schedule yet");
            else {
                int[] owner = null;
                boolean ownerOnly = false;
                if (!schedule && ChargePlan.modeOn(hours.offPeakMode)) {
                    owner = day >= 5 ? hours.weekend : hours.weekday;
                    ownerOnly = hours.offPeakMode == ChargePlan.MODE_ONLY;
                }
                float cap = Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
                plan = JustInTime.plan(s.time, s.soc, chargeTo, cap, kw, dep, buffer(c), owner, ownerOnly, tz);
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
        if (!schedule && (parts & DEP) != 0 && warm(c) && dep > 0) {
            int below = warmBelow(c);
            float out = s.outsideC;
            if (preview == null && !s.plugged && s.soc < WARM_UNPLUGGED_MIN) {
                // unplugged it would run on the battery: wait for the plug
                why.add("not plugged in at " + Level.whole(s.soc) + "%: the warm-up waits for the plug");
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

        if (replacing && plan == null) {
            // Too late to delay, already at target, or outside the owner's hours.
            restore(c, s, SCHED);
            return;
        }
        if (preview == null && said.isEmpty()) {
            status = "At " + where + ": charging as usual" + (why.isEmpty() ? "" : " (" + join(why, "; ") + ")");
            return;
        }
        final JustInTime.Plan fPlan = plan;
        int[] ownerWin = car.hasOffPeak() && ChargePlan.modeOn(hours.offPeakMode) ? (day >= 5 ? hours.weekend : hours.weekday) : null;
        float capKwh = Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
        // the picture: tonight's schedule (planned now, or kept from before) and the warm-up (now, or kept)
        com.nemesis.kilowatch.core.Tonight old = tonight(c);
        final com.nemesis.kilowatch.core.Tonight pic = com.nemesis.kilowatch.core.Tonight.build(where, s.time, s.soc, s.targetAc,
            lowered > 0 ? lowered : s.targetAc, capKwh, kw, dep, ownerWin, (parts & SCHED) != 0 ? plan : active, tz);
        if (preview != null && on(c) && stopWait(c) && paused == null && dep > 0)
            pic.projectStop(floor(c), capKwh, buffer(c), schedule ? null : ownerWin, !schedule && hours.offPeakMode == ChargePlan.MODE_ONLY, tz);
        if (crossing && plan != null) pic.minimum = floor(c);
        if (slot >= 0) { pic.warm = true; pic.defrost = want.deps[slot].defrost; pic.warmTemp = want.deps[slot].temp; }
        else if ((parts & DEP) == 0 && old != null && old.warm) { pic.warm = true; pic.defrost = old.defrost; pic.warmTemp = old.warmTemp; }
        if (preview != null) {
            if (on(c) && paused != null && lowered < 0 && !pic.warm) {
                preview.reason = "Ready just in time is " + paused + ". Select Resume in Smart charging settings.";
                return;
            }
            preview.picture = pic;
            if (said.isEmpty()) preview.reason = join(why, " · ");
            return;
        }
        final Changes ch = Changes.between(car, want);
        final int fLowered = lowered, fSlot = slot, fFor = chargeTo;
        final boolean fWarmLater = warmLater;
        final String what = join(said, "; ") + (dep > 0 ? (schedule ? " (scheduled departure " : " (you usually leave at ") + Format.clock(dep) + ")" : "");
        final String skipped = why.isEmpty() ? "" : " · not: " + join(why, "; ");
        busy = true;
        wroteAt = s.time;
        new Thread(new Runnable() {
            public void run() {
                try {
                    // what the car had, to put back (kept until it is)
                    SharedPreferences p = prefs(c);
                    SharedPreferences.Editor e = p.edit();
                    if (fPlan != null) {
                        if (!s.plugged && schedule) e.putString("smartInputs", scheduleInputs(c, car));
                        if (!p.contains("smartPrev")) e.putString("smartPrev", prev(car));
                        e.putString("smartSched", prev(want)).remove("smartSeen").remove("smartHands")
                            .putInt("smartSends", 1).putLong("smartSentAt", s.time);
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
                        "; %.1f kWh at %.1f kW", fPlan.kwh, fPlan.kwh / fPlan.hours)));
                    List<String> r = ch.none() ? null : CarWriter.send(c, new HevSource(), ch);
                    if (fPlan != null && r != null && !Monitor.took(r)) {
                        // Restoring can itself drop STD_CHA. A new plug edge must
                        // never replay a refused schedule, even after a restart.
                        status = "Schedule unconfirmed · restoring settings and pausing Ready just in time";
                        showTonight(null);
                        p.edit().putString("smartPlace", where).remove("smartTonight").putBoolean("smartBack", true)
                            .putString("smartPaused:" + where, "schedule").remove("smartReplan").apply();
                        CarWriter.log(c, "smart charging: " + status);
                        Monitor.notice(status);
                        return;
                    }
                    e = p.edit().putString("smartPlace", where).putString("smartTonight", pic.encode());
                    if (replacing) e.remove("smartRelease");
                    tonight = pic; tonightRead = true;
                    if (fPlan != null) e.putBoolean("smartSeen", true).putString("smartActive", save(fPlan)).putInt("smartFor", fFor).putLong("smartAt", s.time);
                    if (fSlot >= 0) e.remove("smartWarmLater");
                    else if (fWarmLater) e.putBoolean("smartWarmLater", true);
                    e.apply();
                    if (fPlan != null) active = fPlan;
                    status = "At " + where + ": " + what + skipped;
                    Monitor.chargingNotice(c, "Smart Charging: " + what + (r == null || r.isEmpty() ? "" : ". " + r.get(r.size() - 1)));
                } finally {
                    busy = false;
                }
            }
        }, "kilowatch-smart").start();
    }

    /**
     * "Skip tonight" (the Charging page, while Smart Charging holds the car): the car's own schedule
     * and limit go back on the next sample, and nothing is held back again until the car is
     * unplugged or leaves. The warm-up stays.
     */
    static void skip(Context c) {
        SharedPreferences p = prefs(c);
        String at = p.getString("smartPlace", "");
        if (at.isEmpty()) at = Monitor.place;
        p.edit().putString("smartSkip", at).remove("smartBelow").remove("smartReplan").apply();
        restoreTried = 0;
        status = "Skipped tonight at " + at + ": the car's own schedule and limit";
        CarWriter.log(c, "smart charging: skipped tonight at " + at);
    }

    /**
     * Before "Let Kilowatch change charge settings" goes off: whatever Smart charging, a full charge or a
     * stop changed goes back first (afterwards it couldn't, and the car would keep, say, "charge only 3-10 AM"
     * at every charger, also once Kilowatch is removed), then the switch goes off. False when there's nothing to put back.
     */
    static boolean putBackThenOff(Context c) {
        SharedPreferences p = prefs(c);
        if (pending(p) == 0 && !othersPending(c)) return false;
        p.edit().putBoolean("smartOffAfter", true).apply();
        restoreTried = 0;
        othersTried = 0;
        status = "Putting the car's settings back, then changes go off";
        return true;
    }

    private static long othersTried;

    private static boolean othersPending(Context c) { return CarWriter.stopLeft(c) || FullChargeControl.left(c); }

    /** a stop's and a full charge's limits back, whichever is in the car first; what couldn't go back is tried again a minute later */
    private static void putBackOthers(final Context c) {
        busy = true;
        new Thread(new Runnable() { public void run() {
            try {
                if (CarWriter.stopLeft(c)) CarWriter.stopBack(c, FullChargeControl.left(c));
                if (FullChargeControl.left(c)) FullChargeControl.putBack(c);
                if (CarWriter.stopLeft(c) && !FullChargeControl.left(c)) CarWriter.stopBack(c, false);   // the full charge lay over the stop
            } finally { busy = false; }
        } }, "kilowatch-smart").start();
    }

    static boolean offPending(Context c) { return prefs(c).getBoolean("smartOffAfter", false); }

    private static void changesOff(Context c, SharedPreferences p) {
        p.edit().remove("smartOffAfter").putBoolean("allowChanges", false).apply();
        CarWriter.log(c, "changes off (after the car's settings went back)");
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
        p.edit().putString("smartPaused:" + at, s.time + "," + Level.whole(s.soc) + "," + want).apply();
        CarWriter.log(c, "smart charging: " + at + " ended at " + Level.whole(s.soc) + "%, planned " + want + "%: ready just in time paused there");
        Monitor.notice("Smart charging paused at " + at + ": the charge ended at " + Level.whole(s.soc) + "%, not " + want + "%");
    }

    /** why "Ready just in time" is paused at a place, or null */
    static String paused(Context c, String where) {
        String t = prefs(c).getString("smartPaused:" + where, null);
        if (t == null) return null;
        if ("schedule".equals(t)) return "paused at " + where + " because the schedule wasn’t confirmed";
        if ("hold".equals(t)) return "paused at " + where + " to prevent repeated holds";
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
        prefs(c).edit().remove("smartPaused:" + where).remove("smartInputs")
            .remove("smartHoldRestoredAt").remove("smartHoldRestoredFor").remove("smartHoldRetry").apply();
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

    /** the car's settings back as they were, for the parts given (only those Smart Charging changed) */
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
        final long holdRelease = (todo & SCHED) != 0 ? p.getLong("smartRelease", 0) : 0;
        final long restoredAt = s.time;
        if (todo == 0) return;
        final ChargePlan back = new ChargePlan();
        back.name = "The car's own settings";
        final List<String> what = new ArrayList<String>();
        if ((todo & FALLBACK) != 0) {
            ChargePlan before = ChargePlan.decode(p.getString("smartFallbackPrev", ""));
            ChargePlan set = ChargePlan.decode(p.getString("smartFallbackSet", ""));
            if (before == null || set == null || !car.hasOffPeak()
                    || (before.current != set.current && car.current < 0)
                    || (before.acLimit != set.acLimit || before.dcLimit != set.dcLimit)
                       && (car.acLimit <= 0 || car.dcLimit <= 0)) return;
            if (car.acLimit == set.acLimit) back.acLimit = before.acLimit;
            if (car.dcLimit == set.dcLimit) back.dcLimit = before.dcLimit;
            if (car.current == set.current) back.current = before.current;
            if (ChargePlan.modeOn(before.offPeakMode) && car.offPeakMode == 0) {
                back.exactMode = true;
                back.offPeakMode = before.offPeakMode;
            }
            what.add("pre-plug settings");
        }
        if ((todo & SCHED) != 0) {
            if (!car.hasOffPeak()) return;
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
        wroteAt = s.time;
        new Thread(new Runnable() {
            public void run() {
                try {
                    List<String> r = ch.none() ? null : CarWriter.send(c, new HevSource(), ch);
                    if ((todo & (FALLBACK | SCHED)) != 0 && r != null && !Monitor.took(r)) {
                        if (p.contains("smartRelease")) p.edit().putBoolean("smartBack", true).apply();
                        status = "Couldn’t confirm restoration. Will retry.";
                        CarWriter.log(c, "smart charging: " + status);
                        return;
                    }
                    CarWriter.log(c, "smart charging: put back " + (what.isEmpty() ? "nothing (changed since)" : join(what, ", ")));
                    if (holdRelease > 0) {
                        p.edit().putLong("smartHoldRestoredAt", restoredAt)
                            .putLong("smartHoldRestoredFor", holdRelease).apply();
                    }
                    clear(p, todo);
                    status = what.isEmpty() ? "" : "Put back: " + join(what, ", ");
                    if (r != null && !r.isEmpty()) Monitor.chargingNotice(c, "Smart Charging: " + r.get(r.size() - 1));
                } finally {
                    busy = false;
                }
            }
        }, "kilowatch-smart").start();
    }

    private static void clear(SharedPreferences p, int parts) {
        SharedPreferences.Editor e = p.edit();
        if ((parts & FALLBACK) != 0) e.remove("smartFallbackPrev").remove("smartFallbackSet");
        if ((parts & SCHED) != 0) { e.remove("smartRelease").remove("smartPrev").remove("smartActive").remove("smartFor").remove("smartAt").remove("smartSched").remove("smartSeen").remove("smartHands").remove("smartSends").remove("smartSentAt"); active = null; handsSince = 0; }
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
