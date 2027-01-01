package com.nemesis.kilowatch.core;

import java.util.Calendar;
import java.util.Locale;

/**
 * Full charges to 100 %: one asked for by hand ("100% once"), and one a month if the owner
 * switches it on. The owner's manual: AC charging keeps the battery in its best condition,
 * and a charge to 100 % (best from 20 % or less) is recommended once a month or more.
 *
 * How: the limits in use are saved, the car's limit is raised to 100 % with the reviewed
 * setTargetSOC (through CarWriter, only with "allow changes" on), and once the battery
 * reads 100 % the saved limits go back. The one-time charge raises both limits (it may be
 * for a trip, on a fast charger); the monthly one raises the AC limit only, as the manual
 * recommends AC for it, so fast charging keeps the everyday limit meanwhile.
 *
 * Until the battery reaches 100 % the raised limit stays, across unplugging and drives:
 * "once" means the next full charge, whenever that is. If the limit is changed by hand
 * (the car's screen, a preset) after the car took 100 %, the owner decided: Kilowatch
 * stops and leaves that limit. A place's settings sent on arrival keep the 100 % (keep())
 * and become the limits to go back to. A stop from the remote page lowers the limit too;
 * that isn't a cancel, its resume puts 100 % back.
 *
 * Plain Java (no Android), state as one line for the app's settings; tests in CoreTest.
 */
public final class FullCharge {
    public static final long DAY = 24L * 3600 * 1000, MONTH = 30 * DAY;
    /** the car has to show the 100 % limit within this after it was sent */
    public static final long CONFIRM_MS = 3 * 60 * 1000;
    public static final int NONE = 0, ONCE = 1, MONTHLY = 2;

    // settings and what's known
    public boolean monthly;      // the owner's setting, off by default
    public boolean once;         // "100% once" asked for and not done yet
    public long lastFull;        // the last time the battery read 100 % (0: not known)
    public long skipped;         // a monthly one cancelled by hand: counts as that month's

    // the one under way
    public int kind = NONE;
    public int prevAc = -1, prevDc = -1;   // the limits to go back to
    public long raisedAt;
    public boolean confirmed;    // the car showed the 100 % limit

    /** what the last step did, in words, for the screen and the log (empty: nothing new) */
    public String note = "";

    /**
     * Free or cheaper hours (a place's time of use): set by the app before each step. When some
     * place has them (anyCheap), the monthly full charge happens only at such a place inside its
     * hours (cheapHere: the place the car is at, or null), e.g. on solar; outside them its limit
     * goes back and it waits for the next window. "100% once" never waits.
     */
    public boolean anyCheap;
    public TimeOfUse cheapHere;

    /** whether the monthly one may run now (no cheap hours anywhere, or inside this place's) */
    public boolean monthlyWindow(long now) {
        return !anyCheap || (cheapHere != null && cheapHere.inside(now));
    }

    public boolean active() { return kind != NONE; }

    /** the battery is full, as the car shows it */
    public static boolean full(Snapshot s) {
        if (s == null || Float.isNaN(s.soc)) return false;
        // Preserve the maintenance cycle's near-full end condition independently of the UI.
        return s.soc >= 99.5f || (s.plugged && !s.charging && s.state != Snapshot.State.V2L
            && s.targetAc == 100 && s.soc >= 98f && Integer.valueOf(1).equals(s.raw.get("OBC_CHG_FINISHED")));
    }

    /** when the monthly one is next due (0: due now); -1 when it's off */
    public long nextDue() {
        if (!monthly) return -1;
        long last = Math.max(lastFull, skipped);
        return last <= 0 ? 0 : last + MONTH;
    }

    public boolean due(long now) {
        long n = nextDue();
        return n >= 0 && now >= n;
    }

