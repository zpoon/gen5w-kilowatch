package com.nemesis.kilowatch;

import android.content.Context;
import android.os.IBinder;

import com.nemesis.kilowatch.core.ChargeSwitch;

/**
 * Sends core/ChargeSwitch's requests to the telematics CAN service (tm_hscan_service, the one ChargeInfo reads),
 * by name through the car's own library. Only from CarWriter, which has checked that changes are allowed.
 */
final class ChargeNow {
    private ChargeNow() {}

    static void send(Context c, int[] q) throws Exception {
        if (!ChargeSwitch.ok(q[0], q[1], q[2])) throw new SecurityException("not a request Kilowatch sends");
        CarWriter.log(c, "requestImmediatelyCharging(" + q[0] + ", " + q[1] + ", " + q[2] + ")");
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "tm_hscan_service");
        if (b == null) throw new IllegalStateException("the telematics service isn't running");
        String itf = "com.hkmc.telematics.hscan.tm_interface.ITM_HSCANService";
        Object svc = Class.forName(itf + "$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
        Class.forName(itf).getMethod("requestImmediatelyCharging", int.class, int.class, int.class).invoke(svc, q[0], q[1], q[2]);
    }
}
