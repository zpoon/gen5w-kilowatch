package android.widget;
public class EditText {
    private String t = "";
    public EditText(android.content.Context c) { }
    public void setText(String s) { t = s; }
    public CharSequence getText() { return t; }
    public void setSingleLine() { }
    public void setInputType(int i) { }
    public void setSelection(int i) { }
}
