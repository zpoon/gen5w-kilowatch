package com.nemesis.kilowatch;
import android.os.Parcel;
/** the car's side of a listener call, as IBCMListener$Stub$Proxy does it */
public class ListenerTest {
    static int fails;
    static void check(boolean ok, String what) { System.out.println((ok ? "ok    " : "FAIL  ") + what); if (!ok) fails++; }
    /** onDigitalKeyDataChanged / onModemInfoChanged: sends the length, reads that array back */
    static boolean outArray(int n, boolean fixed) {
        Parcel data = new Parcel(), reply = new Parcel();
        data.writeInt(77); data.writeInt(n);   // the interface token, then the length
        if (fixed) CarReply.answer(data, reply); else reply.writeNoException();
        reply.setDataPosition(0);
        try { reply.readException(); reply.readByteArray(new byte[n]); return true; } catch (RuntimeException e) { return false; }
    }
    static boolean plain(int... args) {
        Parcel data = new Parcel(), reply = new Parcel();
        data.writeInt(77);
        for (int a : args) data.writeInt(a);
        CarReply.answer(data, reply);
        reply.setDataPosition(0);
        try { reply.readException(); return true; } catch (RuntimeException e) { return false; }
    }
    public static void main(String[] a) {
        check(!outArray(1, false), "the old answer fails the car's Digital Key call (the restart)");
        check(outArray(1, true) && outArray(0, true) && outArray(8, true) && outArray(300, true), "the new one gives it its array");
        check(plain() && plain(1, 2, 3) && plain(-1) && plain(Integer.MAX_VALUE) && plain(Integer.MIN_VALUE) && plain(65536), "calls without one are answered as before");
        CarReply.answer(new Parcel(), null);
        CarReply.answer(new Parcel(), new Parcel());
        check(true, "one-way and empty calls");
        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
