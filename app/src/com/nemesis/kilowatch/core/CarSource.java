package com.nemesis.kilowatch.core;

/**
 * Where readings come from: the car's EV service on the head unit ({@code HevSource}),
 * or a fake car in the tests. Read only: nothing here can send anything to the car.
 */
public interface CarSource {
    /** the raw value of an EV signal by its name in HEVManager$HEVFlag, or null if unknown */
    Integer flag(String name);

    /** a read-only group getter on IHEVService (an allowlisted get* name), or null */
    int[] group(String getter);
}
