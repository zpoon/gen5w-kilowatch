package com.nemesis.kilowatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import com.nemesis.kilowatch.core.Glow;
import com.nemesis.kilowatch.core.Snapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The charge light on the car (core/Glow decides; notes/charge-light.md is the review). Off until its owner switches it on.
 *
 * How the light is driven is from Jacob Pantuso's ccNC (its GlowService and QuickAmbient, MIT, licenses/ccnc-gen5w-MIT.txt), confirmed
 * there on an Ioniq 6. Only these are ever sent, and nothing else in the car:
 *   the car's own settings app, asked to pick one of its named colours (SCONTROL_SET_REQ, the Color group only);
 *   VehicleInfoManager.setSMLConfiguration(5, 1..11), the brightness, as that app sends it;
 *   VehicleInfoManager.setSMLRGB(...) with the red, green and blue the car itself had reported, to give a custom colour back.
 * Not with ccNC's own charge light on, and not yet as the HMG-API mod: there the light is HMG-API's to lend.
 */
final class ChargeGlow implements Glow.Car, Runnable {
    static final String ON = "chargeLight";
    private static final String PKG = "com.android.vehiclesettings", CCNC = "dev.ccnc.charge", CCNC_ON = "ccnc_charge_light",
        GET_REQ = "com.mobis.intent.action.SCONTROL_GET_REQ", GET_RES = "com.mobis.intent.action.SCONTROL_GET_RES",
        SET_REQ = "com.mobis.intent.action.SCONTROL_SET_REQ", SET_RES = "com.mobis.intent.action.SCONTROL_SET_RES",
        STATUS = "com.mobis.intent.action.SML_STATUS_CHANGED", STATUS_BYTES = "com.mobis.intent.extra.SML_STATUS";
    private static final int GROUP = 10753, TYPE = 678, BRIGHTNESS = 5;

    private static ChargeGlow running;
    private static volatile String said = "";

    private final Context c;
    private final Glow glow;
    private final Glow.In in = new Glow.In();
    private int type = TYPE, yellow, green;
    private long readAt = -60000, madeAt = -15000;
    private volatile Object light, body;

