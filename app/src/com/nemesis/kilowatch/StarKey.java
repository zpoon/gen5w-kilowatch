package com.nemesis.kilowatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.nemesis.kilowatch.core.Snapshot;

/**
 * The ★ key (head unit or steering wheel), through HMG-API: kilowatch/mod.json offers
 * "Kilowatch: Precondition" in the car's button settings, and a press sends ACTION here.
 * It works like the Precondition button on the Charging page: starts the car's battery
 * warming, or cancels it if Kilowatch started it, with the same checks (changes allowed,
 * READY, conditioning on, cold enough). What happened shows as the car's own toast, since
 * Kilowatch's screen is usually not open.
 */
public final class StarKey extends BroadcastReceiver {
    static final String ACTION = "com.nemesis.kilowatch.action.PRECONDITION";

    @Override
    public void onReceive(final Context c, Intent i) {
        if (!ACTION.equals(i.getAction())) return;
        final Context app = c.getApplicationContext();
        final Snapshot last = Monitor.latest;
        if (last == null || System.currentTimeMillis() - last.time > 30000) {   // not reading the car (yet, or now)
            app.startService(new Intent(app, Monitor.class));
            toast(app, "Kilowatch is starting: press ★ again in a moment.");
            return;
        }
        final PendingResult done = goAsync();
        new Thread(new Runnable() {
            public void run() {
                try {
                    long before = Monitor.noticeTime;
                    PrecondControl.toggle(app, last);
                    String said = Monitor.noticeTime != before ? Monitor.notice : null;
                    toast(app, said != null ? said : "Precondition: " + PrecondControl.state.status(last, System.currentTimeMillis()));
                } catch (Throwable t) {
                    toast(app, "Kilowatch: couldn't start preconditioning (" + HevSource.root(t) + ")");
                } finally {
                    done.finish();
                }
            }
        }, "kilowatch-starkey").start();
    }

    /** the car's own toast (automotive-service shows it over whatever is on the screen) */
    static void toast(Context c, String text) {
        c.sendBroadcast(new Intent("com.hkmc.intent.action.TOAST")
            .putExtra("com.hkmc.intent.extra.TOAST_MESSAGE", text)
            .putExtra("com.hkmc.intent.extra.TOAST_POPUPSHOWING", true));
    }
}
