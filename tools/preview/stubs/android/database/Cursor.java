package android.database;
public interface Cursor {
    boolean moveToFirst();
    boolean moveToNext();
    String getString(int i);
    int getInt(int i);
    void close();
    int getColumnIndex(String n);
    void setNotificationUri(android.content.ContentResolver r, android.net.Uri u);
}
