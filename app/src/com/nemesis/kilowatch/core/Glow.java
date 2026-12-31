package com.nemesis.kilowatch.core;

/**
 * The charge light: the car's ambient light yellow while it charges, green for the last stretch, three slow blinks when the limit is
 * reached, then the owner's own light again (notes/charge-light.md). This decides; ChargeGlow is the car.
 *
 * The light isn't ours. So: it's watched first and left alone if anything moves it; anyone else's change ends ours for this charge;
 * what was there is stored before the first change and goes back only while the light still shows ours; and as few commands as possible.
 * Never blocks: step() is called a few times a second, the car's answers come in through colour() and status().
 */
public final class Glow {
    /** the car's brightness: 1 is off, 2 to 11 are its menu's levels 1 to 10 */
    public static final int OFF = 1, MIN = 2, MAX = 11;
    public static final int WATCH_MS = 10000, ASK_MS = 2000, HOLD_ASK_MS = 5000, ECHO_MS = 5000, BLINK_MS = 1000, BLINKS = 3;
    /** a pause isn't the end of a charge; the limit reached is said sooner */
    public static final int DONE_MS = 10000, OVER_MS = 60000;
    /** the last points to the limit, in green */
    public static final int LAST = 10;

    public interface Car {
        /** asks for the chosen colour and for the light's state; both answers come later */
        void ask();
        /** picks one of the car's own named colours */
        void choose(int key);
        void bright(int level);
        /** the owner's custom colour, as the car had reported it */
        void rgb(int[] own);
        /** kept over a restart; null: nothing owed */
        void keep(String owed);
        void log(String line);
    }

    /** what step() goes by */
    public static final class In {
        /** the switch on, nobody else's charge light, the car on and in Park */
        public boolean may;
        /** the switch by itself */
        public boolean on;
        public boolean charging, plugged;
        public float soc = Float.NaN;
        public int limit = -1;
        /** the car's named yellow and green; 0 when it has none */
        public int yellow, green;
    }

    public enum Phase { IDLE, WATCH, HOLD, BLINK, GIVE, WAIT, LEAVE }

    public Phase phase = Phase.IDLE;
    /** why it's left alone, for the settings page; "" otherwise */
    public String why = "";

    private final Car car;
    private long at, askedAt = -ASK_MS, startedAt, overSince;
    // the owner's: colour, red, green, blue, brightness; and the two of ours that went out
    private int[] own;
    private int yellow, green;
    private boolean dark;                       // we turned it off (a blink) and it isn't back on yet
    // the car's last answers, and since when the light has held still
    private int key = -1;
    private int[] seen;
    private long keyAt = -1, seenAt = -1;
    private boolean moved;
    private int set = -1, before = -1;          // the colour asked for last, and the one it replaced
    private long setAt, brightAt = -ECHO_MS;
    private int[] ours;                         // the light's red, green, blue once it shows ours
    private long oursFrom;
    private int blinks, sends;
    private long sentAt;
    private long now;

