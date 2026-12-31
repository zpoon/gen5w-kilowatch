import com.nemesis.kilowatch.core.Glow;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The charge light (core/Glow) against a pretend car's light, its owner, and other apps that want it too; tests/run.sh */
public final class GlowTest {
    static int bad, ran;
    static void is(boolean ok, String what) { ran++; if (!ok) { bad++; System.out.println("FAIL charge light: " + what); } }

    static final int YELLOW = 20767, GREEN = 20766, BLUE = 20765, CUSTOM = 772;

    /** the car: a chosen colour, a brightness, and what's really shown; answers half a second late */
    static final class Light implements Glow.Car {
        int key = BLUE, bright = 8; int[] custom = { 100, 50, 25 }, over;   // over: another app draws this on top
        boolean deaf, mute, noStatus, refuses;
        String kept; int sent; long now; final List<String> log = new ArrayList<String>();
        final List<long[]> asked = new ArrayList<long[]>();
        Glow g;
        int[] shown() { int[] c = over != null ? over : key == CUSTOM ? custom : new int[] { key % 511, key % 317, key % 101 }; return new int[] { c[0], c[1], c[2], bright }; }
        public void ask() { if (!mute) asked.add(new long[] { now + 500, 0 }); }
        public void choose(int k) { sent++; if (deaf || refuses) return; key = k; if (k == CUSTOM) custom = new int[] { 1, 1, 1 }; }   // the stock app forgets a colour picked elsewhere
        public void bright(int l) { sent++; if (deaf) return; bright = l; asked.add(new long[] { now + 300, 1 }); }
        public void rgb(int[] own) { sent++; if (!deaf) custom = new int[] { own[1], own[2], own[3] }; }
        public void keep(String s) { kept = s; }
        public void log(String s) { log.add(s); }
        void heard() { if (!noStatus && g != null) g.status(shown(), now); }
    }

    static final class Sim {
        final Light c = new Light(); final Glow.In in = new Glow.In(); long t = 1000000; Glow g;
        Sim() { this(null); }
        Sim(String owed) { c.now = t; g = new Glow(c, owed); c.g = g; in.on = in.may = in.plugged = in.charging = true; in.soc = 40; in.limit = 80; in.yellow = YELLOW; in.green = GREEN; }
        void run(int seconds) { for (int i = 0; i < seconds * 4; i++) tick(); }
        void tick() {
            t += 250; c.now = t;
            for (int k = c.asked.size() - 1; k >= 0; k--) if (c.asked.get(k)[0] <= t) { boolean both = c.asked.remove(k)[1] == 0; if (both) g.colour(c.key, t); c.heard(); }
            g.step(in, t);
        }
        /** the app stopped and started again */
        void restart() { c.asked.clear(); g = new Glow(c, c.kept); c.g = g; }
        boolean own() { return c.key == BLUE && c.bright == 8 && c.kept == null; }
    }

