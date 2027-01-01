package com.nemesis.kilowatch.core;

import java.util.Calendar;
import java.util.TimeZone;

/** Checks both vehicle departure slots, including departures within the next hour. */
public final class DepartureSchedule {
    private DepartureSchedule() { }

    public static final long UNAVAILABLE = -2, NONE = -1;

    public static long next(ChargePlan car, long now, TimeZone zone) {
        long t = upcoming(car, now, zone);
        return t > now + 24 * 3600000L ? NONE : t;
    }

    /** Look through the same weekday next week for a temporary hold. */
    public static long upcoming(ChargePlan car, long now, TimeZone zone) {
        if (!car.hasDepartures()) return UNAVAILABLE;
        long best = NONE;
        Calendar c = Calendar.getInstance(zone);
        for (ChargePlan.Departure d : car.deps) {
            if (!d.on) continue;
            if (d.minutes < 0) return UNAVAILABLE;
            for (int offset = 0; offset <= 7; offset++) {
                c.setTimeInMillis(now);
                c.add(Calendar.DATE, offset);
                if (!d.days[Habits.day(c)]) continue;
                c.set(Calendar.HOUR_OF_DAY, d.minutes / 60);
                c.set(Calendar.MINUTE, d.minutes % 60);
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                long t = c.getTimeInMillis();
                if (t > now && (best == NONE || t < best)) best = t;
            }
        }
        return best;
    }

    // Start with a check two hours after the departure clock time. Never
    // install a repeating window which is already open today.
    public static long firstCheck(long now, long departure, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(JustInTime.ceil10(departure + JustInTime.AFTER_MS, zone));
        while (c.getTimeInMillis() > now) c.add(Calendar.DATE, -1);
        if (now - c.getTimeInMillis() < 600000L) return nextCheck(c.getTimeInMillis(), zone);
        c.add(Calendar.DATE, 1);
        return c.getTimeInMillis();
    }

    // End the next repeating window at the current check's start. The car
    // has already passed today's copy, even if the head unit woke late.
    public static long nextCheck(long check, TimeZone zone) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(check);
        c.add(Calendar.DATE, 1);
        c.add(Calendar.MINUTE, -10);
        return c.getTimeInMillis();
    }

    public static long finalCheck(long check, long departure, TimeZone zone) {
        while (departure - check > 24 * 3600000L) check = nextCheck(check, zone);
        return check;
    }

    public static int[] holdWindow(long check, TimeZone zone) {
        int start = JustInTime.minuteOfDay(check, zone);
        return new int[] {start, (start + 10) % 1440};
    }
}
