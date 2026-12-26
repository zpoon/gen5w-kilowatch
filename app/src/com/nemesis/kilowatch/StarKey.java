package com.nemesis.kilowatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.nemesis.kilowatch.core.Snapshot;

/**
 * The ★ key (head unit or steering wheel). Through HMG-API, kilowatch/mod.json offers
 * "Kilowatch: Precondition", "Kilowatch: Charge port" and "Kilowatch: Open" in the car's button settings;
 * with the NEMESIS package, Settings > Keys and pop-ups points a key at one of them. A press sends
 * the chosen action here.
 *   Precondition works like the button on the Charging page: starts the car's battery warming,
 *   or cancels it if Kilowatch started it, with the same checks (changes allowed, READY,
 *   conditioning on, cold enough).
 *   Charge port works like the button under the car: opens the port, or closes it while the car
 *   reports it open and nothing is plugged in; only in Park, changes allowed (ChargePort.toggle).
 *   Open Kilowatch brings its screen up.
 * What happened shows as the car's own toast, since Kilowatch's screen is usually not open.
 */
public final class StarKey extends BroadcastReceiver {
    static final String ACTION = "com.nemesis.kilowatch.action.PRECONDITION";
    static final String ACTION_PORT = "com.nemesis.kilowatch.action.CHARGE_PORT";
    static final String ACTION_OPEN = "com.nemesis.kilowatch.action.OPEN";
    /** for other apps' routines (ccNC Automation; docs/integration.md), not for the keys: what the buttons "100% once" and
     *  "Skip tonight" do, with the same checks. Extra "on" (boolean): PRECONDITION and FULL_CHARGE start or cancel instead of toggling */
    static final String ACTION_FULL = "com.nemesis.kilowatch.action.FULL_CHARGE";
    static final String ACTION_SKIP = "com.nemesis.kilowatch.action.SKIP_TONIGHT";

    /** what a key can do: 0 the car's own setting, 1 Precondition, 2 Charge port (open, or close while open), 3 Open Kilowatch */
    static final int OFF = 0, PRECONDITION = 1, PORT = 2, OPEN = 3;
    static final String[] NAMES = { "Off", "Precondition", "Charge port", "Open Kilowatch" };
    /** the request words the star-wheel service reads (package/svc/star-wheel.sh) */
    static final String[] WORDS = { "off", "on", "port", "open" };

    static String action(int what) { return what == PORT ? ACTION_PORT : what == OPEN ? ACTION_OPEN : ACTION; }

    static int of(String action) {
        return ACTION.equals(action) ? PRECONDITION : ACTION_PORT.equals(action) ? PORT : ACTION_OPEN.equals(action) ? OPEN : OFF;
    }