    public Glow(Car car, String owed) {
        this.car = car;
        try {
            if (owed == null || owed.isEmpty()) return;
            String[] v = owed.split(",");
            own = new int[] { Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2]), Integer.parseInt(v[3]), Integer.parseInt(v[4]) };
            yellow = Integer.parseInt(v[5]); green = Integer.parseInt(v[6]); dark = "1".equals(v[7]);
            phase = Phase.GIVE;                 // cut off halfway: put right first
        } catch (RuntimeException e) { own = null; car.keep(null); }
    }

    /** something to do, or still to put back */
    public boolean busy() { return phase != Phase.IDLE; }
    public boolean owes() { return own != null; }

    // ------------------------------------------------------------ the car's answers

    /** the chosen colour's key */
    public void colour(int k, long t) {
        if (k <= 0) return;
        if (phase == Phase.WATCH && key > 0 && k != key) moved = true;
        key = k; keyAt = t;
        if ((phase == Phase.HOLD || phase == Phase.BLINK) && k != set && !(k == before && ours == null)) {   // the old one until the car has changed over
            car.log("someone else chose a colour: left to them");
            forget(); leave("Changed by you or another app");
        }
    }

    /** red, green, blue and brightness */
    public void status(int[] s, long t) {
        if (s == null || s.length < 4) return;
        boolean same = seen == null || rgb(seen, s) && seen[3] == s[3];
        if (phase == Phase.WATCH && !same) moved = true;
        seen = s.clone(); seenAt = t;
        if (phase != Phase.HOLD && phase != Phase.BLINK) return;
        // off is ours only around a blink; the owner's level is what we send too
        boolean blink = t - brightAt < ECHO_MS;
        if (s[3] != own[4] && !(blink && s[3] == OFF)) {
            car.log("someone else set the brightness to " + s[3] + ": kept, our colour goes");
            own[4] = s[3]; dark = false; store(); go(Phase.GIVE, t);
            why = "Changed by you or another app";
            return;
        }
        if (key != set || t < oursFrom || s[3] == OFF) return;  // still changing over, or dark
        if (ours == null) ours = s.clone();
        else if (!rgb(ours, s)) {                // another mod draws over the colour that's chosen: ours is still under it
            car.log("another app is driving the light: left to it");
            boolean lit = !dark;
            dark = false; store();
            go(Phase.WAIT, t); why = "Another app is using the light";
            if (!lit) car.bright(own[4]);
        }
    }

    // ------------------------------------------------------------ what happens next

    public void step(In in, long t) {
        now = t;
        if (in.charging) overSince = 0; else if (overSince == 0) overSince = t;
        boolean over = !in.plugged || !in.charging && t - overSince >= OVER_MS;
        switch (phase) {
            case IDLE:
                if (!in.may || !in.charging || !in.plugged || complete(in)) return;
                if (in.yellow <= 0 || in.green <= 0) { leave("This car has no yellow and green to pick"); return; }
                why = ""; key = -1; seen = null; moved = false; startedAt = t; yellow = in.yellow; green = in.green;
                go(Phase.WATCH, t);
                break;
            case WATCH:
                if (!in.may || over || !in.charging) { go(Phase.IDLE, t); return; }
                if (moved) { car.log("the light is moving: left alone"); leave("Another app is using the light"); return; }
                ask(ASK_MS);
                if (t - startedAt < WATCH_MS) return;
                if (key < 0 || seen == null) {
                    if (t - startedAt < 3 * WATCH_MS) return;   // the car's settings app can take a while after a start
                    car.log("no answer about " + (key < 0 ? "the colour" : "the brightness") + ": left alone"); leave("The car doesn't say what the light is"); return;
                }
                if (seen[3] < MIN || seen[3] > MAX) { leave("Your ambient light is off"); return; }
                if (!restorable(key)) { car.log("a custom two-colour light: left alone"); leave("Two custom colors can't be put back"); return; }
                if (!fresh()) return;
                own = new int[] { key, seen[0], seen[1], seen[2], seen[3] };
                dark = false; store();
                set = key;
                car.log("yours is " + key + " at " + seen[3]);
                go(Phase.HOLD, t);
                choose(last(in) ? green : yellow);
                break;
            case HOLD:
                if (!in.may || !in.plugged) { go(Phase.GIVE, t); return; }
                ask(t - setAt < ECHO_MS ? 1000 : HOLD_ASK_MS);
                if (key != set && t - setAt >= ECHO_MS) { car.log("the car didn't take the colour"); why = "The car didn't take the color"; go(Phase.GIVE, t); return; }
                if (in.charging) { int c = last(in) ? green : yellow; if (c == green && set != green) { if (fresh()) choose(green); else ask(ASK_MS); } return; }   // never back to yellow
                if (t - overSince >= DONE_MS && complete(in)) { blinks = 0; go(Phase.BLINK, t); at = t - BLINK_MS; car.log("limit reached: " + BLINKS + " blinks"); return; }
                if (t - overSince >= OVER_MS) go(Phase.GIVE, t);
                break;
            case BLINK:
                if (!in.may || !in.plugged) { go(Phase.GIVE, t); return; }
                if (t - at < BLINK_MS) return;
                at = t;
                if (!dark) {
                    if (blinks++ >= BLINKS) { go(Phase.GIVE, t); return; }
                    dark = true; store();        // before it goes dark: a restart now has to turn it on again
                    brightAt = t; car.bright(OFF);
                } else { brightAt = t; dark = false; store(); car.bright(own[4]); }
                break;
            case GIVE: give(t); break;
            case WAIT:                           // the other app stopped and ours shows again, for long enough: now yours can go back
                ask(HOLD_ASK_MS);
                if (key != set && keyAt > at) { forget(); leave(why); return; }
                if (ours == null || seen == null || !rgb(ours, seen)) startedAt = t;
                else if (t - startedAt >= WATCH_MS) go(Phase.GIVE, t);
                break;
            case LEAVE:
                if (over || !in.on) { why = ""; go(Phase.IDLE, t); }
                break;
        }
    }

    /** the owner's light again. What's stored goes only once the car says so; asked and sent a few times, then once a minute */
    private void give(long t) {
        if (keyAt < at) {                                       // what does it show now?
            if (t - askedAt >= (t - at > OVER_MS ? OVER_MS : ASK_MS)) { askedAt = t; car.ask(); }
            return;
        }
        boolean lit = !dark || seen != null && seenAt > brightAt && seen[3] != OFF;
        if (key == own[0] && lit) { car.log("yours is back"); forget(); done(); return; }
        if (key != own[0] && key != yellow && key != green) { forget(); done(); return; }   // somebody's own choice by now
        if (sends > 0 && t - sentAt < (sends < 4 ? ASK_MS : OVER_MS)) { ask(ASK_MS / 2); return; }
        if (!fresh()) { ask(ASK_MS); return; }
        sends++; sentAt = t;
        if (!lit) { brightAt = t; car.bright(own[4]); }
        if (key != own[0]) { car.choose(own[0]); if (custom(own[0])) car.rgb(own); }
        askedAt = t; car.ask();
    }

    /** given back or left to someone: ours again in the next charge, or in this one when only the car was switched off */
    private void done() { if (why.isEmpty()) go(Phase.IDLE, now); else leave(why); }

    private boolean last(In in) { return in.limit > 0 && in.soc >= in.limit - LAST; }
    private boolean complete(In in) { return in.limit > 0 && in.soc >= in.limit - 1.5f; }

    private void choose(int k) {
        before = set; set = k; setAt = now; ours = null; oursFrom = now + 2000;
        if (k == key) return;
        car.choose(k);
        car.log(k == green ? "green" : "yellow");
    }

    /** just heard from: a colour picked since the last answer would be lost to ours, so none is sent on an old one */
    private boolean fresh() { return now - keyAt <= 1000; }

    private void ask(int every) { if (now - askedAt >= every) { askedAt = now; car.ask(); } }

    private void go(Phase p, long t) { phase = p; at = t; if (p == Phase.GIVE) sends = 0; if (p == Phase.WAIT) startedAt = t; }
    private void leave(String reason) { why = reason; go(Phase.LEAVE, now); }
    private void forget() { own = null; dark = false; car.keep(null); }
    private void store() {
        car.keep(own[0] + "," + own[1] + "," + own[2] + "," + own[3] + "," + own[4] + "," + yellow + "," + green + "," + (dark ? 1 : 0));
    }

    private static boolean rgb(int[] a, int[] b) { return a[0] == b[0] && a[1] == b[1] && a[2] == b[2]; }

    /** the owner's own colour (761, on a Hyundai 772): its red, green and blue go back too */
    static boolean custom(int k) { return k == 761 || k == 772; }
    /** two custom colours: the car reports only one of them */
    static boolean restorable(int k) { return k != 779; }

    /** {red, green, blue, brightness} of the car's report (two bytes for each colour, high first), or null */
    public static int[] report(byte[] b) {
        if (b == null || b.length < 7) return null;
        return new int[] { two(b, 0), two(b, 2), two(b, 4), b[6] & 0xff };
    }

    private static int two(byte[] b, int i) { return (b[i] & 0xff) << 8 | b[i + 1] & 0xff; }

    /** best first, by the car's own English names; Hyundai's, then Kia's */
    private static final String[] YELLOWS = { "freesia yellow", "golden insight", "yellow", "orange delight", "orange" },
        GREENS = { "orchid green", "green", "jade green", "peaceful forest" };

    /** {yellow, green} of the car's options {key, name}; 0 for one it doesn't have. A Hyundai lists the Kia ones too but doesn't take them */
    public static int[] pick(java.util.List<Object[]> options, boolean hyundai) { return new int[] { pick(options, hyundai, YELLOWS), pick(options, hyundai, GREENS) }; }

    private static int pick(java.util.List<Object[]> options, boolean hyundai, String[] want) {
        for (String w : want) for (Object[] o : options) {
            int k = (Integer) o[0];
            if (k < 20000 || k >= 30000 || hyundai && k >= 20754 && k <= 20760) continue;
            if (w.equals(String.valueOf(o[1]).trim().toLowerCase(java.util.Locale.US))) return k;
        }
        return 0;
    }
}
