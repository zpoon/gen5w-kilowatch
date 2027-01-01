package com.nemesis.kilowatch.core;

/**
 * When a message that can wait may be shown: the car on, and nothing done with the gear for a minute. Setting off and backing out
 * take less, and then the screen belongs to the camera and the driver (HMG-API's review of 0.2.3).
 */
public final class Calm {
    static final long QUIET = 60000;
    private Integer gear;
    private long since = -1;

    /** every reading; park: 1 in Park, 0 not, null not read; now: ms that only ever go up */
    public boolean step(boolean on, Integer park, long now) {
        if (!on) { since = -1; return false; }
        if (since < 0 || (park == null ? gear != null : !park.equals(gear))) { gear = park; since = now; }
        return now - since >= QUIET;
    }
}
