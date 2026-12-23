package com.nemesis.kilowatch.core;

/**
 * One climate run with the car parked: the steps the car's own telematics app takes for the
 * phone app's "start climate" (RemoteControlImmediatelyClimateMgr), with the same checks, then
 * watching it and always putting things back. Plain Java against {@link Car}, so every way it
 * can end is tested off-car.
 *
 *  1. keep the head unit powered, ask for the car's network (IG3); wait up to 20 s
 *  2. check: not READY, in Park, no fault, enough battery. Anything unknown is a no
 *  3. ask for climate; wait up to 60 s for the blower
 *  4. until the time is up: stop early if the car is switched on, climate ends by itself, the
 *     battery gets low, or the owner stops it
 *  5. stop climate, let go of the network, let the head unit sleep: whatever happened before
 */
public final class ClimateRun {
    public interface Car {
        void keepPower(boolean on) throws Exception;
        /** wakes the car's body bus, as the telematics app does before it asks for the network */
        void wakeBus() throws Exception;
        /** the car answers: its bus is awake, or was when the head unit started. False after our own timer (notes, "Quick test on the car") */
        boolean awake() throws Exception;
        /** the car's network with the car off (IG3), as the telematics app asks for it; relay: the mode it sends with that, 0 for off */
        void network(boolean on, int relay) throws Exception;
        boolean networkOn() throws Exception;
        /** 1 READY, 0 not, -1 unknown */
        int ready() throws Exception;
        /** true only when the car says it's in Park */
        boolean park() throws Exception;
        boolean fault() throws Exception;
        /** battery level in %, NaN unknown */
        float soc() throws Exception;
        /** blower 1-10 while climate runs, 0 off */
        int blower() throws Exception;
        void start(int temp, boolean defrost) throws Exception;
        /** the stop request, then its end (the telematics app sends both) */
        void stop() throws Exception;
        void stopEnd() throws Exception;
        void sleep(long ms);
        long now();
        void log(String line);
    }

    public interface Control {
        /** true once the owner has stopped it (or switched changes off) */
        boolean stopped();
        /** climate is running, until this time */
        void running(long until);
    }

    /** how it ended: ran is true when climate was seen running */
    public static final class Result {
        public final boolean ran;
        public final String text;
        Result(boolean ran, String text) { this.ran = ran; this.text = text; }
    }

    /**
     * The relay modes to ask with, in turn. 0 is what the car's own 12 V check sends (its IG3Checker,
     * mode 4), and the network came on with it at once on a parked car; 3 is the phone app's climate
     * start, 1 its status refresh (notes/vehicle-commands.md, "Third run").
     */
    static final int[] RELAY = { 0, 3, 1 };

    private static final long STEP = 2000, WATCH = 5000;
    static final int WAKES = 4;

    private ClimateRun() { }

    public static Result run(Car car, Control ctl, int temp, boolean defrost, int minutes) {
        Result r;
        boolean asked = false, driving = false;
        try {
            if (temp < ClimatePlan.TEMP_MIN || temp > ClimatePlan.TEMP_MAX) return new Result(false, "Not started: temperature out of range.");
            if (minutes < 1 || minutes > 30) return new Result(false, "Not started: run time out of range.");
            if (car.ready() == 1) return new Result(false, "Not started: the car is already on.");
        } catch (Exception e) {
            return new Result(false, "Not started: " + why(e));
        }
        try {
            car.keepPower(true);
            String no = open(car, ctl);
            if (no == null) no = check(car);
            if (no != null) {
                r = new Result(false, "Not started: " + no);
            } else {
                asked = true;   // before it's sent: a failed call may still have reached the car
                car.start(temp, defrost);
                boolean on = false, lost = false;
                for (long t = 0; t < 60000 && !on && !ctl.stopped(); t += STEP) {
                    car.sleep(STEP);
                    on = blowing(car);
                    if (on) break;
                    if (!keep(car)) lost = true;
                    else if (lost) { lost = false; car.log("asking for climate again"); car.start(temp, defrost); }   // it may have been lost with the network
                }
                if (!on) {
                    r = new Result(false, ctl.stopped() ? "Stopped before climate started." : "The car didn't start climate.");
                } else {
                    long until = car.now() + minutes * 60000L;
                    ctl.running(until);
                    car.log("running, blower " + car.blower());
                    String end = null;
                    int off = 0;
                    // counted in steps as well as by the clock: a clock set back can't stretch it
                    for (long left = minutes * 60000L; left > 0 && car.now() < until; left -= WATCH) {
                        car.sleep(WATCH);
                        if (ctl.stopped()) { end = "Climate stopped."; break; }
                        if (car.ready() == 1) { driving = true; end = "Climate ran until the car was switched on."; break; }
                        float soc = car.soc();
                        if (!Float.isNaN(soc) && soc < ClimatePlan.MIN_SOC) { end = "Climate stopped: the battery is below " + ClimatePlan.MIN_SOC + "%."; break; }
                        keep(car);
                        off = blowing(car) ? 0 : off + 1;
                        if (off >= 3) { end = "The car ended climate early."; break; }
                    }
                    r = new Result(true, end != null ? end : "Climate ran for " + minutes + " min.");
                }
            }
        } catch (Exception e) {
            r = new Result(asked, "Climate: " + why(e));
        }
        String left = close(car, asked, driving);
        return left == null ? r : new Result(r.ran, r.text + " " + left);
    }

