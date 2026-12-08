package com.nemesis.kilowatch.core;

/**
 * The "Precondition battery" switch: what it shows and whether it may start, from the car's
 * readings and what the owner asked for. Plain Java, so the rules are tested off-car.
 *
 * Sending is not built yet: starting conditioning needs car commands that haven't had their
 * own review (notes/vehicle-commands.md, "Conditioning for a route"). Until a Starter is
 * plugged in, the switch explains that, and the screen still shows conditioning the car runs
 * on its own (navigation to a fast charger, Launchpad, the setting while driving), from its
 * indicator.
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
    /** a request the car hasn't confirmed by then is given up (the indicator didn't come on) */
    public static final long CONFIRM_MS = 2 * 60000L;

    /** while warming: the battery temperature it started at, and the latest change (whole C) */
    public int startC = Integer.MIN_VALUE, lastC = Integer.MIN_VALUE;
    public long startAt, lastAt;

    public Phase phase = Phase.OFF;
    public long since;            // when phase last changed
    public String note = "";      // the last thing worth telling the owner, or ""

    /** true while the car is conditioning, whoever started it */
    public static boolean running(Snapshot s) {
        return s != null && s.condActive == 1;
    }

    /** null if a request could be sent now, else why not, in words */
    public static String blocked(Snapshot s, Starter starter) {
        if (starter == null) return "Kilowatch can't start conditioning yet: the car commands are still being reviewed.";
        if (s == null) return "No reading from the car yet.";
        if (!s.carOn) return "Switch the car on (READY) first.";
        if (!s.conditioning) return "Turn Battery conditioning on in the charge plan first.";
        if (s.condActive < 0) return "The car isn't reporting its conditioning status.";
        if (s.condActive == 1) return null;   // already running: the switch just shows it
        if (s.battTempC != Integer.MIN_VALUE && s.battTempC >= WARM_C) return "The battery is already warm; the car won't heat it.";
        return null;
    }

    /**
     * Whether the button is offered: not while fast charging (the car looks after the battery's
     * temperature itself), not while AC charging unless the car is READY (starting needs READY),
     * but always while a request of ours is under way, so it can be switched off.
     */
    public boolean offered(Snapshot s) {
        if (phase != Phase.OFF) return true;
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
        boolean on = running(s);
        switch (phase) {
            case STARTING:
                if (on) { set(Phase.ON, now, ""); return 'k'; }
                if (now - since > CONFIRM_MS) { set(Phase.STOPPING, now, "The car didn't start conditioning within 2 minutes."); return 'x'; }
                return 'k';
            case ON:
                if (!on) { set(Phase.OFF, now, "The car stopped conditioning."); return 'x'; }
                return 'k';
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
        return 's';
    }

    private void set(Phase p, long now, String n) {
        phase = p;
        since = now;
        note = n;
    }

    /** follows the battery temperature while it warms, for the progress bar */
    public void track(Snapshot s, long now) {
        boolean warming = running(s) || phase == Phase.STARTING || phase == Phase.ON;
        if (!warming) { startC = lastC = Integer.MIN_VALUE; return; }
        int t = s == null ? Integer.MIN_VALUE : s.battTempC;
        if (t == Integer.MIN_VALUE) return;
        if (startC == Integer.MIN_VALUE) { startC = lastC = t; startAt = lastAt = now; }
        else if (t != lastC) { lastC = t; lastAt = now; }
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

    /** minutes until WARM_C at the rate seen so far, or -1 before it has risen a degree */
    public int minutesLeft() {
        if (startC == Integer.MIN_VALUE || lastC <= startC || lastAt <= startAt) return -1;
        if (lastC >= WARM_C) return 0;
        double perMs = (lastC - startC) / (double) (lastAt - startAt);
        return (int) Math.ceil((WARM_C - lastC) / perMs / 60000.0);
    }

    /** the line under the switch */
    public String status(Snapshot s, long now) {
        boolean on = running(s);
        switch (phase) {
            case STARTING: return "Starting… the car confirms within a minute or two";
            case STOPPING: return "Stopping…";
            case ON: return "Warming the battery · " + minutes(now - since);
            default:
                if (on) return "The car is conditioning the battery";
                if (!note.isEmpty() && note.length() <= 40) return note;   // longer ones go to the notice line
                if (s != null && s.battTempC != Integer.MIN_VALUE && s.battTempC >= WARM_C) return "Battery warm: no need";
                return "Warms the battery for fast charging";
        }
    }

    static String minutes(long ms) {
        long m = Math.max(0, ms / 60000);
        return m < 1 ? "just started" : m + " min";
    }
}
