package com.nemesis.kilowatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.nemesis.kilowatch.core.Snapshot;

/**
 * The ★ key (head unit or steering wheel). Through HMG-API, kilowatch/mod.json offers
 * "Kilowatch: Precondition", "Kilowatch: Charge port", "Kilowatch: Open" and "Kilowatch: Open Energy" in the car's button settings;
 * with the NEMESIS package, Settings > Keys and pop-ups points a key at one of them. A press sends
 * the chosen action here.
 *   Precondition works like the button on the Charging page: starts the car's battery warming,
 *   or cancels it if Kilowatch started it, with the same checks (changes allowed, READY,
 *   conditioning on, cold enough).
 *   Charge port works like the button under the car: opens the port, or closes it while the car
 *   reports it open and nothing is plugged in; only in Park, changes allowed (ChargePort.toggle).
 * As the HMG-API mod, both keys are set in the car's button settings only: HMG-API keeps, and after the mod is removed clears, just
 * its own names for them (hmgapi.star.kilowatch.*). The NEMESIS package sets its keys here on any head unit, with HMG-API on it or not.
 *   Open Kilowatch brings its screen up, on the page it was on; Open Energy goes to the Energy page. Pressed again there, both go back
 *   to what was on the screen before (leave).
 * What happened shows as the car's own toast, since Kilowatch's screen is usually not open.
 */
public final class StarKey extends BroadcastReceiver {
    static final String ACTION = "com.nemesis.kilowatch.action.PRECONDITION";
    static final String ACTION_PORT = "com.nemesis.kilowatch.action.CHARGE_PORT";
    static final String ACTION_OPEN = "com.nemesis.kilowatch.action.OPEN";
    static final String ACTION_ENERGY = "com.nemesis.kilowatch.action.OPEN_ENERGY";
    /** for other apps' routines (ccNC Automation; docs/integration.md), not for the keys: what the buttons "100% once" and
     *  "Skip tonight" do, with the same checks. Extra "on" (boolean): PRECONDITION and FULL_CHARGE start or cancel, and CHARGE_PORT opens or closes, instead of toggling */
    static final String ACTION_FULL = "com.nemesis.kilowatch.action.FULL_CHARGE";
    static final String ACTION_SKIP = "com.nemesis.kilowatch.action.SKIP_TONIGHT";

    /** what a key can do: 0 the car's own setting, 1 Precondition, 2 Charge port (open, or close while open), 3 Open Kilowatch, 4 Open Energy.
     *  The numbers are saved (headHold, wheelHold): never change or reuse one */
    static final int OFF = 0, PRECONDITION = 1, PORT = 2, OPEN = 3, ENERGY = 4;
    static final String[] NAMES = { "Off", "Precondition", "Charge port", "Open Kilowatch", "Open Energy" };
    /** the request words the star-wheel service reads (package/svc/star-wheel.sh) */
    static final String[] WORDS = { "off", "on", "port", "open", "energy" };

    static String action(int what) { return what == PORT ? ACTION_PORT : what == OPEN ? ACTION_OPEN : what == ENERGY ? ACTION_ENERGY : ACTION; }

    static int of(String action) {
        return ACTION.equals(action) ? PRECONDITION : ACTION_PORT.equals(action) ? PORT : ACTION_OPEN.equals(action) ? OPEN : ACTION_ENERGY.equals(action) ? ENERGY : OFF;
    }

    /** how it went, for an app that waits for it (an ordered broadcast): the same numbers ccNC's own apps answer each other with */
    static final int DONE = 1, FAILED = 0;
    /** how long an app's request waits for a first reading, e.g. a routine that runs as the car is switched on; Android gives a receiver 10 s */
    private static final long WAIT = 7000;

    static final class Answer {
        final int code;
        final String say;   // a full sentence, for the pop-up or for the app that asked
        Answer(boolean ok, String say) { code = ok ? DONE : FAILED; this.say = say; }
        /** its pop-up: a failed one never looks like a done one, and what was so already is only worth knowing */
        int kind() {
            int k = com.nemesis.kilowatch.core.Say.of(say);
            return code == FAILED ? Math.max(k, com.nemesis.kilowatch.core.Say.NOTICE) : say.contains("already") || say.contains("nothing") || say.contains("isn't being") ? com.nemesis.kilowatch.core.Say.INFO
                : Math.max(k, com.nemesis.kilowatch.core.Say.DONE);
        }
    }