    private ChargeGlow(Context c) {
        this.c = c;
        glow = new Glow(this, file(c).getString("owed", null));
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", Context.MODE_PRIVATE); }
    /** what has to go back: a file of its own, in no backup */
    private static SharedPreferences file(Context c) { return c.getSharedPreferences("light", Context.MODE_PRIVATE); }

    static boolean on(Context c) { return prefs(c).getBoolean(ON, false); }

    private static volatile boolean ccncIs;
    private static volatile long ccncAt;

    /** ccNC lights up while charging by itself, unless its owner switched that off; looked up every few seconds, not with every frame */
    static boolean ccnc(Context c) {
        long now = SystemClock.elapsedRealtime();
        if (ccncAt == 0 || now - ccncAt > 5000) { ccncIs = ccncNow(c); ccncAt = now; }
        return ccncIs;
    }

    private static boolean ccncNow(Context c) {
        try { c.getPackageManager().getPackageInfo(CCNC, 0); } catch (Throwable notThere) { return false; }
        try { return Settings.System.getInt(c.getContentResolver(), CCNC_ON, 1) != 0; } catch (Throwable t) { return true; }
    }

    /** the line under the switch */
    static String line(Context c) {
        if (StarKey.asMod(c)) return "Not with HMG-API yet";
        if (ccnc(c)) return "Off: ccNC's own charge light is on";
        if (on(c) && !CarWriter.allowed(c)) return "Changes are off in Settings";
        return on(c) && !said.isEmpty() ? said : "Yellow, green near your limit, blinks when done";
    }

    /** with every reading (Monitor): the worker only runs while there's something to do or to give back */
    static synchronized void step(Context context) {
        Context c = context.getApplicationContext();
        if (running != null) return;
        Snapshot s = Monitor.latest;
        boolean may = on(c) && s != null && s.charging && s.plugged && s.park;
        if (!may && file(c).getString("owed", null) == null) return;
        running = new ChargeGlow(c);
        new Thread(running, "kilowatch-light").start();
    }

    private static synchronized void ended(ChargeGlow g) { if (running == g) running = null; }

    @Override
    public void run() {
        IntentFilter f = new IntentFilter(GET_RES);
        f.addAction(SET_RES); f.addAction(STATUS);
        try {
            c.registerReceiver(answers, f);
            long idle = SystemClock.elapsedRealtime(), looked = 0;
            while (true) {
                long now = SystemClock.elapsedRealtime();
                if (now - looked >= 1000) { looked = now; look(); }
                synchronized (glow) { glow.step(in, now); said = glow.why; }
                if (glow.busy() || in.may && in.charging) idle = now;
                else if (now - idle > 5000) break;
                try { Thread.sleep(250); } catch (InterruptedException e) { break; }
            }
        } catch (Throwable t) {
            CarWriter.log(c, "charge light: " + HevSource.root(t));   // what's owed stays on file, for the next reading's start
        } finally {
            try { c.unregisterReceiver(answers); } catch (Throwable ignored) { }
            ended(this);
        }
    }

    /** what the rules go by, from the last reading */
    private void look() {
        Snapshot s = Monitor.latest;
        in.on = on(c) && CarWriter.allowed(c) && !StarKey.asMod(c) && !ccnc(c);
        in.may = in.on && s != null && s.park && !s.asleep && System.currentTimeMillis() - s.time < 30000 && ignition();
        in.charging = s != null && s.charging;
        in.plugged = s != null && s.plugged;
        in.soc = s == null ? Float.NaN : s.soc;
        in.limit = s == null ? -1 : s.fast ? s.targetDc : s.targetAc;
        long now = SystemClock.elapsedRealtime();
        // made here, not under glow's lock: they're made on the main thread, which may be waiting for that lock with an answer
        if (light == null && now - madeAt > 15000) { madeAt = now; light = manager("com.hkmc.micom.VehicleInfoManager"); }
        if (in.may && !read && now - readAt > 60000) { readAt = now; colours(); }
        if (!read) in.may = false;   // the car's list of colours couldn't be read: again in a minute
        in.yellow = yellow; in.green = green;
    }

    private boolean read;

    /** the car's own list of colours, by name */
    private void colours() {
        List<Object[]> rows = new ArrayList<Object[]>();
        Cursor t = null;
        try {
            t = c.getContentResolver().query(Uri.parse("content://com.android.vehiclesettings.provider.VehicleSettingsProvider/VehicleSettingsDB.db/VehicleSettings"), null, null, null, null);
            if (t == null) return;
            int key = t.getColumnIndex("keyid"), parent = t.getColumnIndex("parentid"), kind = t.getColumnIndex("type"), name = t.getColumnIndex("en_US");
            while (t.moveToNext()) if (t.getInt(parent) == GROUP && t.getString(name) != null) { rows.add(new Object[] { t.getInt(key), t.getString(name) }); type = t.getInt(kind); }
            read = true;
        } catch (Throwable e) { CarWriter.log(c, "charge light: colors: " + HevSource.root(e)); return; }
        finally { if (t != null) try { t.close(); } catch (Throwable ignored) { } }
        String p = PrecondControl.product().toUpperCase(Locale.US);
        int[] k = Glow.pick(rows, p.startsWith("NEEV") || p.startsWith("CEEV"));
        yellow = k[0]; green = k[1];
    }

    private final BroadcastReceiver answers = new BroadcastReceiver() {
        @Override
        public void onReceive(Context x, Intent i) {
            long now = SystemClock.elapsedRealtime();
            synchronized (glow) {
                if (STATUS.equals(i.getAction())) glow.status(Glow.report(i.getByteArrayExtra(STATUS_BYTES)), now);
                else if (i.getIntExtra("keyID", 0) == GROUP) glow.colour(i.getIntExtra("statusValue", -1), now);
            }
        }
    };

    // ------------------------------------------------------------ the car

    @Override
    public void ask() {
        c.sendBroadcast(new Intent(GET_REQ).setPackage(PKG).putExtra("type", type).putExtra("keyID", GROUP));
        call(light, "requestSMLStatus", new Class<?>[0]);
    }

    @Override
    public void choose(int key) {
        c.sendBroadcast(new Intent(SET_REQ).setPackage(PKG).putExtra("type", type).putExtra("keyID", GROUP).putExtra("statusValue", key));
    }

    @Override
    public void bright(int level) {
        if (level < Glow.OFF || level > Glow.MAX) return;
        call(light, "setSMLConfiguration", new Class<?>[] { int.class, int.class }, BRIGHTNESS, level);
    }

    @Override
    public void rgb(int[] own) {
        call(light, "setSMLRGB", new Class<?>[] { byte[].class, byte[].class, byte[].class }, two(own[1]), two(own[2]), two(own[3]));
    }

    @Override
    public void keep(String owed) {
        SharedPreferences.Editor e = file(c).edit();
        if (owed == null) e.remove("owed"); else e.putString("owed", owed);
        e.commit();   // on storage before anything is sent
    }

    @Override
    public void log(String line) { CarWriter.log(c, "charge light: " + line); }

    private static byte[] two(int v) { return new byte[] { (byte) (v >> 8), (byte) v }; }

    private boolean ignition() {
        if (body == null) body = manager("com.hkmc.bcm.BCMManager");
        return Boolean.TRUE.equals(call(body, "getIGNStatus", new Class<?>[0]));
    }

    /** made on the main thread: the car's managers answer on the looper they're made on */
    private Object manager(final String name) {
        final Object[] out = new Object[1];
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(new Runnable() { public void run() {
            try { out[0] = Class.forName(name).getConstructor(Context.class).newInstance(c); } catch (Throwable ignored) { }
            done.countDown();
        } });
        try { done.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
        return out[0];
    }

    private static Object call(Object o, String name, Class<?>[] types, Object... args) {
        if (o == null) return null;
        try { return o.getClass().getMethod(name, types).invoke(o, args); } catch (Throwable t) { return null; }
    }
}
