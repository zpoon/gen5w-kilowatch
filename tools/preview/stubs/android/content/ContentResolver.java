package android.content;
public class ContentResolver {
    /** a test's answers to query() */
    public interface Answers { android.database.Cursor query(android.net.Uri u); }
    public static Answers answers;
    public android.database.Cursor query(android.net.Uri u, String[] p, String s, String[] a, String o) { return answers == null ? null : answers.query(u); }
    public java.io.InputStream openInputStream(android.net.Uri u) { return null; }
    public void notifyChange(android.net.Uri u, Object o) { }
}
