package com.nemesis.kilowatch;

import android.os.Parcel;

/**
 * How our listeners answer the car's services, for the calls they ignore too.
 *
 * Some calls have an `out` array (the body control service's onDigitalKeyDataChanged and
 * onModemInfoChanged, in IBCMListener): the service sends only the array's length, as the call's
 * last int, and reads an array of that length back. With none in the reply the car's own proxy
 * throws "bad array lengths" inside the service; it catches only RemoteException there, on its
 * handler thread, so Android's system process goes down and the head unit restarts (an owner's
 * report, 2026-12-24: a few minutes into a drive, once each start; HMG-API had fixed the same in
 * its own listener). So every answer carries an array of that length. The other calls return
 * nothing and never read past the exception code, so it doesn't reach them.
 */
final class CarReply {
    private CarReply() {}

    /** longer than any array the car asks for: a larger last int is some other value */
    static final int MAX = 64 * 1024;

    static void answer(Parcel data, Parcel reply) {
        if (reply == null) return;   // a one-way call
        reply.writeNoException();
        int end = data.dataSize();
        if (end < 4) return;
        data.setDataPosition(end - 4);
        int n = data.readInt();
        if (n >= 0 && n <= MAX) reply.writeByteArray(new byte[n]);
    }
}