    @Override
    public void onReceive(final Context c, Intent i) {
        final Context app = c.getApplicationContext();
        if (ACTION_OPEN.equals(i.getAction())) {
            try { open(app, false); } catch (Throwable t) { toast(app, "Kilowatch: couldn't open (" + HevSource.root(t) + ")"); }
            return;
        }
        if (ACTION_FULL.equals(i.getAction())) { toast(app, full(app, i.hasExtra("on"), i.getBooleanExtra("on", true))); return; }
        if (ACTION_SKIP.equals(i.getAction())) { toast(app, skip(app)); return; }
        if (ACTION_PORT.equals(i.getAction())) {
            final PendingResult done = goAsync();
            new Thread(new Runnable() {
                public void run() {
                    try {
                        toast(app, "Charge port: " + ChargePort.toggle(app));
                    } catch (Throwable t) {
                        toast(app, "Kilowatch: couldn't reach the charge port (" + HevSource.root(t) + ")");
                    } finally {
                        done.finish();
                    }
                }
            }, "kilowatch-starkey-port").start();
            return;
        }
        if (!ACTION.equals(i.getAction())) return;
        final Snapshot last = Monitor.latest;
        if (last == null || System.currentTimeMillis() - last.time > 30000) {   // not reading the car (yet, or now)
            app.startService(new Intent(app, Monitor.class));
            toast(app, "Kilowatch is starting: press the star key again in a moment.");
            return;
        }
        if (i.hasExtra("on")) {   // asked for one way: nothing to do if it's already so
            com.nemesis.kilowatch.core.Precondition.Phase ph = PrecondControl.state.phase;
            boolean going = ph == com.nemesis.kilowatch.core.Precondition.Phase.STARTING || ph == com.nemesis.kilowatch.core.Precondition.Phase.ON;
            if (going == i.getBooleanExtra("on", true)) return;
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

    /** "100% once" asked for or cancelled from another app; what to say, starting with "Kilowatch: " */
    static String full(Context c, boolean asked, boolean on) {
        com.nemesis.kilowatch.core.FullCharge f = FullChargeControl.get(c);
        boolean going = f.once || f.active();
        if (!asked) on = !going;
        if (on == going) return "Kilowatch: " + (on ? "a full charge is already set" : "no full charge to cancel");
        if (on && !CarWriter.allowed(c)) return "Kilowatch: changing charge settings is off";
        if (on) FullChargeControl.once(c); else FullChargeControl.cancel(c);
        return "Kilowatch: " + (on ? "100% once, then back to your limits" : "full charge cancelled");
    }

    /** "Skip tonight" from another app */
    static String skip(Context c) {
        if (!SmartCharge.holding(c)) return "Kilowatch: Smart charging has nothing planned to skip";
        SmartCharge.skip(c);
        return "Kilowatch: Smart charging skipped tonight";
    }

    /** Kilowatch's screen, as its launcher tile opens it. onPlug: opened by itself, so it doesn't keep the screen on */
    static void open(Context c, boolean onPlug) {
        c.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(c, "com.nemesis.kilowatch.MainActivity")
            .putExtra("onPlug", onPlug)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    // ---- the ★ keys themselves, without HMG-API (the NEMESIS package)

    /** what the car does with each key by default ("None" in its button settings) */
    static final String HEAD_NONE = "com.mobis.intent.action.CUSTOM_SHORTCUT", WHEEL_NONE = "com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT";

    /** what the head unit's ★ key does for Kilowatch (OFF: something else, the car's setting) */
    static int headUnit() {
        return of(prop("persist.sys.key.custom", HEAD_NONE));
    }

    /** the same for the wheel's ★ key (only root can set it: the package's star-wheel service, or HMG-API) */
    static int wheel() {
        return of(prop("persist.sys.key.swrccustom", WHEEL_NONE));
    }

    /**
     * A key change on its way: the choice, and when it was asked for. Each change runs on its own
     * thread with no lock, so a call into the car's mode service that never returns (#36: after
     * the charge port was opened from the ★ key, the Star keys page took taps and changed nothing
     * until a restart; both setters used to wait on one class lock behind it) shows as "not
     * answering" on the page instead, and a second tap on that key waits for the first.
     */
    static final class Pending {
        final int what;
        final long since;
        Pending(int what, long since) { this.what = what; this.since = since; }
    }

    static volatile Pending headPending, wheelPending;
    /** after this long the page says the change isn't going through: the head unit's key is one
     *  call into the car's mode service; the wheel's waits up to 15 s for the package's root service */
    static final long STUCK_MS = 6000, WHEEL_STUCK_MS = 20000;
    /** what the last change of each key ended with, shown under it on the Star keys page for a while */
    static volatile String headSaid, wheelSaid;
    static volatile long headSaidAt, wheelSaidAt;

    /** HMG-API is installed: the wheel's key is set in the car's own button settings there (no root service) */
    static boolean hmgApi() {
        return new java.io.File("/system/framework/hmgapi-hook.jar").exists();
    }

    private static void said(boolean wheelKey, String text) {
        if (wheelKey) { wheelSaid = text; wheelSaidAt = System.currentTimeMillis(); }
        else { headSaid = text; headSaidAt = System.currentTimeMillis(); }
    }

    /** from the Star keys page: change a key on its own thread; false while that key's last change is still on its way */
    static boolean change(final Context c, final boolean wheelKey, final int what) {
        if ((wheelKey ? wheelPending : headPending) != null) return false;
        final Pending p = new Pending(what, System.currentTimeMillis());
        if (wheelKey) wheelPending = p; else headPending = p;
        CarWriter.log(c, (wheelKey ? "wheel" : "head unit") + " ★ key: asking for " + NAMES[what]);
        new Thread(new Runnable() {
            public void run() {
                try {
                    if (wheelKey) setWheel(c, what); else setHeadUnit(c, what);
                } finally {
                    long took = System.currentTimeMillis() - p.since;
                    if (took > (wheelKey ? WHEEL_STUCK_MS : STUCK_MS)) CarWriter.log(c, (wheelKey ? "wheel" : "head unit") + " ★ key: the change took " + took / 1000 + " s");
                    if (wheelKey) wheelPending = null; else headPending = null;
                }
            }
        }, wheelKey ? "kilowatch-star-wheel" : "kilowatch-star").start();
        return true;
    }

    /**
     * Points the head unit's ★ key at Kilowatch, or back at what it did before. The car's mode
     * service (com.hkmc.micom.mode, IModeManager.setCustomKey) keeps the key's action; it is
     * what the car's own button settings call, with no check on the caller, and it takes effect
     * at once. Nothing goes to the car's network: a press only sends the action as a broadcast.
     */
    static void setHeadUnit(Context c, int what) {
        android.content.SharedPreferences sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        try {
            String now = (String) mode("getCustomKeyAction");
            String to;
            if (what != OFF) {
                if (now != null && of(now) == OFF) sp.edit().putString("starPrev", now).apply();   // the car's own choice
                to = action(what);
            } else {
                to = sp.getString("starPrev", HEAD_NONE);
                if (to == null || to.isEmpty() || of(to) != OFF) to = HEAD_NONE;
            }
            mode("setCustomKey", to);
            CarWriter.log(c, "head unit ★ key: " + (what != OFF ? NAMES[what] : "back to " + to));
            Monitor.notice(what != OFF ? "Star key: " + NAMES[what] : "Star key: back to the car's setting");
            said(false, null);
        } catch (Throwable t) {
            String m = "Couldn't change it (" + HevSource.root(t) + ")";
            CarWriter.log(c, "head unit ★ key: " + m);
            said(false, m);
            Monitor.notice("Star key: " + m);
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
    static void setWheel(Context c, int what) {
        try {
            java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(c.getFilesDir(), WHEEL_REQUEST));
            try {
                o.write((WORDS[what] + " " + System.currentTimeMillis() + "\n").getBytes("UTF-8"));
            } finally {
                o.close();
            }
            for (int i = 0; i < 30 && wheel() != what; i++) Thread.sleep(500);
            if (wheel() == what) {
                CarWriter.log(c, "wheel ★ key: " + (what != OFF ? NAMES[what] : "back to the car's setting"));
                Monitor.notice(what != OFF ? "Wheel star key: " + NAMES[what] : "Wheel star key: back to the car's setting");
                said(true, null);
            } else {
                String m = "No answer: this needs the NEMESIS package, or HMG-API.";
                CarWriter.log(c, "wheel ★ key: no answer from the star-wheel service (asked for " + NAMES[what] + ")");
                said(true, m);
                Monitor.notice("Wheel star key: " + m);
            }
        } catch (Throwable t) {
            String m = "Couldn't change it (" + HevSource.root(t) + ")";
            CarWriter.log(c, "wheel ★ key: " + m);
            said(true, m);
            Monitor.notice("Wheel star key: " + m);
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
