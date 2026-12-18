package android.os;
public class Binder implements IBinder {
    public static final int INTERFACE_TRANSACTION = 0x5f4e5446;
    public void attachInterface(Object owner, String descriptor) { }
    public void linkToDeath(IBinder.DeathRecipient r, int flags) { }
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException { return false; }
}
