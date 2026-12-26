package android.database;
import java.util.*;
public class MatrixCursor implements Cursor {
    private final List<Object[]> rows = new ArrayList<Object[]>();
    private int at = -1;
    public MatrixCursor(String[] names, int n) { }
    public MatrixCursor(String[] names) { }
    public void addRow(Object[] r) { rows.add(r); }
    public boolean moveToFirst() { at = 0; return !rows.isEmpty(); }
    public boolean moveToNext() { return ++at < rows.size(); }
    public String getString(int i) { return String.valueOf(rows.get(at)[i]); }
    public int getInt(int i) { return ((Number) rows.get(at)[i]).intValue(); }
    public void close() { }
    public int getColumnIndex(String n) { return -1; }
    public void setNotificationUri(android.content.ContentResolver r, android.net.Uri u) { }
}
