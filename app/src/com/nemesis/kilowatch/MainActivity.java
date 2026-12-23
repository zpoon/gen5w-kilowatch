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
        if (!getIntent().getBooleanExtra("onPlug", false)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new DashView(this);
        setContentView(view);
        startService(new Intent(this, Monitor.class));
        Monitor.sessions(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Monitor.fast = true;
        view.invalidate();
    }

    @Override
    protected void onPause() {
        Monitor.fast = false;
        super.onPause();
    }
}
