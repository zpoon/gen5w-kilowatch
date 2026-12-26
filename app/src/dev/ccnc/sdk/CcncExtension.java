package dev.ccnc.sdk;

import android.content.ContentProvider;
import android.content.ContentProviderClient;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Puts your app's widgets on ccNC Home and in Quick Control, and its actions, conditions and triggers in ccNC
 * Automation. Copy this one file into your app (keep its package), extend it, and declare it in the manifest:
 *
 *   <provider android:name=".MyExtension" android:authorities="YOUR.PACKAGE.ccnc" android:exported="true">
 *       <intent-filter><action android:name="dev.ccnc.action.EXTENSION" /></intent-filter>
 *   </provider>
 *
 * The authority must be your package name followed by ".ccnc". Needs ccNC 2.1.2.1 and Android 4.4 (API 19); without
 * ccNC nothing here is ever called. Guide: docs/EXTENSIONS.md.
 *
 * Every on...() method runs on a background thread (never two at once from the same ccNC app, but ccNC Home and
 * Automation can call side by side). Answer from what you already know; do slow work elsewhere and announce it with
 * {@link #widgetChanged}. Ids: letters, digits, "_", "-" and ".", up to 40; they are saved in the driver's layouts and
 * routines, so never change or reuse one.
 */
public abstract class CcncExtension extends ContentProvider {
    private static final String TAG = "CcncExtension";
    private static final int API = 1;

    // ---- what you implement ----

    /** Lists everything you offer. */
    protected abstract void onList(Catalog c);

    /** What the widget shows now. */
    protected Widget onWidget(String id) { return null; }

    /** The widget ({@code button} null: {@link Widget#onTap}) or one of its buttons was tapped. False: it didn't work. */
    protected boolean onTap(String id, String button) { return false; }

    /** Carry out an action from a routine; {@code value} as chosen (0 without one). False: it didn't work. Up to 15 s. */
    protected boolean onAction(String id, int value) { return false; }

    /** Whether the condition is true now; null when you can't tell. */
    protected Boolean onCondition(String id) { return null; }

    // ---- what you call ----

    /** Something a widget shows has changed: ccNC reads it again if it's on screen. Cheap; call it freely. */
    public static void widgetChanged(Context c, String id) {
        try {
            c.getContentResolver().notifyChange(new Uri.Builder().scheme("content").authority(c.getPackageName() + ".ccnc")
                    .appendPath("widget").appendPath(id).build(), null);
        } catch (Throwable t) { Log.w(TAG, "widgetChanged", t); }
    }

    /** One of your triggers happened: the driver's routines that wait for it run. Not on the main thread. */
    public static boolean fire(Context c, String triggerId) {
        ContentProviderClient p = null;
        try {   // unstable: your app doesn't stop if ccNC Automation does
            p = c.getContentResolver().acquireUnstableContentProviderClient("dev.ccnc.automation.events");
            Bundle b = p == null ? null : p.call("fire", triggerId, null);
            return b != null && b.getBoolean("ok");
        } catch (Throwable t) { Log.w(TAG, "fire " + triggerId, t); return false; }
        finally { if (p != null) p.release(); }
    }

    /** What you offer. Names are Title Case, up to 34 characters. */
    public static final class Catalog {
        private final ArrayList<Bundle> items = new ArrayList<Bundle>();

        private Bundle add(String type, String id, String label) {
            Bundle b = new Bundle();
            b.putString("type", type); b.putString("id", id); b.putString("label", label);
            items.add(b);
            return b;
        }

        /** A widget for Home and Quick Control. */
        public Catalog widget(String id, String name) { return widget(id, name, true, true); }

        public Catalog widget(String id, String name, boolean home, boolean quickControl) {
            Bundle b = add("widget", id, name);
            b.putBoolean("home", home); b.putBoolean("quick", quickControl);
            return this;
        }

        /** An action without a value ("Close Garage"). */
        public Catalog action(String id, String name) { add("action", id, name).putInt("kind", 3); return this; }

        /** An action the driver sets to On (1) or Off (0). */
        public Catalog switchAction(String id, String name) { add("action", id, name).putInt("kind", 0); return this; }

        /** An action with one of up to 20 choices; {@link #onAction} gets its place in the list, from 0. */
        public Catalog choiceAction(String id, String name, String... choices) {
            Bundle b = add("action", id, name);
            int[] v = new int[choices.length];
            for (int i = 0; i < v.length; i++) v[i] = i;
            b.putInt("kind", 1); b.putIntArray("values", v); b.putStringArray("names", choices);
            return this;
        }

        /** An action with a number; {@code unit} follows it ("%", " min"). */
        public Catalog levelAction(String id, String name, int min, int max, int step, int start, String unit) {
            Bundle b = add("action", id, name);
            b.putInt("kind", 2); b.putInt("min", min); b.putInt("max", max); b.putInt("step", step); b.putInt("start", start);
            b.putString("unit", unit);
            return this;
        }

        /** A condition, both ways round, as they read after "If": "Garage Is Open", "Garage Is Closed". */
        public Catalog condition(String id, String yes, String no) { add("condition", id, yes).putString("not", no); return this; }

        /** A trigger ("Garage Opened"): {@link #fire} it when it happens. */
        public Catalog trigger(String id, String name) { add("trigger", id, name); return this; }
    }

    /** A widget's contents; everything is optional. ccNC draws them in the driver's theme. */
    public static final class Widget {
        private final Bundle b = new Bundle();
        private final List<String> ids = new ArrayList<String>(), names = new ArrayList<String>();
        private final List<Boolean> ons = new ArrayList<Boolean>();

        /** The main thing it says, short: "Open", "72%". */
        public Widget value(String s) { b.putString("value", s); return this; }
        /** Up to two lines of detail. */
        public Widget lines(String first, String second) { b.putString("line1", first); b.putString("line2", second); return this; }
        /** A picture for Home, up to 192 x 192 pixels. */
        public Widget icon(Bitmap i) { b.putParcelable("icon", i); return this; }
        /** A bar, 0 to 100. */
        public Widget progress(int percent) { b.putInt("progress", percent); return this; }
        /** Highlighted with the accent colour. */
        public Widget on(boolean on) { b.putBoolean("on", on); return this; }
        /** A tap on it calls {@link CcncExtension#onTap} instead of opening your app. */
        public Widget onTap() { b.putBoolean("tap", true); return this; }
        /** A button, up to three (Quick Control, Medium size), names up to 16 characters. */
        public Widget button(String id, String name, boolean on) { ids.add(id); names.add(name); ons.add(on); return this; }

        private Bundle bundle() {
            boolean[] on = new boolean[ons.size()];
            for (int i = 0; i < on.length; i++) on[i] = ons.get(i);
            b.putStringArray("button_ids", ids.toArray(new String[0]));
            b.putStringArray("buttons", names.toArray(new String[0]));
            b.putBooleanArray("button_on", on);
            return b;
        }
    }

    // ---- the contract with ccNC ----

    @Override public boolean onCreate() { return true; }

    @Override public final Bundle call(String method, String arg, Bundle extras) {
        if (method == null || !method.startsWith("ccnc.")) return null;
        if (!fromCcnc()) throw new SecurityException("only ccNC may call this");
        long identity = Binder.clearCallingIdentity();   // your code runs as your app, not as ccNC
        Bundle out = new Bundle();
        out.putInt("api", API);
        try {
            if (method.equals("ccnc.list")) {
                Catalog c = new Catalog();
                onList(c);
                out.putParcelableArrayList("items", c.items);
            } else if (method.equals("ccnc.widget")) {
                Widget w = onWidget(arg);
                if (w == null) return null;
                out.putAll(w.bundle());
            } else if (method.equals("ccnc.tap")) out.putBoolean("ok", onTap(arg, extras == null ? null : extras.getString("button")));
            else if (method.equals("ccnc.run")) out.putBoolean("ok", onAction(arg, extras == null ? 0 : extras.getInt("value")));
            else if (method.equals("ccnc.check")) { Boolean b = onCondition(arg); if (b != null) out.putBoolean("state", b); }
            else return null;
            return out;
        } catch (RuntimeException e) {
            Log.e(TAG, method + " " + arg, e);
            return null;
        } finally { Binder.restoreCallingIdentity(identity); }
    }

    /** ccNC Home, ccNC Automation or your own app. */
    private boolean fromCcnc() {
        int uid = Binder.getCallingUid();
        if (uid == android.os.Process.myUid()) return true;
        String[] pkgs = getContext().getPackageManager().getPackagesForUid(uid);
        if (pkgs != null) for (String p : pkgs) if (p.equals("dev.ccnc.home") || p.equals("dev.ccnc.automation")) return true;
        return false;
    }

    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
