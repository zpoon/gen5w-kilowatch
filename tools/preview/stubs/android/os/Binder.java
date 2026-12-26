package android.os;
public class Binder implements IBinder {
    public static int caller = Process.myUid();   // a test's
    public static int getCallingUid() { return caller; }
    public static long clearCallingIdentity() { return 0; }
    public static void restoreCallingIdentity(long t) { }
    public static final int INTERFACE_TRANSACTION = 0x5f4e5446;
    public void attachInterface(Object owner, String descriptor) { }
    public void linkToDeath(IBinder.DeathRecipient r, int flags) { }
    public final boolean transact(int code, Parcel data, Parcel reply, int flags) throws RemoteException { return onTransact(code, data, reply, flags); }
    public boolean isBinderAlive() { return true; }
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException { return false; }
}
