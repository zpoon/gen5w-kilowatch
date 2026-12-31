package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.FullCharge;
import com.nemesis.kilowatch.core.Sessions;
import com.nemesis.kilowatch.core.Shared;

/** gathers what ShareProvider gives other apps (core/Shared) */
final class Share {
    private Share() {}

    /** what the monitor's thread last worked out; other apps ask on their own threads, so they get that */
    private static volatile String told;
    private static volatile long toldAt;

    /** for ShareProvider: the last sample's, or worked out here when there's none from the last minute */
    static String latest(Context c) {
        String t = told;
        if (t != null && Math.abs(System.currentTimeMillis() - toldAt) < 60000) return t;
        try { return json(c); }
        catch (RuntimeException e) { return "{\"api\":" + Shared.API + ",\"live\":false}"; }
    }

    static Shared gather(Context c) {
        Shared x = new Shared();
        SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        x.allowed = CarWriter.allowed(c);
        int pend = SmartCharge.pending(p);
        x.schedule = (pend & SmartCharge.SCHED) != 0 && !p.contains("smartHands") && !p.contains("smartDropped");
        x.limit = (pend & SmartCharge.LIMIT) != 0;
        x.departure = (pend & SmartCharge.DEP) != 0;
        x.stopped = CarWriter.stopped(c);
        x.lowered = CarWriter.limited(c);
        x.precondition = PrecondControl.state.phase.name().toLowerCase(java.util.Locale.US);
        FullCharge f = FullChargeControl.get(c);
        if (f.active() || f.once) x.fullCharge = f.active() && f.kind != FullCharge.ONCE ? "monthly" : "once";
        x.tonight = SmartCharge.tonight(c);
        Sessions.Session last = null;
        for (Sessions.Session s : Monitor.sessions(c).history()) if (last == null || s.end > last.end) last = s;
        if (last != null) { x.lastEnd = last.end; x.lastKwh = last.kwh; }
        return x;
    }

    private static String json(Context c) {
        return gather(c).json(Monitor.latest, Cloud.version(c), System.currentTimeMillis());
    }

    /** from the monitor, with every sample */
    static boolean changed(Context c) {
        String now = json(c);
        toldAt = System.currentTimeMillis();
        if (now.equals(told)) return false;
        told = now;
        return true;
    }
}
