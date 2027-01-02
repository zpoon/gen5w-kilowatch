package com.nemesis.kilowatch.core;

/**
 * Which car this is, by the head unit's product ("SG2EV.USA. ..."), only where that changes what its readings mean.
 * The Niro EV came with an owner's log (2027-01-01): the same services as an Ioniq 5's, but older data (HEV_CANDB_GEN 0), so its
 * battery size, range, charging power and motors aren't where an E-GMP car has them. Names from the firmware catalogue:
 * DE20EV, DE_E_20 and DE_E_22 are 2020 to 2022, SG2EV, SG2_E and SG225EV from 2023 on. Hybrids aren't electric cars: not in here.
 */
public final class CarKind {
    private CarKind() { }

    /** the head unit's product, set once at the start; "": not known */
    public static volatile String product = "";

    private static boolean is(String p, String... names) {
        String car = p.indexOf('.') < 0 ? p : p.substring(0, p.indexOf('.'));
        for (String n : names) if (car.equals(n)) return true;
        return false;
    }

    public static boolean ioniq5(String p) { return p.startsWith("NEEV") || p.startsWith("NE_E"); }   // the second names: Europe
    public static boolean ev6(String p) { return p.startsWith("CVEV") || p.startsWith("CV_E"); }
    public static boolean ioniq6(String p) { return p.startsWith("CEEV") || p.startsWith("CE_E"); }
    public static boolean egmp(String p) { return ioniq5(p) || ev6(p) || ioniq6(p); }

    public static boolean niro2(String p) { return is(p, "SG2EV", "SG2_E", "SG225EV", "SG2_E_25"); }
    public static boolean niro1(String p) { return is(p, "DE20EV", "DE_E_20", "DE_E_22", "DEEV21"); }
    public static boolean niro(String p) { return niro1(p) || niro2(p); }

    /** the car's readings are where older cars have them; gen: HEV_CANDB_GEN. Never for an E-GMP car, whose generation can come in after the first readings */
    public static boolean older(int gen) { return gen >= 0 && gen < 2 && !product.isEmpty() && !egmp(product); }

    /** kWh when new, for a car that doesn't say; NaN: not known. The makers' figures. A 39 kWh Niro of 2020 to 2022 (not sold in the US) needs the owner's own */
    public static float newKwh() { return niro2(product) ? 64.8f : niro1(product) ? 64f : Float.NaN; }
}
