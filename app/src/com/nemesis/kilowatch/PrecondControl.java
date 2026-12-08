package com.nemesis.kilowatch;

import android.content.Context;

import com.nemesis.kilowatch.core.Precondition;
import com.nemesis.kilowatch.core.Snapshot;

/**
 * The "Precondition battery" switch on the car's screen (core/Precondition decides). No
 * Starter yet: the commands that start conditioning haven't been reviewed, so a tap only
 * explains that, and the switch follows the car's own indicator. When a reviewed Starter
 * exists it goes in STARTER, and every start, keep-alive and stop goes through act() on a
 * worker thread and into commands.log.
 */
final class PrecondControl {
    private PrecondControl() {}

    static final Precondition state = new Precondition();
    static final Precondition.Starter STARTER = null;   // not reviewed yet

    /** the owner tapped the switch */
    static synchronized void toggle(Context c, Snapshot s) {
        char a = state.toggle(s, STARTER, System.currentTimeMillis());
        if (a == 0 && state.phase == Precondition.Phase.OFF && !state.note.isEmpty()) Monitor.notice(state.note);
        act(c, a, "owner");
    }

    /** with every sample (Monitor) */
    static synchronized void step(Context c, Snapshot s) {
        act(c, state.step(s, System.currentTimeMillis()), "step");
    }

    private static void act(final Context c, final char what, final String why) {
        final Precondition.Starter st = STARTER;
        if (what == 0 || st == null) return;
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (what == 's') { CarWriter.log(c, "precondition start (" + why + ")"); st.start(); }
                    else if (what == 'k') st.keepAlive();
                    else if (what == 'x') { CarWriter.log(c, "precondition stop (" + why + ")"); st.stop(); }
                } catch (Throwable t) {
                    CarWriter.log(c, "precondition error " + HevSource.root(t));
                }
            }
        }, "kilowatch-precond").start();
    }
}
