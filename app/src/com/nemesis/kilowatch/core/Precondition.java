package com.nemesis.kilowatch.core;

/**
 * The "Precondition battery" switch: what it shows, whether it may start, and when to keep
 * the request alive or cancel it, from the car's readings and what the owner asked for.
 * Plain Java, so the rules are tested off-car.
 *
 * The request is the car's own route conditioning (notes/vehicle-commands.md, "Conditioning
 * for a route"): the commands the navigation app sends with a route to a fast charger, as
 * paytondev's Launchpad sends them (Starter, in the app: PrecondControl). Starts only with the
 * car READY and not in utility mode, Battery conditioning on, the indicator off, the battery
 * under WARM_C and not under MIN_SOC; kept
 * alive every KEEP_MS; asked again when the indicator hasn't come on within confirmMs (tries times in all: the car can
 * refuse one and take the next); cancelled when the owner switches it off, when the last try isn't confirmed either, when the car stops conditioning, is switched off (not READY) or
 * the setting is turned off.
 */
public final class Precondition {
    /** how a request reaches the car; none yet */
    public interface Starter {
        void start() throws Exception;
        void keepAlive() throws Exception;
        void stop() throws Exception;
    }

    public enum Phase { OFF, STARTING, ON, STOPPING }

    /** above this the battery management won't heat: the Ioniq 5 owner-reported 21 C (70 F) */
    public static final int WARM_C = 21;
    /** at or below about this the car won't heat it (Ioniq5_CAN's manual: "higher than 20 %"); at 20 the car decides */
    public static final float MIN_SOC = 20;
    /** how long a try gets (the indicator comes on after 60 to 90 s): not less, as asking again could interrupt a start the car has taken */
    public static final long CONFIRM_MS = 2 * 60000L;
    /** the EV6 takes longer to confirm (Launchpad: five minutes), so it gets fewer tries */
    public static final long CONFIRM_EV6_MS = 5 * 60000L;
    /** how often the request is refreshed while it runs (the route distance and time) */
    public static final long KEEP_MS = 5000;

    public static final int TRIES = 3, TRIES_EV6 = 2;
    /** the car refuses a start for a few seconds after its setting is turned on (L1Z3's WiCAN firmware waits 3 s) */
    static final long SETTLE_MS = 5000;

    public long confirmMs = CONFIRM_MS;
    public int tries = TRIES;
    /** which try is under way, from 1; 0: the first is waiting for the setting to settle */
    public int attempt = 1;
    private long lastKeep, settingAt;
    private boolean settingOff;

    /** while warming: the battery temperature it started at, and the latest change (whole C) */
    public int startC = Integer.MIN_VALUE, lastC = Integer.MIN_VALUE;
    public long startAt, lastAt;
    /** the first degree's end: from there it warms steadily; before it the coolant is still warming up, which took twice as long per degree */
    public int firstC = Integer.MIN_VALUE;
    public long firstAt, seenAt;
    /** minutes a degree takes: about 2.5 until this car's own warm-ups say (an owner's 46 minutes, 2026-12-31); kept by PrecondControl */
    public float perC = 2.5f;
    /** degrees' worth of trust in perC next to what's measured this time */
    private static final int TRUST = 4;

    public Phase phase = Phase.OFF;
    public long since;            // when phase last changed
    public String note = "";      // the last thing worth telling the owner, or ""

    /** true while the car is conditioning, whoever started it */
    public static boolean running(Snapshot s) {
        return s != null && s.condActive == 1;
    }

    /** null if a request could be sent now, else why not, in words */
    public static String blocked(Snapshot s, Starter starter) {
        if (starter == null) return "Switch on “Let Kilowatch change charge settings” (Settings) first.";
        if (s == null) return "No reading from the car yet.";
        if (!s.carOn) return "Switch the car on (READY) first.";
        if (!s.conditioning) return "Turn the Battery Conditioning setting on in Plan first.";
        if (s.condActive < 0) return "The car isn't reporting its conditioning status.";
        if (s.condActive == 1) return null;   // already running: the switch just shows it
        return cant(s);
    }

