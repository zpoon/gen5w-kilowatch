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
        // Hyundai's PhoneWindow leaves room for the car's top bar once, as the content goes in, and only if the app has never touched the
        // full-screen flag, clearing it included (getForcedWindowFlags; android.policy of 260903). So: set it here for ccNC's look, never clear it.
        full = CcncLook.now != null;
        if (full) getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        view = new DashView(this);
        view.nav = nav;
        if (b != null) { view.page = b.getInt("page"); view.section = b.getInt("section"); }   // reopened for another look (frame)
        else keys(getIntent());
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
        keys(i);
    }

    /** the page asked for: a held star key opens the keys' (StarKey.Held), "Open Energy" the Energy page */
    private void keys(Intent i) {
        if (i != null && i.getBooleanExtra("arrival", false)) {
            view.go(0);
            view.invalidate();
            return;
        }
        boolean energy = i != null && i.getBooleanExtra("energy", false);
        if (i == null || !energy && !i.getBooleanExtra("keys", false)) return;
        if (energy && view.page == 4) return;
        view.go(energy ? 4 : 3);
        if (!energy) view.section = 2;
        view.invalidate();
    }

    /** touched: someone is using it, however it opened */
    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        Monitor.byItself = false;
        if (!kept) keepOn(true);
    }

    /** Automatic open on plug-in or parking. */
    private static boolean byItself(Intent i) { return i != null && i.getBooleanExtra("onPlug", false); }

    private boolean kept;
    /** back to what was on the screen before, e.g. navigation: opened by itself, untouched, and the car is out of Park; or its star key pressed again */
    private final Runnable back = new Runnable() { public void run() {
        runOnUiThread(new Runnable() { public void run() { if (front) moveTaskToBack(true); } });
    } };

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
        Monitor.frontAt = android.os.SystemClock.elapsedRealtime();
        Monitor.page = view.page;
        Monitor.back = back;
        view.removeCallbacks(again);
        again.run();
        frame();
        view.invalidate();
    }

    @Override
    protected void onPause() {
        Monitor.fast = false;
        front = false;
        if (Monitor.back == back) Monitor.back = null;
        Monitor.byItself = false;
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
        if ((CcncLook.now != null) != full) { if (!isFinishing()) recreate(); return; }   // the other look needs a window of its own (onCreate)
        if (media != null) media.listen(full && front);
    }

    private boolean full;   // this window fills the screen

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("page", view.page); b.putInt("section", view.section);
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
