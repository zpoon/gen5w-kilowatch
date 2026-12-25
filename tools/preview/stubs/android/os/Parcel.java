package android.os;
public final class Parcel {
    public static Parcel obtain() { return new Parcel(); }
    public void recycle() { }
    public int readInt() { return 0; }
    public double readDouble() { return 0; }
    public float readFloat() { return 0; }
    public void readException() { }
    public void writeInterfaceToken(String d) { }
    public void enforceInterface(String d) { }
    public int[] createIntArray() { return null; }
    public void writeNoException() { }
    public void writeByteArray(byte[] b) { }
    public int dataSize() { return 0; }
    public void setDataPosition(int p) { }
}