    /** why the car itself wouldn't heat it now, or null */
    private static String cant(Snapshot s) {
        if (s.battTempC != Integer.MIN_VALUE && s.battTempC >= WARM_C) return "The battery is already warm; the car won't heat it.";
        if (s.soc < MIN_SOC) return "The battery is below 20%; the car won't heat it.";   // no reading (NaN): the car decides
        if (s.utility) return "The car won't heat the battery in utility mode.";
        return null;
    }

    /**
     * Whether the button is offered: not while fast charging (the car looks after the battery's
     * temperature itself), not while AC charging unless the car is READY (starting needs READY),
     * but always while a request of ours is under way, so it can be switched off.
     */
    public boolean offered(Snapshot s) {
        if (phase != Phase.OFF) return true;
        if (s != null && Integer.valueOf(255).equals(s.raw.get("EV_BATTERYCONDITIONING")) && s.raw.containsKey("HEV_CANDB_GEN") && CarKind.older(s.raw.get("HEV_CANDB_GEN"))) return false;   // it doesn't have it
        if (s == null || !s.charging) return true;
        return s.carOn && !s.fast;
    }

    /** the switch's position: on while asked for or while the car conditions */
    public boolean shownOn(Snapshot s) {
        return phase == Phase.STARTING || phase == Phase.ON || (phase == Phase.OFF && running(s));
    }

    /** one step with a new reading; returns what to send next: 's'tart, 'k'eep alive, 'x' stop, or 0 */
    public char step(Snapshot s, long now) {
        track(s, now);
        setting(s, now);
        boolean on = running(s);
        if ((phase == Phase.STARTING || phase == Phase.ON) && s != null) {
            if (!s.carOn) { set(Phase.STOPPING, now, "The car was switched off: conditioning cancelled."); return 'x'; }
            if (!s.conditioning) { set(Phase.STOPPING, now, "The Battery Conditioning setting was turned off: request cancelled."); return 'x'; }
        }
        switch (phase) {
            case STARTING:
                if (on) { set(Phase.ON, now, ""); return keep(now); }
                if (attempt == 0) {
                    if (settling(now)) return 0;
                    return send(now, 1);
                }
                if (now - since > confirmMs) {
                    String why = s == null ? null : cant(s);   // it can have warmed up, or run low, in the meantime
                    if (why == null && attempt < tries) return send(now, attempt + 1);
                    set(Phase.STOPPING, now, why != null ? why : "The car didn't start warming the battery after " + attempt + " tries.");
                    return 'x';
                }
                return keep(now);
            case ON:
                if (!on) { set(Phase.OFF, now, "The car stopped conditioning."); return 'x'; }
                return keep(now);
            case STOPPING:
                if (!on || now - since > CONFIRM_MS) set(Phase.OFF, now, note);
                return 0;
            default:
                return 0;
        }
    }

    /** the owner flipped the switch; returns what to send, as step() */
    public char toggle(Snapshot s, Starter starter, long now) {
        if (phase == Phase.STARTING || phase == Phase.ON) { set(Phase.STOPPING, now, ""); return 'x'; }
        String why = blocked(s, starter);
        if (why != null) { note = why; return 0; }
        if (running(s)) { note = "The car is already conditioning."; return 0; }
        set(Phase.STARTING, now, "");
        setting(s, now);
        if (settling(now)) { attempt = 0; return 0; }
        return send(now, 1);
    }

    private char send(long now, int n) {
        attempt = n;
        since = lastKeep = now;
        return 's';
    }

    /** when the car's setting was seen going on */
    private void setting(Snapshot s, long now) {
        if (s == null) return;
        if (!s.conditioning) settingOff = true;
        else if (settingOff) { settingOff = false; settingAt = now; }
    }

    private boolean settling(long now) { return settingAt > 0 && now >= settingAt && now - settingAt < SETTLE_MS; }

    /** 'k' at most every KEEP_MS (the screen samples every second) */
    private char keep(long now) {
        if (now - lastKeep < KEEP_MS) return 0;
        lastKeep = now;
        return 'k';
    }

    private void set(Phase p, long now, String n) {
        phase = p;
        since = now;
        note = n;
    }

