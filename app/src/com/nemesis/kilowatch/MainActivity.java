package com.nemesis.kilowatch;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Window;
import android.view.WindowManager;

/** The dashboard: one full-screen view; the Monitor service does the reading. */
public final class MainActivity extends Activity {
    private DashView view;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        keepOn(!byItself(getIntent()));
        CcncLook.show(this);
        view = new DashView(this);
        setContentView(view);
        startService(new Intent(this, Monitor.class));
        Monitor.sessions(this);
    }

    /** opened again while it was in the background: by whom decides again whether the screen stays on */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        keepOn(!byItself(i));
    }

    /** touched: someone is using it, however it opened */
    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        if (!kept) keepOn(true);
    }

    /** true when it came up on a plug-in ("Open Kilowatch when you plug in") */
    private static boolean byItself(Intent i) { return i != null && i.getBooleanExtra("onPlug", false); }

    private boolean kept;

    private void keepOn(boolean on) {
        kept = on;
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Monitor.fast = true;
        CcncLook.refresh(getApplicationContext(), new Runnable() { public void run() { view.post(new Runnable() { public void run() { view.look(); } }); } });
        view.invalidate();
    }

    @Override
    protected void onPause() {
        Monitor.fast = false;
        super.onPause();
    }
}
