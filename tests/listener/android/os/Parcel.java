package android.os;
import java.util.ArrayList;
/** just enough of Android 4.4's Parcel for CarReply: ints and byte arrays, 4 bytes a slot */
public class Parcel {
    final ArrayList<Integer> d = new ArrayList<Integer>();
    int pos;
    public int dataSize() { return d.size() * 4; }
    public void setDataPosition(int p) { pos = p / 4; }
    public void writeInt(int v) { d.add(v); }
    public int readInt() { return pos < d.size() ? d.get(pos++) : 0; }   // past the end: 0, as on Android
    public void writeNoException() { writeInt(0); }
    public void readException() { if (readInt() != 0) throw new RuntimeException("exception in the reply"); }
    public void writeByteArray(byte[] b) { writeInt(b.length); for (int i = 0; i < (b.length + 3) / 4; i++) writeInt(0); }
    public void readByteArray(byte[] b) { if (readInt() != b.length) throw new RuntimeException("bad array lengths"); }
}
