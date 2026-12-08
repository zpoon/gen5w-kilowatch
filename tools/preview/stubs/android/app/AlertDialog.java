package android.app;
public class AlertDialog {
    public static class Builder {
        public Builder(android.content.Context c) { }
        public Builder setTitle(String t) { return this; }
        public Builder setView(Object v) { return this; }
        public Builder setPositiveButton(String s, android.content.DialogInterface.OnClickListener l) { return this; }
        public Builder setNegativeButton(String s, android.content.DialogInterface.OnClickListener l) { return this; }
        public AlertDialog show() { return new AlertDialog(); }
    }
}
