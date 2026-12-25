package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The game behind the pixel car: four lanes, cones to miss, electrons to pick up. The battery
 * runs down faster and faster; the run ends when it's empty. Its size comes from what the car
 * has charged this session, so a longer charge is a longer run. Only rules here: no Android, no car.
 */
public final class Racer {
    public static final int LANES = 4, READY = 0, RUN = 1, OVER = 2, CONE = 0, ELECTRON = 1;
    /** where the car is along the road, back to front, in the screen's 1920 across */
    public static final float BACK = 250, FRONT = 450;
    private static final float HALF = 24;          // half a cone
    public static final float LANE_SPEED = 9;      // lanes a second
    private static final float PICKUP = 4, CRASH = 10, SAFE = 1.3f;

    public static final class Thing {
        public final int kind, lane;
        public float x;
        public boolean hit;
        Thing(int kind, int lane, float x) { this.kind = kind; this.lane = lane; this.x = x; }
    }

    public int phase = READY;
    public final float size;       // the battery when full, 50-100
    public float battery, metres, time;
    public float lane = 1;         // where it is; between two while it changes
    public int to = 1, electrons, cones;
    public float hurt;             // seconds left in which it can't hit another cone (it blinks)
    public final List<Thing> things = new ArrayList<Thing>();
    private final Random random;
    private final float ahead;     // how far ahead things appear
    private float next;            // road left until the next row

    public Racer(float chargedKwh, float width, long seed) {
        size = size(chargedKwh);
        battery = size;
        ahead = width + 60;
        random = new Random(seed);
    }

    /** 50 with nothing charged, 2 more per kWh, 100 at most */
    public static float size(float kwh) {
        return Float.isNaN(kwh) || kwh < 0 ? 50 : Math.min(100, 50 + 2 * kwh);
    }

    public void start() { if (phase == READY) phase = RUN; }

    public void steer(int l) { if (phase == RUN) to = Math.max(0, Math.min(LANES - 1, l)); }

    public float speed() { return Math.min(1700, 700 + 8 * time); }

    /** time between rows: always long enough to cross the whole road */
    float gap() { return Math.max(0.62f, 1.15f - 0.004f * time); }

    /** dt in seconds; a long pause (another app in front) counts as one short step */
    public void step(float dt) {
        if (phase != RUN) return;
        dt = Math.max(0, Math.min(0.1f, dt));
        while (dt > 0 && phase == RUN) { float d = Math.min(dt, 0.016f); small(d); dt -= d; }
    }

    private void small(float dt) {
        time += dt;
        float road = speed() * dt;
        metres += road / 20;
        hurt = Math.max(0, hurt - dt);
        float m = LANE_SPEED * dt;
        lane = Math.abs(to - lane) <= m ? to : lane + (to > lane ? m : -m);
        for (int i = things.size() - 1; i >= 0; i--) {
            Thing t = things.get(i);
            t.x -= road;
            if (t.x < -60 || t.hit && t.kind == ELECTRON) { things.remove(i); continue; }
            if (t.hit || t.x + HALF < BACK || t.x - HALF > FRONT || Math.abs(t.lane - lane) > 0.55f) continue;
            if (t.kind == ELECTRON) {
                t.hit = true; electrons++;
                battery = Math.min(size, battery + PICKUP);
            } else if (hurt == 0) {
                t.hit = true; cones++; hurt = SAFE;
                battery -= CRASH;
            }
        }
        battery -= (2.5f + 0.045f * time) * dt;
        if (battery <= 0) { battery = 0; phase = OVER; return; }
        next -= road;
        if (next <= 0) { row(); next += speed() * gap(); }
    }

    /** a row of cones with at least one lane free, and mostly an electron or three in a free one */
    private void row() {
        int n = 1 + random.nextInt(time < 12 ? 1 : time < 35 ? 2 : 3);
        boolean[] cone = new boolean[LANES];
        for (int i = 0; i < n; i++) cone[random.nextInt(LANES)] = true;
        for (int l = 0; l < LANES; l++) if (cone[l]) things.add(new Thing(CONE, l, ahead));
        if (random.nextInt(10) < 7) {
            int l = random.nextInt(LANES);
            while (cone[l]) l = (l + 1) % LANES;
            int many = random.nextInt(5) == 0 ? 3 : 1;
            for (int i = 0; i < many; i++) things.add(new Thing(ELECTRON, l, ahead + i * 80));
        }
    }
}