    @Override
    public void onReceive(Context c, Intent i) {
        final Context app = c.getApplicationContext();
        final String action = i.getAction();
        final boolean asked = i.hasExtra("on"), on = i.getBooleanExtra("on", true), quiet = i.getBooleanExtra("quiet", false), waits = isOrderedBroadcast();
        if (action == null) return;
        final long now = android.os.SystemClock.elapsedRealtime();
        final PendingResult done = goAsync();
        new Thread(new Runnable() { public void run() {
            Answer a = null;
            try { a = !asked && leave(action, now) ? new Answer(true, "") : answer(app, action, asked, on); }
            catch (Throwable t) { a = new Answer(false, "Kilowatch: couldn't do that (" + HevSource.root(t) + ")"); }
            finally {
                try {
                    if (a != null && !a.say.isEmpty() && !quiet) say(app, a.kind(), a.say, 1);
                    if (a != null && waits) done.setResult(a.code, a.say, null);
                } finally { done.finish(); }
            }
        } }, "kilowatch-starkey").start();
    }

    /** a press this soon after the screen came up is the one that opened it, arriving twice */
    private static final long BOUNCE = 500;

    /** an "open" key pressed with what it opens already in front: what was on the screen before comes back, and Kilowatch stays as it is
     *  for the next press. Not for a routine that says "on" */
    static boolean leave(String action, long now) {
        int what = of(action);
        Runnable b = Monitor.back;
        if (b == null || what != OPEN && !(what == ENERGY && Monitor.page == 4) || now - Monitor.frontAt < BOUNCE) return false;
        b.run();
        return true;
    }

    /** does what was asked, off the UI thread; null for an action that isn't ours. An empty sentence: nothing worth saying */
    static Answer answer(Context c, String action, boolean asked, boolean on) throws Exception {
        if (ACTION_OPEN.equals(action)) { open(c, false); return new Answer(true, ""); }
        if (ACTION_ENERGY.equals(action)) { c.startActivity(screen(c).putExtra("energy", true)); return new Answer(true, ""); }
        if (ACTION_FULL.equals(action)) return full(c, asked, on);
        if (ACTION_SKIP.equals(action)) return skip(c);
        if (ACTION_PORT.equals(action)) return port(c, asked, on);
        return ACTION.equals(action) ? precondition(c, asked, on) : null;
    }

    /** asked: one way only (on opens, off closes), for a routine; else as the key, whichever the door isn't */
    private static Answer port(Context c, boolean asked, boolean on) throws Exception {
        Integer door = ChargePort.door();
        if (asked && door != null && door == (on ? ChargePort.DOOR_OPEN : ChargePort.DOOR_CLOSED)) return new Answer(true, "Charge port: it's already " + (on ? "open" : "closed"));
        String said = !asked ? ChargePort.toggle(c) : on ? ChargePort.open(c) : ChargePort.close(c);
        return new Answer(said.startsWith("Sent.") || said.startsWith("The charge port is "), "Charge port: " + said);
    }

    private static Snapshot fresh() {
        Snapshot s = Monitor.latest;
        return s == null || System.currentTimeMillis() - s.time > 30000 ? null : s;
    }

    static Answer precondition(Context c, boolean asked, boolean on) throws InterruptedException {
        Snapshot s = fresh();
        if (s == null) {   // not reading the car (yet, or now)
            c.startService(new Intent(c, Monitor.class));
            if (!asked) return new Answer(false, "Kilowatch is starting: press the star key again in a moment.");
            for (long until = System.nanoTime() / 1000000 + WAIT; s == null && System.nanoTime() / 1000000 < until; s = fresh()) Thread.sleep(200);
            if (s == null) return new Answer(false, "Kilowatch: no reading from the car yet");
        }
        com.nemesis.kilowatch.core.Precondition p = PrecondControl.state;
        if (asked) {   // one way only: nothing to do if it's already so
            boolean going = p.shownOn(s), ours = p.phase == com.nemesis.kilowatch.core.Precondition.Phase.STARTING || p.phase == com.nemesis.kilowatch.core.Precondition.Phase.ON;
            if (on && going) return new Answer(true, "Kilowatch: the battery is already being warmed");
            if (!on && !going) return new Answer(true, "Kilowatch: the battery isn't being warmed");
            if (!on && !ours) return new Answer(false, "Kilowatch: something else is warming the battery, so it goes on");
        }
        long before = Monitor.noticeTime;
        com.nemesis.kilowatch.core.Precondition.Phase was = p.phase;
        PrecondControl.toggle(c, s);
        String said = Monitor.noticeTime != before ? Monitor.notice : null;
        return new Answer(p.phase != was, said != null ? said : "Precondition: " + p.status(s, System.currentTimeMillis()));
    }

