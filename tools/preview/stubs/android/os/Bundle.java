package android.os;
public class Bundle implements Parcelable {
    public final java.util.Map<String, Object> m = new java.util.HashMap<String, Object>();
    public void putString(String k, String v) { m.put(k, v); }
    public void putInt(String k, int v) { m.put(k, v); }
    public void putBoolean(String k, boolean v) { m.put(k, v); }
    public void putIntArray(String k, int[] v) { m.put(k, v); }
    public void putStringArray(String k, String[] v) { m.put(k, v); }
    public void putBooleanArray(String k, boolean[] v) { m.put(k, v); }
    public void putParcelable(String k, Parcelable v) { m.put(k, v); }
    public void putParcelableArrayList(String k, java.util.ArrayList<? extends Parcelable> v) { m.put(k, v); }
    public void putAll(Bundle b) { m.putAll(b.m); }
    public String getString(String k) { return (String) m.get(k); }
    public int getInt(String k) { return m.containsKey(k) ? (Integer) m.get(k) : 0; }
    public boolean getBoolean(String k) { return m.containsKey(k) && (Boolean) m.get(k); }
}
