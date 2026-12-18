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
            toast(app, "Kilowatch is starting: press the star key again in a moment.");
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

    // ---- the ★ keys themselves, without HMG-API (the NEMESIS package)

    /** what the car does with each key by default ("None" in its button settings) */
    static final String HEAD_NONE = "com.mobis.intent.action.CUSTOM_SHORTCUT", WHEEL_NONE = "com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT";

    /** true if the head unit's ★ key sends Kilowatch's action */
    static boolean headUnitOn() {
        return ACTION.equals(prop("persist.sys.key.custom", HEAD_NONE));
    }

    /** true if the wheel's ★ key sends it (only root can set it: the package's star-wheel service, or HMG-API) */
    static boolean wheelOn() {
        return ACTION.equals(prop("persist.sys.key.swrccustom", WHEEL_NONE));
    }

    /**
     * Points the head unit's ★ key at Kilowatch, or back at what it did before. The car's mode
     * service (com.hkmc.micom.mode, IModeManager.setCustomKey) keeps the key's action; it is
     * what the car's own button settings call, with no check on the caller, and it takes effect
     * at once. Nothing goes to the car's network: a press only sends the action as a broadcast.
     */
    static synchronized void setHeadUnit(Context c, boolean on) {
        android.content.SharedPreferences sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        try {
            String now = (String) mode("getCustomKeyAction");
            String to;
            if (on) {
                if (now != null && !now.equals(ACTION)) sp.edit().putString("starPrev", now).apply();
                to = ACTION;
            } else {
                to = sp.getString("starPrev", HEAD_NONE);
                if (to == null || to.isEmpty() || to.equals(ACTION)) to = HEAD_NONE;
            }
            mode("setCustomKey", to);
            CarWriter.log(c, "head unit ★ key: " + (on ? "Precondition" : "back to " + to));
            Monitor.notice(on ? "Star key: starts or cancels preconditioning" : "Star key: back to the car's setting");
        } catch (Throwable t) {
            Monitor.notice("Star key: couldn't change it (" + HevSource.root(t) + ")");
        }
    }

    /** the request file the package's star-wheel service (package/svc/star-wheel.sh) reads */
    static final String WHEEL_REQUEST = "star-wheel";

    /**
     * Points the steering wheel's ★ key at Kilowatch, or back at what it did before. Only root
     * can set that key (persist.sys.key.swrccustom; the mode service has no setter for it), so
     * this writes a request that the NEMESIS package's root service applies within a few
     * seconds, and waits for it. Without that service (the HMG-API mod) nothing answers: the
     * car's own button settings offer Kilowatch there.
     */
    static synchronized void setWheel(Context c, boolean on) {
        try {
            java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(c.getFilesDir(), WHEEL_REQUEST));
            try {
                o.write(((on ? "on " : "off ") + System.currentTimeMillis() + "\n").getBytes("UTF-8"));
            } finally {
                o.close();
            }
            for (int i = 0; i < 30 && wheelOn() != on; i++) Thread.sleep(500);
            if (wheelOn() == on) {
                CarWriter.log(c, "wheel ★ key: " + (on ? "Precondition" : "back to the car's setting"));
                Monitor.notice(on ? "Wheel star key: starts or cancels preconditioning" : "Wheel star key: back to the car's setting");
            } else {
                Monitor.notice("Wheel star key: no answer. It needs Kilowatch's NEMESIS package; with HMG-API, choose Kilowatch in the car's button settings.");
            }
        } catch (Throwable t) {
            Monitor.notice("Wheel star key: couldn't change it (" + HevSource.root(t) + ")");
        }
    }

    private static Object mode(String method, String... args) throws Exception {
        Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "com.hkmc.micom.mode");
        if (b == null) throw new IllegalStateException("the car's mode service isn't running");
        Object svc = Class.forName("com.hkmc.mode.IModeManager$Stub").getMethod("asInterface", android.os.IBinder.class).invoke(null, b);
        Class<?> api = Class.forName("com.hkmc.mode.IModeManager");
        if (args.length == 0) return api.getMethod(method).invoke(svc);
        return api.getMethod(method, String.class).invoke(svc, args[0]);
    }

    private static String prop(String key, String def) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class).invoke(null, key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    /** the car's own toast (automotive-service shows it over whatever is on the screen) */
    static void toast(Context c, String text) {
        c.sendBroadcast(new Intent("com.hkmc.intent.action.TOAST")
            .putExtra("com.hkmc.intent.extra.TOAST_MESSAGE", text)
            .putExtra("com.hkmc.intent.extra.TOAST_POPUPSHOWING", true));
    }
}
