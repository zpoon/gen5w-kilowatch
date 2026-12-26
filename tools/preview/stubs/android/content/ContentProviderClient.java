package android.content;
public class ContentProviderClient {
    public android.os.Bundle call(String method, String arg, android.os.Bundle extras) { ContentResolver.fired.add(method + " " + arg); return new android.os.Bundle(); }
    public boolean release() { return true; }
}
