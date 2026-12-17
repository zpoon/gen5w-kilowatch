package com.nemesis.kilowatch;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Battery conditioning status and battery temperature: read only, from two stock services
 * other than the EV service (notes/vehicle-commands.md, "Conditioning status").
 *
 * - The body control service's getBattCondIndSta() (com.hkmc.bcm.IBCMService): the car's
 *   conditioning indicator, 0 off, 1 active. Read with every sample.
 * - The cluster service's battery info (com.hkmc.cluster.IClusterService): we register a
 *   listener, ask with requestBatteryInfoReq() (the request the car's navigation app sends,
 *   message 0x61 to the MICOM) and take the one reply, then remove the listener. Index 1 of
 *   the reply is the lowest battery cell temperature in whole degrees C (XEV_MIN_BATT_TEMP,
 *   a signed byte), index 5 the conditioning indicator as the cluster sees it
 *   (VCU_BATT_COND_IND_STA). Asked every 10 s while the screen is open, every 60 s while
 *   charging, otherwise not at all.
 *
 * Everything is looked up by name on the unit (service names from com.hkmc.Service, the
 * callback's transaction number from INavigationClusterListener$Stub), as in HevSource.
 * Nothing here can change anything in the car.
 */
final class BatteryInfo {
    private BatteryInfo() {}

    /** the names these values have in the raw signal list (Signals.EXTRAS) */
    static final String IND = "BCM_BATTCONDINDSTA", TEMP = "XEV_MIN_BATT_TEMP", CLU_IND = "VCU_BATT_COND_IND_STA";
    static final String TEMP_UNIT = "DATC_TEMP_UNIT", REGION_US = "HU_REGION_US";
    static final String OUTSIDE = "DATC_OUTSIDE_TEMP";   // tenths of a °C

    private static volatile Integer temp, cluInd;
    private static volatile long tempTime, lastAsk;
    private static volatile boolean asking;
    static volatile String error;

    private static Object bcm;
    private static Method bcmInd;

    /** for HevSource.flag: one of the names above, or null if not known (or too old) */
    static Integer value(String name) {
        if (IND.equals(name)) return indicator();
        if (TEMP_UNIT.equals(name)) return tempUnit();
        if (REGION_US.equals(name)) return regionUs();
        if (OUTSIDE.equals(name)) return outside();
        boolean fresh = System.currentTimeMillis() - tempTime < 90000;
        if (TEMP.equals(name)) return fresh ? temp : null;
        if (CLU_IND.equals(name)) return fresh ? cluInd : null;
        return null;
    }

    private static Object datc;
    private static Method datcUnit, datcCelsius;
    private static volatile Integer unit;
    private static volatile long unitTime;

    /**
     * The temperature unit the car shows: 1 °C, 2 °F, null if not known. From the climate
     * service (com.hkmc.datc.IDATCService): getTemperatureUnit(), checked with its own
     * isUnitCelsius(unit). Only 1 and 2 are taken (some older models use 0/1, so 0 isn't
     * trusted; Battery Watchdog's notes). Asked again at most once a minute.
     */
    private static synchronized Integer tempUnit() {
        long now = System.currentTimeMillis();
        if (now - unitTime < 60000) return unit;
        unitTime = now;
        try {
            if (datc == null) {
                String name = (String) Class.forName("com.hkmc.Service").getField("DATC_SERVICE").get(null);
                Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
                if (b == null) return unit = null;
                datc = Class.forName("com.hkmc.datc.IDATCService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
                Class<?> itf = Class.forName("com.hkmc.datc.IDATCService");
                datcUnit = itf.getMethod("getTemperatureUnit");
                datcCelsius = itf.getMethod("isUnitCelsius", int.class);
            }
            int u = (Integer) datcUnit.invoke(datc);
            if (u != 1 && u != 2) return unit = null;
            return unit = ((Boolean) datcCelsius.invoke(datc, u)) ? 1 : 2;
        } catch (Throwable t) {
            error = "temperature unit: " + HevSource.root(t);
            datc = null;
            return unit = null;
        }
    }

    private static Integer region;

    /** 1 on a US head unit (ro.build.product has .USA.), 0 elsewhere, null if not readable */
    private static synchronized Integer regionUs() {
        if (region != null) return region;
        try {
            String p = (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "ro.build.product");
            if (p == null || p.isEmpty()) return null;
            return region = p.toUpperCase(java.util.Locale.US).contains(".USA.") ? 1 : 0;
        } catch (Throwable t) {
            return null;
        }
    }

    private static volatile Float outC;
    private static volatile long outTime, outTried;
    private static volatile boolean outListening;
    private static Object outToken;

    /**
     * The outside temperature, tenths of a °C, null if none in the last 30 min. The climate
     * service sends its whole status (DatcStatus) to registered listeners on each change;
     * this keeps one listener registered (read-only: registerDATCListener) and takes
     * getAmbientTempC, or getAmbientTempF when the C value is out of range (the car fills the
     * unit it shows; the other reads as "not available"). Registration is retried every 10 min.
     */
    private static Integer outside() {
        long now = System.currentTimeMillis();
        if (!outListening && now - outTried > 600000) {
            outTried = now;
            new Thread(new Runnable() { public void run() { listenOutside(); } }, "kilowatch-outside").start();
        }
        Float c = outC;
        return c == null || now - outTime > 1800000 ? null : Math.round(c * 10);
    }

    private static void listenOutside() {
        try {
            String name = (String) Class.forName("com.hkmc.Service").getField("DATC_SERVICE").get(null);
            Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
            if (b == null) { error = "climate service not running"; return; }
            Object svc = Class.forName("com.hkmc.datc.IDATCService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            Class<?> lItf = Class.forName("com.hkmc.datc.IDATCListener");
            Class<?> lStub = Class.forName("com.hkmc.datc.IDATCListener$Stub");
            String desc = (String) field(lStub, "DESCRIPTOR");
            int code = (Integer) field(lStub, "TRANSACTION_onDatcStatus");
            Object proxy = lStub.getMethod("asInterface", IBinder.class).invoke(null, new StatusListener(desc, code));
            outToken = new Binder();
            Class.forName("com.hkmc.datc.IDATCService").getMethod("registerDATCListener", lItf, IBinder.class)
                .invoke(svc, proxy, outToken);
            outListening = true;
            ((IBinder) b).linkToDeath(new IBinder.DeathRecipient() {
                public void binderDied() { outListening = false; }
            }, 0);
        } catch (Throwable t) {
            error = "outside temperature: " + HevSource.root(t);
        }
    }

    /** whole climate status from the parcel, by the framework's own CREATOR; keeps the outside temperature */
    static void takeStatus(Parcel data) throws Exception {
        if (data.readInt() == 0) return;
        Class<?> ds = Class.forName("com.hkmc.datc.DatcStatus");
        Object creator = ds.getField("CREATOR").get(null);
        Object st = creator.getClass().getMethod("createFromParcel", Parcel.class).invoke(creator, data);
        float c = (Float) ds.getMethod("getAmbientTempC").invoke(st);
        float f = (Float) ds.getMethod("getAmbientTempF").invoke(st);
        Float v = c >= -45 && c <= 55 ? c : f >= -49 && f <= 131 ? (f - 32) / 1.8f : null;
        if (v != null) { outC = v; outTime = System.currentTimeMillis(); }
    }

    /** a bare listener for the climate status; ignores every other call */
    private static final class StatusListener extends Binder {
        private final String desc;
        private final int code;

        StatusListener(String desc, int code) {
            this.desc = desc;
            this.code = code;
            attachInterface(null, desc);
        }

        @Override
        protected boolean onTransact(int c, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (c == INTERFACE_TRANSACTION) return super.onTransact(c, data, reply, flags);
            if (c == code) {
                try { data.enforceInterface(desc); takeStatus(data); } catch (Throwable t) { error = "outside temperature: " + HevSource.root(t); }
            }
            if (reply != null) reply.writeNoException();
            return true;
        }
    }

    private static synchronized Integer indicator() {
        try {
            if (bcm == null) {
                String name = (String) Class.forName("com.hkmc.Service").getField("BCM_SERVICE").get(null);
                Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
                if (b == null) return null;
                bcm = Class.forName("com.hkmc.bcm.IBCMService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
                bcmInd = Class.forName("com.hkmc.bcm.IBCMService").getMethod("getBattCondIndSta");
            }
            return (Integer) bcmInd.invoke(bcm);
        } catch (Throwable t) {
            error = "indicator: " + HevSource.root(t);
            bcm = null;
            return null;
        }
    }

    /** asks the cluster for battery info on a worker thread if it's time; never blocks */
    static void maybeAsk(boolean screenOpen, boolean charging) {
        long every = screenOpen ? 10000 : charging ? 60000 : -1;
        long now = System.currentTimeMillis();
        if (every < 0 || asking || now - lastAsk < every) return;
        asking = true;
        lastAsk = now;
        new Thread(new Runnable() {
            public void run() {
                try { ask(); } finally { asking = false; }
            }
        }, "kilowatch-battinfo").start();
    }

    private static void ask() {
        Object svc = null, proxy = null;
        Method remove = null;
        try {
            String name = (String) Class.forName("com.hkmc.Service").getField("CLUSTER_SERVICE").get(null);
            Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
            if (b == null) { error = "cluster service not running"; return; }
            Class<?> itf = Class.forName("com.hkmc.cluster.IClusterService");
            svc = Class.forName("com.hkmc.cluster.IClusterService$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            Class<?> lItf = Class.forName("com.hkmc.cluster.INavigationClusterListener");
            Class<?> lStub = Class.forName("com.hkmc.cluster.INavigationClusterListener$Stub");
            String desc = (String) field(lStub, "DESCRIPTOR");
            int code = (Integer) field(lStub, "TRANSACTION_onHandleBatteryInfoResp");
            Listener l = new Listener(desc, code);
            proxy = lStub.getMethod("asInterface", IBinder.class).invoke(null, l);
            remove = itf.getMethod("removeNavigationClusterListener", lItf);
            itf.getMethod("addNavigationClusterListener", lItf).invoke(svc, proxy);
            itf.getMethod("requestBatteryInfoReq").invoke(svc);
            int[] a = l.await(2000);
            if (a == null) { error = "no battery info reply"; return; }
            take(a);
            error = null;
        } catch (Throwable t) {
            error = "battery info: " + HevSource.root(t);
        } finally {
            if (remove != null) {
                try { remove.invoke(svc, proxy); } catch (Throwable ignored) { }
            }
        }
    }

    /** the reply: 8 values; a temperature outside -40..60 C is taken as no reading */
    static void take(int[] a) {
        if (a == null || a.length < 8) return;
        temp = a[1] >= -40 && a[1] <= 60 ? a[1] : null;
        cluInd = a[5];
        tempTime = System.currentTimeMillis();
    }

    private static Object field(Class<?> c, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    /** a bare listener: answers the battery info callback, ignores every other one */
    private static final class Listener extends Binder {
        private final String desc;
        private final int code;
        private int[] got;

        Listener(String desc, int code) {
            this.desc = desc;
            this.code = code;
            attachInterface(null, desc);   // so asInterface() wraps us in the stock proxy
        }

        @Override
        protected boolean onTransact(int c, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (c == INTERFACE_TRANSACTION) return super.onTransact(c, data, reply, flags);
            if (c == code) {
                data.enforceInterface(desc);
                int[] a = data.createIntArray();
                synchronized (this) { got = a; notifyAll(); }
            }
            if (reply != null) reply.writeNoException();
            return true;
        }

        synchronized int[] await(long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (got == null) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                wait(left);
            }
            return got;
        }
    }
}
