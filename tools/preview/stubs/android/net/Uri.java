package android.net;
public class Uri {
    private final String s;
    private Uri(String s) { this.s = s; }
    public static Uri parse(String s) { return new Uri(s); }
    @Override public String toString() { return s; }
    public static class Builder {
        private String s = "";
        public Builder scheme(String x) { s = x + "://"; return this; }
        public Builder authority(String x) { s += x; return this; }
        public Builder appendPath(String x) { s += "/" + x; return this; }
        public Uri build() { return new Uri(s); }
    }
    public String getPath() { return s.substring(s.indexOf('/', 10)); }
}