    /** "100% once" asked for or cancelled from another app */
    static Answer full(Context c, boolean asked, boolean on) {
        com.nemesis.kilowatch.core.FullCharge f = FullChargeControl.get(c);
        boolean going = f.once || f.active();
        if (!asked) on = !going;
        if (on == going) return new Answer(true, "Kilowatch: " + (on ? "a full charge is already set" : "no full charge to cancel"));
        if (on && !CarWriter.allowed(c)) return new Answer(false, "Kilowatch: changing charge settings is off");
        if (on) FullChargeControl.once(c); else FullChargeControl.cancel(c);
        return new Answer(true, "Kilowatch: " + (on ? "100% once, then back to your limits" : "full charge cancelled"));
    }

    /** "Skip tonight" from another app; nothing planned is as good as skipped */
    static Answer skip(Context c) {
        if (!SmartCharge.holding(c)) return new Answer(true, "Kilowatch: Smart charging has nothing planned to skip");
        SmartCharge.skip(c);
        return new Answer(true, "Kilowatch: Smart charging skipped tonight");
    }

    /** a charge ended while still plugged in: for other apps' routines (docs/integration.md) */
    static final String CHARGE_ENDED = "com.nemesis.kilowatch.event.CHARGE_ENDED";

    static void chargeEnded(Context c, com.nemesis.kilowatch.core.ChargeEnd e, boolean stopped) {
        c.sendBroadcast(new Intent(CHARGE_ENDED).putExtra("reason", stopped ? "stopped" : e.complete ? "complete" : "short")
            .putExtra("battery", e.soc).putExtra("limit", e.limit).putExtra("fast", e.fast));
    }

    /** Kilowatch's screen, as its launcher tile opens it. onPlug: opened by itself, so it doesn't keep the screen on */
    static void open(Context c, boolean onPlug) {
        Monitor.byItself = onPlug && !Monitor.fast;
        c.startActivity(screen(c).putExtra("onPlug", onPlug));
    }

    /** the Charging page, on shifting into Park at Home */
    static void openOnArrival(Context c) {
        Monitor.byItself = !Monitor.fast;
        c.startActivity(screen(c).putExtra("onPlug", true).putExtra("arrival", true));
    }

    private static Intent screen(Context c) {
        return new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(c, "com.nemesis.kilowatch.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    // ---- the ★ keys themselves (the NEMESIS package; the HMG-API mod's are set in the car's button settings)

    /** what the car does with each key by default ("None" in its button settings) */
    static final String HEAD_NONE = "com.mobis.intent.action.CUSTOM_SHORTCUT", WHEEL_NONE = "com.mobis.intent.action.SWRC_CUSTOM_SHORTCUT";

    /** what the head unit's ★ key does for Kilowatch (OFF: something else, the car's setting) */
    static int headUnit() {
        return of(prop("persist.sys.key.custom", HEAD_NONE));
    }

    /** the same for the wheel's ★ key (OFF too for one set through HMG-API: shown) */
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

    /** whether Kilowatch runs as the HMG-API mod: hmgapid answers whoami with the mod's id only to that mod's own app (Mod.ask) */
    static final class Mod {
        static final int UNKNOWN = 0, NO = 1, YES = 2;
        static volatile int is = UNKNOWN;
        /** HMG-API's name for a key's action, from kilowatch/mod.json's star_key ids; in the order of NAMES */
        static final String PREFIX = "hmgapi.star.kilowatch.";
        static final String[] IDS = { "", "precondition", "charge_port", "open", "open_energy" };

        /** one question, off the UI thread. A head unit without HMG-API is a no; one whose daemon doesn't answer yet stays unknown */
        static int ask() {
            if (!new java.io.File("/system/framework/hmgapi-hook.jar").exists()) return NO;
            Process p = null;
            try {
                p = Runtime.getRuntime().exec(new String[] { "/system/bin/hmgapid", "whoami" });
                p.getOutputStream().close();
                String said = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream(), "UTF-8")).readLine();
                return of(said, p.waitFor());
            } catch (Exception e) {
                return UNKNOWN;
            } finally {
                if (p != null) p.destroy();
            }
        }

        /** 13: "not allowed", hmgapid's answer to an app that isn't an enabled mod's */
        static int of(String said, int code) {
            return code == 0 && said != null && said.trim().equals("kilowatch") ? YES : code == 13 ? NO : UNKNOWN;
        }
    }

