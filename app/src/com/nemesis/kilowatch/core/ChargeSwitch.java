package com.nemesis.kilowatch.core;

/**
 * Stopping an AC charge and starting it again the way the car's own telematics app does for the phone app:
 * requestImmediatelyCharging(source, command, ratio) of the telematics CAN service (notes/vehicle-commands.md).
 * A stop is a cancel request, taken back once the charge has ended; a start asks for charging now, up to a level.
 * What may be sent and when; plain Java, so it's tested off-car. CarWriter does the steps, ChargeNow sends.
 */
public final class ChargeSwitch {
    private ChargeSwitch() {}

    /** the lowest level the service can be asked to charge to */
    public static final int LOWEST = 40;

    /** {source, command, ratio} */
    public static final int[] CANCEL = { 1, 1, 0 }, RELEASE = { 0, 1, 0 };

    /** the ratio is the level to charge to; the service turns anything it doesn't know into 40 %, so never less */
    public static int[] start(int target) { return new int[] { 1, 0, target }; }

    /** the only three requests that may ever be sent */
    public static boolean ok(int source, int command, int ratio) {
        return command == 1 ? (source == 0 || source == 1) && ratio == 0 : command == 0 && source == 1 && ratio >= LOWEST && ratio <= 100;
    }

    /** true: a reading that says for sure whether it charges (a missing one, or a car asleep, reads as not charging) */
    public static boolean known(Snapshot s) { return s != null && s.raw.get("CHG_STS") != null && s.soc > 0; }

    /** an AC charge is running: the only one this can stop, as the car's own app doesn't use it at a fast charger */
    public static boolean canStop(Snapshot s) { return known(s) && s.charging && !s.fast; }

    /** null: a start may be sent; else why not. The car's app has the same conditions */
    public static String startBlocked(Snapshot s) {
        if (!known(s)) return "no reading from the car yet";
        if (s.charging) return "the car is charging already";
        if (s.fast) return "that only works on AC";
        if (!s.plugged) return "the car isn't plugged in";
        if (!s.park) return "the car isn't in Park";
        if (s.targetAc <= 0) return "the car hasn't reported its charge limit yet";
        if (s.soc >= s.targetAc) return "the battery is at its " + s.targetAc + "% limit";
        if (s.targetAc < LOWEST) return "it can't charge to a limit under " + LOWEST + "%. Raise the limit first";
        return null;
    }
}
