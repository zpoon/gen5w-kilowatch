package com.nemesis.kilowatch;

import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Charging readings the EV service doesn't have, read only (notes/dc-charging.md):
 *
 * - The telematics CAN service (tm_hscan_service, com.hkmc.telematics.hscan.tm_interface.
 *   ITM_HSCANService, from the car's com.hkmc.ext.hcan library; Battery Watchdog reads the
 *   battery's health from it). The car's own telematics app (HKMC_TAppService) builds the live
 *   charging power it sends to the phone app (Vehicle.Green.Electric.SmartGrid.RealTimePower)
 *   from these: getOBC_AcPwrDis() while AC charging, else getCCM_EvseMainsPwr(), or
 *   getVCMS_EvsePwrDis() when that is 0. So during a DC charge they should hold the charger's
 *   power. All three are doubles, already scaled by the service (unit TO CHECK: the AC one
 *   against the EV service's OBC_ACPWRDIS while AC charging at home). getXEV_BatPwrSum_Kwh()
 *   (float) and getVCMS_ChgAlarm_Stat/Subcode() (bytes) too,
 *   and the main battery's health, getXEV_Bms_GDS_SOH() (int, %; 0 on cars that don't send it,
 *   as Battery Watchdog found on a 2022 EV6), for PackSize.
 * - The body control service's getVCMS_ChgPwrDerating() and getCHRG_ChgPwrDiffFlag() (ints,
 *   from its cache). The telematics app treats derating going from 0 to 1 or 2 as an
 *   "abnormal charge delay": the car is holding the charging power back.
 *
 * The service's transaction numbers and interface name are read from the library's own Stub
 * class by name (never guessed: the service has setters too), and only getters are called.
 * Kept in the raw signals as whole numbers: powers in hundredths of a kW as the service gives
 * them (x100), energy in tenths. Read at most every 2 s, all at once.
 */
final class ChargeInfo {
    private ChargeInfo() { }

    static final String EVSE = "HS_VCMS_EVSEPWRDIS", MAINS = "HS_CCM_EVSEMAINSPWR", AC = "HS_OBC_ACPWRDIS",
        BATSUM = "HS_XEV_BATPWRSUM_KWH", ALARM = "HS_VCMS_CHGALARM_STAT", ALARM_SUB = "HS_VCMS_CHGALARM_SUBCODE", SOH = "HS_BMS_SOH",
        DERATING = "BCM_VCMS_CHGPWRDERATING", DIFF = "BCM_CHRG_CHGPWRDIFFFLAG";
    static final String[] NAMES = { EVSE, MAINS, AC, BATSUM, ALARM, ALARM_SUB, SOH, DERATING, DIFF };

    /** the service getter behind each name (EVSE..SOH), and how its answer is kept */
    private static final String[] GETTERS = { "getVCMS_EvsePwrDis", "getCCM_EvseMainsPwr", "getOBC_AcPwrDis",
        "getXEV_BatPwrSum_Kwh", "getVCMS_ChgAlarm_Stat", "getVCMS_ChgAlarm_Subcode", "getXEV_Bms_GDS_SOH" };
    private static final int[] SCALE = { 100, 100, 100, 10, 1, 1, 1 };

    static volatile String error;          // why a reading isn't there (Diagnostics)
    private static final Integer[] vals = new Integer[NAMES.length];
    private static long readAt;

    private static String desc;
    private static int[] codes;
    private static char[] kinds;           // D double, F float, B byte, I int
    private static IBinder hscan;
    private static Object bcm;

    static boolean isOurs(String name) {
        for (String n : NAMES) if (n.equals(name)) return true;
        return false;
    }

    static synchronized Integer value(String name) {
        long now = System.currentTimeMillis();
        if (now - readAt > 2000) { readAt = now; readAll(); }
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return vals[i];
        return null;
    }

    private static void readAll() {
        String err = null;
        try {
            hscanAll();
        } catch (Throwable t) {
            for (int i = 0; i < GETTERS.length; i++) vals[i] = null;
            hscan = null;
            err = "telematics CAN service: " + HevSource.root(t);
        }
        try {
            bcmAll();
        } catch (Throwable t) {
            vals[7] = vals[8] = null;
            bcm = null;
            err = (err == null ? "" : err + "; ") + "body control service: " + HevSource.root(t);
        }
        error = err;
    }

    private static void hscanAll() throws Exception {
        if (codes == null) resolve();
        if (hscan == null || !hscan.isBinderAlive()) {
            hscan = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "tm_hscan_service");
            if (hscan == null) throw new IllegalStateException("not running");
        }
        for (int i = 0; i < GETTERS.length; i++) {
            if (kinds[i] == 0) continue;
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(desc);
                hscan.transact(codes[i], data, reply, 0);
                reply.readException();
                double v;
                switch (kinds[i]) {
                    case 'D': v = reply.readDouble(); break;
                    case 'F': v = reply.readFloat(); break;
                    default: v = reply.readInt(); break;   // bytes and ints come as an int
                }
                vals[i] = Double.isNaN(v) || Math.abs(v * SCALE[i]) > 2e9 ? null : (int) Math.round(v * SCALE[i]);
            } finally {
                data.recycle();
                reply.recycle();
            }
        }
    }

    /** interface name, transaction numbers and answer types, from the car's own library, by name */
    private static void resolve() throws Exception {
        Class<?> stub = Class.forName("com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService$Stub");
        Class<?> itf = Class.forName("com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService");
        String d = (String) field(stub, "DESCRIPTOR");
        int[] c = new int[GETTERS.length];
        char[] k = new char[GETTERS.length];
        for (int i = 0; i < GETTERS.length; i++) {
            Method m;
            try {
                m = itf.getMethod(GETTERS[i]);   // a getter: no arguments
            } catch (NoSuchMethodException e) {
                if (!NAMES[i].equals(SOH)) throw e;
                continue;   // the battery health is an extra: the rest works without it (kind 0)
            }
            Class<?> r = m.getReturnType();
            k[i] = r == double.class ? 'D' : r == float.class ? 'F' : r == byte.class ? 'B' : r == int.class ? 'I' : '?';
            if (k[i] == '?') throw new IllegalStateException(GETTERS[i] + " returns " + r);
            c[i] = (Integer) field(stub, "TRANSACTION_" + GETTERS[i]);
        }
        desc = d; kinds = k; codes = c;
    }

    private static void bcmAll() throws Exception {
        if (bcm == null) {
            String name = (String) Class.forName("com.hkmc.Service").getField("BCM_SERVICE").get(null);
            Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
            if (b == null) throw new IllegalStateException("not running");
            bcm = Class.forName("com.hkmc.bcm.IBCMService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
        }
        Class<?> itf = Class.forName("com.hkmc.bcm.IBCMService");
        vals[7] = (Integer) itf.getMethod("getVCMS_ChgPwrDerating").invoke(bcm);
        vals[8] = (Integer) itf.getMethod("getCHRG_ChgPwrDiffFlag").invoke(bcm);
    }

    private static Object field(Class<?> c, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }
}
