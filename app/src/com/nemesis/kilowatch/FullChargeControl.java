package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Changes;
import com.nemesis.kilowatch.core.FullCharge;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.List;

/**
 * "100% once" and the monthly full charge (core/FullCharge decides). Its state is one line
 * in the app's settings, so a full charge under way survives the head unit sleeping. Sends
 * only through CarWriter, only with "allow changes" on, on a worker thread, one at a time.
 */
final class FullChargeControl {
    private FullChargeControl() {}

    static FullCharge state;   // package-private for the off-car preview
    private static volatile boolean busy;

    static synchronized FullCharge get(Context c) {
        if (state == null) {
            state = FullCharge.decode(prefs(c).getString("fullCharge", null));
            if (state.lastFull <= 0) state.lastFull = lastFullFromHistory(c);
        }
        return state;
    }

    /** the owner tapped "100% once" */
    static synchronized void once(Context c) {
        FullCharge f = get(c);
        f.once = true;
        save(c);
        CarWriter.log(c, "full charge: 100% once asked for");
        Snapshot s = Monitor.latest;
        if (s != null) step(c, s);
    }

    /** the owner tapped Cancel */
    static synchronized void cancel(Context c) {
        FullCharge f = get(c);
        ChargePlan back = f.cancel(System.currentTimeMillis());
        save(c);
        report(c, f.note);
        if (back != null) send(c, back, f.note);
    }

    /** a full charge asked for or under way */
    static synchronized boolean left(Context c) { FullCharge f = get(c); return f.once || f.active(); }

    /**
     * Changes are going off: the limits from before a full charge back, and forgotten only once the car shows them.
     * Limits that aren't the full charge's any more were changed since, and stay. On a worker thread (SmartCharge). True when done.
     */
    static boolean putBack(Context c) {
        ChargePlan up = null, back = null;
        synchronized (FullChargeControl.class) {
            FullCharge f = get(c);
            if (f.active()) { up = f.raise(); back = f.back(); }
        }
        if (up != null) {   // not under the lock: the car takes seconds to answer, and the screen asks for the state on every frame
            HevSource car = new HevSource();
            if (!car.connect()) return false;
            ChargePlan now = ChargePlan.fromCar(com.nemesis.kilowatch.core.Decoder.decode(car, System.currentTimeMillis()));
            if (now.acLimit <= 0 || now.dcLimit <= 0) return false;
            if (CarWriter.stopInCar(c, now)) return false;   // a stop's lower limit lies over it: that one first
            if (now.acLimit != up.acLimit || back.acLimit <= 0) back.acLimit = now.acLimit;
            if (back.dcLimit > 0 && now.dcLimit != up.dcLimit) back.dcLimit = now.dcLimit;
            Changes ch = Changes.between(now, back);
            if (!ch.none()) {
                CarWriter.log(c, "full charge: changes are going off, limits back to " + FullCharge.limits(back));
                CarWriter.send(c, car, ch);
                now = ChargePlan.fromCar(com.nemesis.kilowatch.core.Decoder.decode(car, System.currentTimeMillis()));
                if (now.acLimit != ch.result.acLimit || now.dcLimit != ch.result.dcLimit) return false;
            }
        }
        synchronized (FullChargeControl.class) {
            FullCharge f = get(c);
            f.cancel(System.currentTimeMillis());
            save(c);
            report(c, f.note.isEmpty() ? "Full charge cancelled" : f.note);
        }
        return true;
    }

    static synchronized void setMonthly(Context c, boolean on) {
        FullCharge f = get(c);
        f.monthly = on;
        save(c);
        CarWriter.log(c, "full charge: monthly " + (on ? "on" : "off"));
        // switched off during one: leave it to finish (the limits still go back once full)
    }

    /** with every sample (Monitor) */
    static synchronized void step(Context c, Snapshot s) {
        if (busy || SmartCharge.offPending(c)) return;   // changes are going off: putBack
        FullCharge f = get(c);
        boolean allowed = CarWriter.allowed(c);
        if (!allowed && !f.active()) return;   // nothing raised: nothing to do until changes are allowed
        cheapHours(c, f);
        String before = f.encode();
        ChargePlan send = f.step(s, System.currentTimeMillis(), CarWriter.stopped(c));
        if (!f.encode().equals(before)) save(c);
        if (!f.note.isEmpty()) report(c, f.note);
        if (send != null) send(c, send, f.note);
    }

    /** places with free or cheaper hours, and the one the car is at (Monitor.place) */
    static void cheapHours(Context c, FullCharge f) {
        ChargePlan[] all = Plans.all(c);
        float home = Monitor.sessions != null ? Monitor.sessions.homeRate : Float.NaN;
        f.anyCheap = false;
        f.cheapHere = null;
        for (int i = 0; i < all.length - 1; i++) {
            ChargePlan p = all[i].pricedAt(System.currentTimeMillis());
            float base = Float.isNaN(p.rate) ? home : p.rate;
            com.nemesis.kilowatch.core.TimeOfUse cheap = p.tou.cheaper(base);
            if (cheap == null) continue;
            f.anyCheap = true;
            if (p.name.equals(Monitor.place)) f.cheapHere = cheap;
        }
    }

    /** a place sent on arrival keeps the 100 % while a full charge is under way */
    static synchronized ChargePlan keep(Context c, ChargePlan want) {
        FullCharge f = get(c);
        if (!f.active()) return want;
        ChargePlan w = f.keep(want);
        save(c);
        return w;
    }

    private static void send(final Context c, final ChargePlan to, final String why) {
        final Snapshot s = Monitor.latest;
        if (s == null) return;
        final Changes ch = Changes.between(ChargePlan.fromCar(s), to);
        if (ch.none()) return;
        if (!CarWriter.allowed(c)) { report(c, "Full charge: not sent (changing settings is off)"); return; }
        busy = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    List<String> r = CarWriter.send(c, new HevSource(), ch);
                    if (!r.isEmpty()) Monitor.chargingNotice(c, why + ". " + r.get(r.size() - 1));
                } finally {
                    busy = false;
                }
            }
        }, "kilowatch-fullcharge").start();
    }

    private static void report(Context c, String note) {
        if (note == null || note.isEmpty()) return;
        CarWriter.log(c, "full charge: " + note);
        Monitor.notice(note);
    }

    private static void save(Context c) {
        prefs(c).edit().putString("fullCharge", state.encode()).apply();
    }

    /** the end of the last logged session that ended at 100 % (0: none) */
    private static long lastFullFromHistory(Context c) {
        long last = 0;
        try {
            Sessions ss = Monitor.sessions(c);
            for (Sessions.Session x : ss.history()) if (x.soc1 >= 99.5f && x.end > last) last = x.end;
        } catch (Throwable ignored) { }
        return last;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }
}