    /**
     * With every sample. Returns the limits to send (raise to 100 %, or back), or null for
     * nothing; sets note when something happened. remoteStop: a stop from the remote page
     * has lowered the limit (CarWriter.stopped).
     */
    public ChargePlan step(Snapshot s, long now, boolean remoteStop) {
        note = "";
        if (s == null || s.targetAc <= 0 || s.targetDc <= 0) return null;   // limits not known yet
        boolean full = full(s);
        if (full && (s.plugged || s.charging)) lastFull = now;

        if (active()) {
            if (full) {
                ChargePlan back = back();
                note = "Full charge done: limits back to " + limits(back);
                done(now, false);
                return back;
            }
            if (once && kind == MONTHLY) {   // "100% once" asked for during a monthly one: the DC limit too
                kind = ONCE;
                prevDc = s.targetDc;
                confirmed = false;
                raisedAt = now;
                note = "100% once: " + limits(raise()) + " until the battery is full, then back to " + limits(back());
                return raise();
            }
            if (kind == MONTHLY && !monthlyWindow(now)) {   // out of the free hours: back, and wait for the next
                ChargePlan back = back();
                note = "Monthly full charge: outside the free hours, back to " + limits(back) + " until the next";
                kind = NONE; prevAc = prevDc = -1; confirmed = false;
                return back;
            }
            boolean at100 = s.targetAc == 100 && (kind != ONCE || s.targetDc == 100);
            if (at100) { confirmed = true; return null; }
            if (remoteStop) return null;
            if (confirmed) {
                note = "The charge limit was changed by hand: full charge stopped, the limit stays";
                done(now, true);
            } else if (now - raisedAt > CONFIRM_MS) {
                note = "The car didn't take the 100% limit: full charge stopped";
                done(now, true);
            }
            return null;
        }

        int want = once ? ONCE : due(now) && monthlyWindow(now) ? MONTHLY : NONE;
        if (want == NONE) return null;
        kind = want;
        prevAc = s.targetAc;
        prevDc = s.targetDc;
        raisedAt = now;
        confirmed = false;
        ChargePlan up = raise();
        if (s.targetAc == 100 && (want != ONCE || s.targetDc == 100)) {
            confirmed = true;   // already at 100 %: nothing to send, nothing to put back
            note = (want == ONCE ? "100% once" : "Monthly full charge") + ": the limit is already 100%";
            return null;
        }
        note = (want == ONCE ? "100% once" : "Monthly full charge") + ": " + limits(up) + " until the battery is full, then back to " + limits(back());
        return up;
    }

    /** the owner stops it from the screen: the limits to put back now (or null) */
    public ChargePlan cancel(long now) {
        note = "";
        if (!active()) {
            if (once) { once = false; note = "100% once cancelled"; }
            return null;
        }
        ChargePlan back = back();
        note = "Full charge cancelled: limits back to " + limits(back);
        done(now, true);
        return back;
    }

    /**
     * A plan about to be sent automatically (a place on arrival) while a full charge is
     * under way: it keeps the 100 % and its own limits become the ones to go back to.
     */
    public ChargePlan keep(ChargePlan want) {
        if (!active() || want == null) return want;
        ChargePlan w = want.copy();
        if (w.acLimit > 0) prevAc = w.acLimit;
        w.acLimit = 100;
        if (kind == ONCE) {
            if (w.dcLimit > 0) prevDc = w.dcLimit;
            w.dcLimit = 100;
        }
        return w;
    }

    /** the limits that raise the car to 100 % */
    public ChargePlan raise() {
        ChargePlan p = new ChargePlan();
        p.name = kind == ONCE ? "100% once" : "Monthly full charge";
        p.acLimit = 100;
        if (kind == ONCE) p.dcLimit = 100;
        return p;
    }

    /** the limits that were in use before */
    public ChargePlan back() {
        ChargePlan p = new ChargePlan();
        p.name = "Limits back after a full charge";
        p.acLimit = prevAc;
        if (kind == ONCE) p.dcLimit = prevDc;
        return p;
    }

    private void done(long now, boolean byHand) {
        if (kind == ONCE) once = false;
        if (kind == MONTHLY && byHand) skipped = now;
        kind = NONE;
        prevAc = prevDc = -1;
        confirmed = false;
    }

    public static String limits(ChargePlan p) {
        StringBuilder b = new StringBuilder();
        if (p.acLimit > 0) b.append("AC ").append(p.acLimit).append('%');
        if (p.dcLimit > 0) b.append(b.length() > 0 ? ", " : "").append("DC ").append(p.dcLimit).append('%');
        return b.toString();
    }

    /** "Jan 14" */
    public static String day(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        return String.format(Locale.US, "%tb %d", c, c.get(Calendar.DAY_OF_MONTH));
    }

    public String encode() {
        return (monthly ? 1 : 0) + "," + (once ? 1 : 0) + "," + lastFull + "," + skipped + "," + kind + ","
            + prevAc + "," + prevDc + "," + raisedAt + "," + (confirmed ? 1 : 0);
    }

    public static FullCharge decode(String line) {
        FullCharge f = new FullCharge();
        if (line == null) return f;
        String[] p = line.split(",");
        if (p.length < 9) return f;
        try {
            f.monthly = "1".equals(p[0]);
            f.once = "1".equals(p[1]);
            f.lastFull = Long.parseLong(p[2]);
            f.skipped = Long.parseLong(p[3]);
            f.kind = Integer.parseInt(p[4]);
            f.prevAc = Integer.parseInt(p[5]);
            f.prevDc = Integer.parseInt(p[6]);
            f.raisedAt = Long.parseLong(p[7]);
            f.confirmed = "1".equals(p[8]);
            if (f.kind < NONE || f.kind > MONTHLY) f.kind = NONE;
        } catch (NumberFormatException e) {
            return new FullCharge();
        }
        return f;
    }
}
