package android.content;
public class ContentResolver {
    /** a test's answers to query() */
    public interface Answers { android.database.Cursor query(android.net.Uri u); }
    public static Answers answers;
    public android.database.Cursor query(android.net.Uri u, String[] p, String s, String[] a, String o) { return answers == null ? null : answers.query(u); }
    public java.io.InputStream openInputStream(android.net.Uri u) { return null; }
    public static final java.util.List<String> told = new java.util.ArrayList<String>();
    public void notifyChange(android.net.Uri u, Object o) { synchronized (told) { if (told.size() > 1000) told.clear(); told.add(u.toString()); } }
    public static final java.util.List<String> fired = java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
    public ContentProviderClient acquireUnstableContentProviderClient(String authority) { return new ContentProviderClient(); }
}