    /** follows the battery temperature while it warms, for the progress bar */
    public void track(Snapshot s, long now) {
        boolean warming = running(s) || phase == Phase.STARTING || phase == Phase.ON;
        // a fast charge warms it by itself, and much faster: nothing to learn a warm-up's pace from
        if (!warming || s != null && s.charging && s.fast) { learn(); startC = lastC = firstC = Integer.MIN_VALUE; return; }
        seenAt = now;
        int t = s == null ? Integer.MIN_VALUE : s.battTempC;
        if (t == Integer.MIN_VALUE) return;
        if (startC == Integer.MIN_VALUE) { startC = lastC = t; startAt = lastAt = now; }
        else if (t != lastC) {
            if (firstC == Integer.MIN_VALUE && t > startC) {   // several degrees at once: it wasn't watched, so the time from the start is all there is
                boolean one = t == startC + 1;
                firstC = one ? t : startC; firstAt = one ? now : startAt;
            }
            lastC = t; lastAt = now;
        }
    }

    /** a warm-up of five degrees or more: half of what's expected of the next one */
    private void learn() {
        int up = firstC == Integer.MIN_VALUE ? 0 : lastC - firstC;
        if (up >= 5 && lastAt > firstAt) perC = Math.max(1, Math.min(8, (perC + (lastAt - firstAt) / 60000f / up) / 2));
    }

    /** 0..1 from where the warming started to WARM_C, or -1 if no temperature yet */
    public float progress(Snapshot s) {
        int t = s == null ? Integer.MIN_VALUE : s.battTempC;
        if (t == Integer.MIN_VALUE) return -1;
        int from = startC == Integer.MIN_VALUE ? t : Math.min(startC, t);
        if (t >= WARM_C) return 1;
        if (from >= WARM_C) return 1;
        return Math.max(0, Math.min(1, (t - from) / (float) (WARM_C - from)));
    }

    /** minutes until WARM_C, at the rate since the first degree and what this car usually takes; -1 before it has risen a degree */
    public int minutesLeft() {
        if (startC == Integer.MIN_VALUE || lastC <= startC || firstC == Integer.MIN_VALUE) return -1;
        if (lastC >= WARM_C) return 0;
        double per = (TRUST * perC + (lastAt - firstAt) / 60000.0) / (TRUST + lastC - firstC);
        double since = Math.min(per, (seenAt - lastAt) / 60000.0);   // counts down between two degrees too
        return (int) Math.max(1, Math.ceil((WARM_C - lastC) * per - since));
    }

    /** below this the battery charges noticeably slower on a fast charger: worth suggesting */
    public static final int COLD_C = 10;

    /**
     * Whether to suggest the button: the car on (READY), not charging, Battery conditioning on,
     * nothing running, and the battery under COLD_C. Only a hint on the screen: it never starts.
     */
    public boolean suggest(Snapshot s) {
        return s != null && phase == Phase.OFF && !running(s) && s.carOn && !s.charging && s.conditioning
            && !(s.soc < MIN_SOC) && !s.utility && s.battTempC != Integer.MIN_VALUE && s.battTempC < COLD_C;
    }

    /** the line under the switch */
    public String status(Snapshot s, long now) {
        boolean on = running(s);
        switch (phase) {
            case STARTING: return attempt > 1 ? "Asking again… try " + attempt + " of " + tries : "Starting… up to " + confirmMs / 60000 + " minutes";
            case STOPPING: return "Stopping…";
            case ON: return "Warming the battery · " + minutes(now - since);
            default:
                if (on) return "The car is warming it";
                if (!note.isEmpty() && note.length() <= 30) return note;   // longer ones go to the notice line
                if (s != null && s.battTempC != Integer.MIN_VALUE && s.battTempC >= WARM_C) return "Battery warm: no need";
                if (s != null && s.soc < MIN_SOC) return "Needs 20% or more";
                if (s != null && s.utility) return "Not in utility mode";
                if (suggest(s)) return "Cold: warm it to charge fast";
                return "Warms it for fast charging";
        }
    }

    static String minutes(long ms) {
        long m = Math.max(0, ms / 60000);
        return m < 1 ? "just started" : m + " min";
    }
}
