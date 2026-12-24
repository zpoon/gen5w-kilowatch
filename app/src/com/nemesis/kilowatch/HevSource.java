package com.nemesis.kilowatch;

import com.nemesis.kilowatch.core.CarSource;
import com.nemesis.kilowatch.core.Signals;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The car's EV service on the head unit (com.hkmc.hev).
 *
 * Everything is looked up by name on the unit itself, so a firmware that numbers things
 * differently can't make it read the wrong value: the service name from
 * com.hkmc.Service.HEV_SERVICE, the signal numbers from HEVManager$HEVFlag, and only
 * getHEVStatus(int) plus the get* group getters in Signals.GROUPS are ever called.
 * The service needs no permission for these reads. The only calls that change anything are
 * the reviewed setters in Signals.SETTERS, made through set() by CarWriter.
 */
final class HevSource implements CarSource {
    private static final Set<String> GROUPS = new HashSet<String>(Arrays.asList(Signals.GROUPS));

    private Object svc;
    private Method status;
    private Class<?> itf;
    private final Map<String, Integer> numbers = new HashMap<String, Integer>();
    private final Map<String, Method> getters = new HashMap<String, Method>();
    String error;

    /** true once the EV service answers; safe to call again until it does */
    boolean connect() {
        if (svc != null) return true;
        try {
            String name = (String) Class.forName("com.hkmc.Service").getField("HEV_SERVICE").get(null);
            Object binder = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
            if (binder == null) { error = "EV service not running"; return false; }
            Object s = Class.forName("com.hkmc.hev.IHEVService$Stub")
                .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
            itf = Class.forName("com.hkmc.hev.IHEVService");
            status = itf.getMethod("getHEVStatus", int.class);
            for (Field f : Class.forName("com.hkmc.hev.HEVManager$HEVFlag").getFields()) {
                if (Modifier.isStatic(f.getModifiers()) && f.getType() == int.class && !Signals.forbidden(f.getName())) {
                    numbers.put(f.getName(), f.getInt(null));
                }
            }
            for (String g : GROUPS) {
                if (!g.startsWith("get")) continue;
                try { getters.put(g, itf.getMethod(g)); } catch (NoSuchMethodException ignored) { }
            }
            svc = s;
            error = null;
            return true;
        } catch (Throwable t) {
            error = "no EV service: " + root(t);
            return false;
        }
    }

    @Override
    public Integer flag(String name) {
        if (svc == null || Signals.forbidden(name)) return null;
        try {   // the other services' readings: one failing must not take the battery level with it
        if (name.equals(BatteryInfo.IND) || name.equals(BatteryInfo.TEMP) || name.equals(BatteryInfo.CLU_IND)
                || name.equals(BatteryInfo.TEMP_UNIT) || name.equals(BatteryInfo.REGION_US) || name.equals(BatteryInfo.OUTSIDE)) {
            return BatteryInfo.value(name);   // not the EV service's: read-only, see BatteryInfo
        }
        if (ChargePort.isOurs(name)) return ChargePort.value(name);   // gear and charge port door, see ChargePort
        if (ChargeInfo.isOurs(name)) return ChargeInfo.value(name);   // charger power, derating: see ChargeInfo
        } catch (RuntimeException e) { return null; }
        if (name.equals("HEV_CANDB_GEN")) {   // the car's data generation: which readings its power screen uses
            try { return (Integer) itf.getMethod("getCanDBGenerationInfo").invoke(svc); } catch (Throwable t) { return null; }
        }
        Integer n = numbers.get(name);
        if (n == null) return null;
        try {
            return (Integer) status.invoke(svc, n);
        } catch (Throwable t) {
            error = root(t);
            svc = null;   // the service died: connect again next time
            return null;
        }
    }

    @Override
    public int[] group(String getter) {
        Method m = getters.get(getter);
        if (svc == null || m == null) return null;
        try {
            Object r = m.invoke(svc);
            return r instanceof int[] ? (int[]) r : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** one of the reviewed setters (Signals.SETTERS), for CarWriter only */
    void set(String name, Class<?>[] types, Object[] args) throws Exception {
        if (!Arrays.asList(Signals.SETTERS).contains(name)) throw new SecurityException(name);
        if (svc == null) throw new IllegalStateException("EV service not connected");
        itf.getMethod(name, types).invoke(svc, args);
    }

    static String root(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
    }
}
