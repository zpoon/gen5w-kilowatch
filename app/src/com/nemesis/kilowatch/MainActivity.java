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
        view.nav = nav;
        view.lookChanged = new Runnable() { public void run() { frame(); } };
        media = new CcncMedia(this, new Runnable() { public void run() { view.invalidate(); } });
        frame();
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
        front = true;
        view.removeCallbacks(again);
        again.run();
        frame();
        view.invalidate();
    }

    @Override
    protected void onPause() {
        Monitor.fast = false;
        front = false;
        view.removeCallbacks(again);
        media.listen(false);
        super.onPause();
    }

    /** ccNC's look, asked for while the screen is up: its Auto theme turns with the headlights */
    private final Runnable again = new Runnable() { public void run() {
        if (!front) return;
        CcncLook.refresh(getApplicationContext(), new Runnable() { public void run() { view.post(new Runnable() { public void run() { view.look(); frame(); } }); } });
        if (CcncLook.installed(MainActivity.this)) view.postDelayed(this, 10000);
    } };

    private CcncMedia media;
    private boolean front;

    /** in the ccNC look Kilowatch fills the screen, with ccNC's bars in place of the car's */
    private void frame() {
        boolean full = CcncLook.now != null;
        if (full) getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (media != null) media.listen(full && front);
    }

    /** the car's Back and ccNC's: out of a sheet or a page first, then out of Kilowatch */
    @Override
    public void onBackPressed() {
        if (!view.back()) super.onBackPressed();
    }

    private final CcncBar.Nav nav = new CcncBar.Nav() {
        public void back() { onBackPressed(); }

        public void home() {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try {
                Intent theirs = new Intent(i).setPackage(CcncLook.HOME);
                startActivity(getPackageManager().resolveActivity(theirs, 0) != null ? theirs : i);
            } catch (RuntimeException ignored) { }
        }

        private Intent player() { return getPackageManager().getLaunchIntentForPackage("dev.ccnc.media"); }

        public void media() {
            try { startActivity(player().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException ignored) { }
        }

        private Boolean there;
        public boolean hasMedia() { if (there == null) there = player() != null; return there; }
    };
}