    private static int relay;   // what the network last came on with

    /**
     * Asks for the network again when it has gone off during a run: the car's own 12 V check lets it go
     * after 20 s, ours or not. False while it's off.
     */
    private static boolean keep(Car car) throws Exception {
        if (car.networkOn()) return true;
        car.log("the network went off: asking again");
        car.network(true, relay);
        return false;
    }

    /** asks for the car's network, three times over 21 s as the telematics app does */
    private static String open(Car car, Control ctl) throws Exception {
        if (car.networkOn()) {   // the car has it on for its own check: take it over while it's there
            relay = RELAY[0];
            car.log("the network is on already");
            car.network(true, relay);
            return null;
        }
        boolean awake = awake(car);
        wake(car);
        car.sleep(1000);   // what the car's own remote lock leaves between the two
        // asleep: asked again every 3 s, as the stock surround view does, until it answers
        for (int n = 1; !awake && n <= WAKES; n++) {
            for (int i = 0; i < 3 && !awake; i++) {
                if (ctl.stopped()) return "stopped.";
                car.sleep(1000);
                awake = awake(car);
            }
            if (awake) car.log("the car answered after " + n + " wake-up requests");
            else if (n < WAKES) wake(car);
            else car.log("the car didn't answer " + n + " wake-up requests");
        }
        for (int i = 0; i < 7 * RELAY.length; i++) {
            relay = RELAY[i / 7];
            if (i % 7 == 0) {
                if (!awake && i > 0) wake(car);
                car.network(true, relay);
            }
            car.sleep(1000);
            if (ctl.stopped()) return "stopped.";
            if (car.networkOn()) { car.log("the network came on with relay mode " + relay + ", after " + (i % 7 + 1) + " s"); car.sleep(3000); return null; }   // the readings come in after it
        }
        return "the car's network didn't wake up.";
    }

    private static boolean awake(Car car) {
        try { return car.awake(); } catch (Exception e) { return false; }
    }

    private static void wake(Car car) {
        try { car.wakeBus(); } catch (Exception e) { car.log("waking the bus: " + why(e)); }   // the network may come on without it
    }

    private static String check(Car car) throws Exception {
        String no = null;
        for (int i = 0; i < 5; i++) {   // a reading can take a few seconds after the wake
            int ready = car.ready();
            float soc = car.soc();
            if (ready == 1) return "the car is already on.";
            if (ready != 0) no = "can't tell whether the car is on.";
            else if (!car.park()) no = "the car doesn't say it's in Park.";
            else if (Float.isNaN(soc)) no = "can't read the battery level.";
            else if (soc < ClimatePlan.MIN_SOC) return "the battery is below " + ClimatePlan.MIN_SOC + "%.";
            else if (car.fault()) no = "the car reports a fault.";
            else return null;
            car.sleep(STEP);
        }
        return no;
    }

    private static boolean blowing(Car car) throws Exception {
        int b = car.blower();
        return b >= 1 && b <= 10;
    }

    /**
     * Puts everything back, each step on its own so one failing doesn't stop the rest. With the
     * car switched on by the driver, climate is theirs: only our request is cleared. Also run at
     * the next start of the service if the head unit went down during a run.
     */
    public static String close(Car car, boolean asked, boolean driving) {
        String bad = null;
        if (asked) {
            if (!driving) {
                try {
                    car.stop();
                    for (int i = 0; i < 10 && blowing(car); i++) car.sleep(STEP);
                } catch (Exception e) { bad = why(e); }
            }
            try { car.stopEnd(); } catch (Exception e) { bad = why(e); }
        }
        try { car.network(false, 0); } catch (Exception e) { bad = why(e); }
        try { car.keepPower(false); } catch (Exception e) { bad = why(e); }
        if (bad != null) car.log("putting things back: " + bad);
        return bad == null ? null : "Something didn't go back as it was: " + bad;
    }

    private static String why(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
    }
}
