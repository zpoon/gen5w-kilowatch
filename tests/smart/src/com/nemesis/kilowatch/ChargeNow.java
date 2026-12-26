package com.nemesis.kilowatch;

import android.content.Context;
import com.nemesis.kilowatch.core.ChargeSwitch;

/** the stand-in car's side of a stop and a start: it obeys, takes no notice, or goes on once the request is gone */
final class ChargeNow {
    static final int OBEYS = 0, DEAF = 1, GOES_ON = 2, GONE = 3;
    static int car = OBEYS;
    static boolean cancel;   // the request is standing

    static void send(Context c, int[] q) throws Exception {
        if (!ChargeSwitch.ok(q[0], q[1], q[2])) throw new SecurityException("not a request Kilowatch sends");
        synchronized (HevSource.f) {
            HevSource.sent.add("charge " + q[0] + "," + q[1] + "," + q[2]);
            if (car == GONE) throw new IllegalStateException("the telematics service isn't running");
            cancel = q[0] == 1 && q[1] == 1;
            if (car == DEAF) return;
            if (cancel) on(false); else if (q[1] == 0 || car == GOES_ON) on(true);
        }
    }

    static void on(boolean charging) { HevSource.f.put("CHG_STS", charging ? 1 : 0); HevSource.f.put("OBC_ACPWRDIS", charging ? 66 : 0); }
}
