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

    private static volatile Integer temp, cluInd;
    private static volatile long tempTime, lastAsk;
    private static volatile boolean asking;
    static volatile String error;

    private static Object bcm;
    private static Method bcmInd;

    /** for HevSource.flag: one of the names above, or null if not known (or too old) */
    static Integer value(String name) {
        if (IND.equals(name)) return indicator();
        boolean fresh = System.currentTimeMillis() - tempTime < 90000;
        if (TEMP.equals(name)) return fresh ? temp : null;
        if (CLU_IND.equals(name)) return fresh ? cluInd : null;
        return null;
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
