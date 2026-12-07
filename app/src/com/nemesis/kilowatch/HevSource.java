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
 * Reads the car's EV service on the head unit (com.hkmc.hev, read only).
 *
 * Everything is looked up by name on the unit itself, so a firmware that numbers things
 * differently can't make it read the wrong value: the service name from
 * com.hkmc.Service.HEV_SERVICE, the signal numbers from HEVManager$HEVFlag, and only
 * getHEVStatus(int) plus the get* group getters in Signals.GROUPS are ever called.
 * The service needs no permission for these reads.
 */
final class HevSource implements CarSource {
    private static final Set<String> GROUPS = new HashSet<String>(Arrays.asList(Signals.GROUPS));

    private Object svc;
    private Method status;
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
            Class<?> itf = Class.forName("com.hkmc.hev.IHEVService");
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

    static String root(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
    }
}