    public static void main(String[] a) {
        Sim s = new Sim();
        s.run(8); is(s.c.sent == 0, "only watches at first");
        s.run(10); is(s.c.key == YELLOW && s.c.bright == 8 && s.c.sent == 1, "yellow, with one command");
        s.run(600); is(s.c.sent == 1, "nothing more while it charges");
        s.in.soc = 70; s.run(5); is(s.c.key == GREEN && s.c.sent == 2, "green for the last stretch");
        s.in.soc = 69; s.run(20); is(s.c.key == GREEN, "never back to yellow");
        s.in.soc = 80; s.in.charging = false; s.run(9); is(s.c.bright == 8, "a pause isn't the end");
        int dark = 0, last = 8; for (int i = 0; i < 80; i++) { s.tick(); if (s.c.bright != last && s.c.bright == Glow.OFF) dark++; last = s.c.bright; }
        is(dark == 3, "three blinks, not " + dark); is(s.own() && s.g.phase == Glow.Phase.IDLE, "then the owner's own");
        s.in.charging = true; int n = s.c.sent; s.run(60); is(s.c.sent == n, "a top-up at the limit changes nothing");

        s = new Sim(); s.in.soc = 75; s.run(15); is(s.c.key == GREEN && s.c.sent == 1, "started near the limit: green at once");
        s.in.charging = false; s.run(40); is(s.c.key == GREEN, "stopped short: still waiting"); s.run(40); is(s.own(), "stopped short: no blinks, the owner's own");

        // every way out
        for (int way = 0; way < 4; way++) for (int at = 0; at < 200; at++) {
            s = new Sim(); s.in.soc = 78; s.run(5); if (at > 60) { s.run(20); s.in.soc = 80; s.in.charging = false; }
            for (int i = 0; i < at; i++) s.tick();
            if (way == 0) s.in.plugged = s.in.charging = false; else if (way == 1) s.in.may = false; else if (way == 2) s.in.may = s.in.on = false; else { s.restart(); s.in.may = false; }
            s.run(30); is(s.own(), "way out " + way + " after " + at + " quarter seconds: " + s.c.key + " at " + s.c.bright + ", kept " + s.c.kept);
        }

        // the owner, meanwhile
        s = new Sim(); s.run(30); s.c.key = 20763; s.run(600); is(s.c.key == 20763 && s.c.kept == null && s.c.sent == 1, "a colour the owner picks stays, and ours doesn't return");
        s.in.may = false; s.run(5); s.in.may = true; s.run(60); is(s.c.sent == 1, "not after switching the car off and on in the same charge either");
        s.in.plugged = s.in.charging = false; s.run(5); s.in.plugged = s.in.charging = true; s.run(30); is(s.c.key == YELLOW, "in the next charge it does");
        s = new Sim(); s.run(30); s.c.bright = 4; s.run(30); is(s.c.key == BLUE && s.c.bright == 4 && s.c.kept == null, "a brightness the owner picks stays, with their colour");
        s = new Sim(); s.run(30); s.c.bright = Glow.OFF; s.run(30); is(s.c.key == BLUE && s.c.bright == Glow.OFF && s.c.kept == null, "switched off by the owner: stays off");
        s = new Sim(); s.c.bright = Glow.OFF; s.run(60); is(s.c.sent == 0, "off before: nothing is sent");
        s = new Sim(); s.c.key = CUSTOM; s.run(30); s.in.may = false; s.run(20); is(s.c.key == CUSTOM && s.c.custom[0] == 100 && s.c.custom[2] == 25, "a custom colour comes back as it was");
        s = new Sim(); s.c.key = 779; s.run(60); is(s.c.sent == 0, "two custom colours: left alone");

        // other apps
        s = new Sim(); for (int i = 0; i < 400; i++) { s.c.over = new int[] { i % 60, 3, 3 }; s.tick(); } is(s.c.sent == 0, "a light that moves is never touched");
        s = new Sim(); for (int i = 0; i < 400; i++) { s.c.bright = 2 + i / 4 % 9; s.tick(); } is(s.c.sent == 0, "nor one whose brightness moves");
        s = new Sim(); s.run(30); n = s.c.sent;
        for (int i = 0; i < 1200; i++) { s.c.over = new int[] { i % 60, 3, 3 }; s.tick(); }
        is(s.c.sent == n && s.c.kept != null, "one that starts later is left to it: nothing sent, what we owe not forgotten");
        s.c.over = null; s.run(40); is(s.own(), "and once it stops, the owner's own goes back");
        s = new Sim(); s.run(30); n = s.c.sent; s.c.over = new int[] { 9, 9, 9 }; s.in.plugged = s.in.charging = false; s.c.heard(); s.run(120); is(s.c.sent == n, "another app's still colour isn't put back over");

        // a car that doesn't answer, or doesn't do it
        s = new Sim(); s.c.mute = true; s.run(120); is(s.c.sent == 0, "no answers: nothing is sent");
        s = new Sim(); s.c.noStatus = true; s.run(120); is(s.c.sent == 0 && !s.g.why.isEmpty(), "no brightness: nothing is sent, and it says why");
        s = new Sim(); s.c.refuses = true; s.run(120); is(s.own() && s.c.sent <= 2, "a colour the car doesn't take: once, not again");
        s = new Sim(); s.in.green = 0; s.run(60); is(s.c.sent == 0, "no green to pick: nothing");
        s = new Sim(); s.run(30); s.c.deaf = true; s.in.may = false; s.run(3600); is(s.c.kept != null && s.c.sent < 80, "can't be put back: kept, and asked about once a minute, not " + s.c.sent + " commands");
        s.c.deaf = false; s.run(90); is(s.own(), "then put back");
        s = new Sim("rubbish"); is(!s.g.busy() && s.c.kept == null, "a damaged note is dropped");

        // anything, in any order: the owner's own light, or somebody's later choice, always comes back
        Random r = new Random(7);
        for (int run = 0; run < 3000; run++) {
            s = new Sim(); int key = BLUE, bright = 8;
            for (int k = 0; k < 12; k++) {
                s.run(r.nextInt(25));
                switch (r.nextInt(8)) {
                    case 0: s.in.charging = !s.in.charging && s.in.plugged; break;
                    case 1: s.in.plugged = !s.in.plugged; s.in.charging = s.in.plugged; break;
                    case 2: s.in.may = !s.in.may; break;
                    case 3: s.restart(); break;
                    case 4: s.in.soc = 40 + r.nextInt(41); break;
                    case 5: s.c.key = key = 20770; break;
                    case 6: s.c.asked.clear(); break;
                    default: s.in.soc = 80; s.in.charging = false;
                }
            }
            s.in.plugged = s.in.charging = false; s.run(150);
            is(s.c.key == key && s.c.bright == bright && s.c.kept == null, "random run " + run + ": " + s.c.key + " at " + s.c.bright + " (" + key + "), kept " + s.c.kept);
        }

        List<Object[]> o = new ArrayList<Object[]>();
        for (Object[] x : new Object[][] { { 761, "Green" }, { 20757, "Golden Insight" }, { 20755, "Peaceful Forest" }, { 20766, "Jade Green" }, { 20767, "Orchid Green" }, { 20768, "Freesia Yellow" } }) o.add(x);
        is(Glow.pick(o, true)[0] == 20768 && Glow.pick(o, true)[1] == 20767, "a Hyundai's yellow and green");
        is(Glow.pick(o.subList(0, 3), false)[0] == 20757 && Glow.pick(o.subList(0, 3), false)[1] == 20755, "a Kia's");
        is(Glow.pick(o.subList(0, 3), true)[0] == 0, "Kia colours listed on a Hyundai aren't used");
        is(java.util.Arrays.toString(Glow.report(new byte[] { 1, (byte) 0xe9, 1, 0x3e, 1, 0x3e, 0x0b, 1, 1 })).equals("[489, 318, 318, 11]") && Glow.report(new byte[3]) == null, "the car's report");
        System.out.println((bad == 0 ? "ok   charge light: " : "FAIL charge light: " + bad + " of ") + ran + " checks");
        if (bad > 0) System.exit(1);
    }
}