    /** running as the HMG-API mod. Until that's known (the first seconds after a start), what it was last time */
    static boolean asMod(Context c) {
        int m = Mod.is;
        return m == Mod.UNKNOWN ? c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("asMod", false) : m == Mod.YES;
    }

    /** what a key does for Kilowatch, set here or, as the HMG-API mod, in the car's button settings */
    static int shown(boolean wheelKey) {
        String a = wheelKey ? prop("persist.sys.key.swrccustom", WHEEL_NONE) : prop("persist.sys.key.custom", HEAD_NONE);
        for (int i = 1; i < Mod.IDS.length; i++) if (a.equals(Mod.PREFIX + Mod.IDS[i])) return i;
        return of(a);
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

    /** the wheel's key for IModeManager.setKey (the head unit's is 3) */
    private static final int WHEEL_KEY = 5;

    /**
     * Points the steering wheel's ★ key at Kilowatch, or back at what it did before, through the
     * mode service (setKey), as the car's own button settings do. The service keeps a copy per
     * driver profile and puts the key back to it at every start of the head unit: until 0.2.2 only the property was
     * changed, by the package's root service, so the key was None again after a restart, and
     * None opens the car's button settings, which then set both keys to None.
     */
    static void setWheel(Context c, int what) {
        android.content.SharedPreferences sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        try {
            String now = prop("persist.sys.key.swrccustom", WHEEL_NONE), to;
            if (what != OFF) {
                if (of(now) == OFF) sp.edit().putString("wheelPrev", now).apply();
                to = action(what);
            } else {
                to = sp.getString("wheelPrev", WHEEL_NONE);
                if (to == null || to.isEmpty() || of(to) != OFF) to = WHEEL_NONE;
            }
            key(WHEEL_KEY, to);
            if (wheel() == what) {
                CarWriter.log(c, "wheel ★ key: " + (what != OFF ? NAMES[what] : "back to " + to));
                Monitor.notice(what != OFF ? "Wheel star key: " + NAMES[what] : "Wheel star key: back to the car's setting");
                said(true, null);
                return;
            }
            CarWriter.log(c, "wheel ★ key: the mode service didn't change it");
        } catch (Throwable t) {
            CarWriter.log(c, "wheel ★ key: not through the mode service (" + HevSource.root(t) + ")");
        }
        setWheelAsRoot(c, what);
    }

    /**
     * Once at each start of the service: a key that is ours is set again through the mode service, so its saved
     * copy says so too. For keys set by an older version or by an update's post.sh, which only change the property.
     */
    static void keep(Context c) {
        // hmgapid comes up around the same time as the app: until it says which Kilowatch this is, the keys are left alone
        for (int i = 0; i < 40 && (Mod.is = Mod.ask()) == Mod.UNKNOWN; i++) {
            try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
        }
        if (Mod.is == Mod.UNKNOWN) { CarWriter.log(c, "★ keys: HMG-API didn't answer, left as they are"); return; }
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("asMod", Mod.is == Mod.YES).apply();
        save(c);
    }

    /**
     * As the HMG-API mod, a key still set to our own action (0.2.2 and before offered that; the car's button settings don't know it
     * and HMG-API doesn't clear it) is handed over: the same choice under HMG-API's name, as if picked in the car's button settings.
     */
    static void save(Context c) {
        try {
            int w = wheel(), h = headUnit();
            boolean mod = Mod.is == Mod.YES;
            if (w != OFF) key(WHEEL_KEY, mod ? Mod.PREFIX + Mod.IDS[w] : action(w));
            if (h != OFF) mode("setCustomKey", mod ? Mod.PREFIX + Mod.IDS[h] : action(h));
            if (mod && (w != OFF || h != OFF)) CarWriter.log(c, "★ keys: handed over to HMG-API" + (h != OFF ? ", head unit: " + NAMES[h] : "") + (w != OFF ? ", wheel: " + NAMES[w] : ""));
        } catch (Throwable t) {
            CarWriter.log(c, "★ keys: couldn't save them with the car (" + HevSource.root(t) + ")");
        }
    }

    /**
     * For a mode service without setKey: writes a request that the NEMESIS package's root service applies
     * within a few seconds, and waits for it. It lasts until the head unit restarts.
     */
    private static void setWheelAsRoot(Context c, int what) {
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
                String m = "No answer. Restart the head unit, then try again.";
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

    private static void key(int which, String action) throws Exception {
        Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "com.hkmc.micom.mode");
        if (b == null) throw new IllegalStateException("the car's mode service isn't running");
        Object svc = Class.forName("com.hkmc.mode.IModeManager$Stub").getMethod("asInterface", android.os.IBinder.class).invoke(null, b);
        Class.forName("com.hkmc.mode.IModeManager").getMethod("setKey", int.class, String.class).invoke(svc, which, action);
    }

    /** what holding a ★ key does (OFF: nothing of ours). Ours alone: the car has no setting for it */
    static int hold(Context c, boolean wheelKey) {
        int w = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt(wheelKey ? "wheelHold" : "headHold", OFF);
        return w > OFF && w < NAMES.length ? w : OFF;
    }

    static void setHold(Context c, boolean wheelKey, int what) {
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putInt(wheelKey ? "wheelHold" : "headHold", what).apply();
        CarWriter.log(c, (wheelKey ? "wheel" : "head unit") + " ★ key held: " + NAMES[what]);
    }

    /**
     * A held ★ key. The car sends "None" for it whatever the key is set to (with EXTRA_RUNNING_STATE 2, where a press has 1; never
     * both), its button settings open on that, and that page sets a key back to None when it doesn't know its action. So a held key does what
     * was chosen for it here, and with nothing chosen, on a key whose press is ours, Kilowatch's own page for the keys opens instead of the
     * car's: it's an ordered broadcast, we come before the car's page (0) and after ccNC Home (1000), which keeps a key held for its own apps.
     */
    public static final class Held extends BroadcastReceiver {
        static final int NOTHING = -1, PAGE = -2;

        /** what to do with this broadcast: an action of ours, PAGE, or NOTHING (the car's) */
        static int todo(Context c, String action, int state) {
            boolean wheelKey = WHEEL_NONE.equals(action);
            if (!wheelKey && !HEAD_NONE.equals(action) || state != 2) return NOTHING;
            int what = hold(c, wheelKey);
            if (what != OFF) return what;
            return (wheelKey ? wheel() : headUnit()) != OFF ? PAGE : NOTHING;   // the car's page doesn't know our actions, also with HMG-API; it knows HMG-API's names for them
        }

        /** others that wait for a held key: they still get it, as from ccNC Home */
        private static final String[] OTHERS = { "com.nemesis.manager", "com.daudio.app.voicememo" };

        @Override
        public void onReceive(Context c, Intent i) {
            int what = isOrderedBroadcast() ? todo(c, i.getAction(), i.getIntExtra("com.hkmc.mode.EXTRA_RUNNING_STATE", 0)) : NOTHING;
            if (what == NOTHING) return;
            try {
                if (what == PAGE) c.startActivity(new Intent(Intent.ACTION_MAIN).setClassName(c, "com.nemesis.kilowatch.MainActivity").putExtra("keys", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                else c.sendBroadcast(new Intent(action(what)).setClass(c, StarKey.class));   // as a press of a key set to it
                abortBroadcast();
                for (String p : OTHERS) c.sendBroadcast(new Intent(i).setComponent(null).setPackage(p));
            } catch (RuntimeException ignored) { }   // left to the car's page
        }
    }

    private static String prop(String key, String def) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class).invoke(null, key, def);
        } catch (Throwable t) {
            return def;
        }
    }

    /** something to say, wherever the owner is: Kilowatch's own pop-up when it's on screen, else the car's (plain, 3.5 s; more in a row stay up longer) */
    static void say(Context c, int kind, String text, int times) {
        if (Monitor.fast) { Monitor.said = new Object[] { kind, text }; return; }
        for (int i = 0; i < times; i++) toast(c, text);
    }

    /** the car's own toast (automotive-service shows it over whatever is on the screen) */
    static void toast(Context c, String text) {
        c.sendBroadcast(new Intent("com.hkmc.intent.action.TOAST")
            .putExtra("com.hkmc.intent.extra.TOAST_MESSAGE", text)
            .putExtra("com.hkmc.intent.extra.TOAST_POPUPSHOWING", true));
    }
}
