package com.nemesis.kilowatch.core;

/**
 * Power taken from the car while it stands: the level V2L stops at, and Utility Mode. What may be sent and
 * when, and what the car made of it, in words (notes/vehicle-commands.md). Plain Java, so it's tested off-car;
 * CarWriter sends.
 */
public final class CarPower {
    private CarPower() {}

    /** the V2L limits the car's own screen offers, %: the car's manual has the same range */
    public static final int MIN = 20, MAX = 80, STEP = 10;
    /** VCU_UTILMODUSMSTA */
    public static final int OFF = 1, ON = 2;
    /** VCU_UTILMODWRNMSGSTA: the car refused, as its conditions aren't met */
    public static final int REFUSED = 2;

    /** the only values that may ever be sent: raw, in half steps as the car keeps them (40 = 20 %) */
    public static boolean limitRaw(int raw) { return raw >= MIN * 2 && raw <= MAX * 2 && raw % (STEP * 2) == 0; }

    /** null: the limit may be sent; else why not. "asleep" cars report 0 for everything, so no limit either */
    public static String limitBlocked(Snapshot s, boolean allowed) {
        if (!allowed) return "Changing settings is off: switch it on in Settings.";
        if (s == null || s.v2lStopSoc < MIN || s.v2lStopSoc > MAX) return "The car isn't reporting its V2L limit.";
        return null;
    }

    /** what the limit means at the level now, or "" */
    public static String limitNote(Snapshot s, int pct) {
        if (s == null || Float.isNaN(s.soc) || pct < s.soc) return "";
        return "The battery is at " + Math.round(s.soc) + "%, so V2L " + (s.state == Snapshot.State.V2L ? "stops as soon as this is sent." : "won't start.");
    }

    public static String limitDone(int asked, int got) {
        return got == asked ? "V2L stops at " + asked + "%"
            : "Sent a V2L limit of " + asked + "%; the car shows " + (got > 0 ? got + "%" : "nothing yet") + ". If it stays that way, switch the car on and try again.";
    }

    /** null: Utility Mode may be asked for; else why not */
    public static String utilityBlocked(Snapshot s, boolean allowed) {
        if (s != null && s.utilityState == ON) return "It's already on.";
        if (!allowed) return "Changing settings is off: switch it on in Settings.";
        if (s == null || s.utilityState != OFF) return "The car isn't reporting Utility Mode.";
        if (!s.carOn) return "Switch the car on (READY) first.";
        if (!s.park) return "Put the car in Park first.";
        return null;
    }

    public static String utilityDone(int state, int warn) {
        if (state == ON) return "Utility Mode is on. Press the car's power button to end it.";
        if (warn == REFUSED) return "The car didn't turn it on: it needs READY, Park and a working parking brake.";
        return "Sent, but the car doesn't show Utility Mode yet.";
    }
}
