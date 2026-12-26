package com.nemesis.kilowatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.InputStream;

/**
 * What's playing, for ccNC's now-playing card (CcncBar): the head unit's own widget broadcasts, as
 * ccNC's Chrome and CarMedia read them (JacobPantuso/ccnc-gen5w, MIT, licenses/ccnc-gen5w-MIT.txt). Only
 * followed while Kilowatch is on screen with ccNC's look; kept in memory, never logged or sent.
 */
final class CcncMedia extends BroadcastReceiver {
    private static final String[] FEEDS = { "com.hkmc.audio.usb.widgetupdate", "com.hkmc.audio.btaudio.widgetupdate", "com.hkmc.radio.widgetupdate",
        "com.hkmc.radio.dab.widgetupdate", "com.hkmc.sxmradio.widgetupdate", "com.hkmc.dipoaudio.widgetupdate", "com.hkmc.gpmaudio.widgetupdate",
        "com.hkmc.audio.mymusic.widgetupdate", "com.hkmc.audio.audiocd.widgetupdate", "com.hkmc.audio.mp3cd.widgetupdate",
        "com.hkmc.audio.ipod.widgetupdate", "com.hkmc.melon_music.widgetupdate", "com.hkmc.genie_music.widgetupdate" };

    private final Context c;
    private final Runnable changed;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean listening, seconds;
    private String from = "", asked = "";

    CcncMedia(Context c, Runnable changed) { this.c = c; this.changed = changed; }

    void listen(boolean on) {
        if (on == listening) return;
        try {
            if (on) {
                IntentFilter f = new IntentFilter();
                for (String a : FEEDS) f.addAction(a);
                c.registerReceiver(this, f);
                c.sendBroadcast(new Intent("com.hkmc.request.widgetupdate"));   // asks each source to say what it has
            } else c.unregisterReceiver(this);
            listening = on;
        } catch (Throwable ignored) { }
    }

    @Override
    public void onReceive(Context x, Intent i) {
        try { feed(i); } catch (RuntimeException ignored) { }   // a feed with something unexpected in it
    }

    private void feed(Intent i) {
        String a = i.getAction();
        if (a == null || !current(a)) return;
        if (!a.equals(from)) { from = a; asked = ""; clear(); }
        if (a.contains("radio")) {
            String[] t = radio(i);
            if (t == null) return;
            CcncBar.title = t[0]; CcncBar.artist = t[1]; CcncBar.art = null; CcncBar.length = 0;
        } else if (i.hasExtra("valid_media") && !i.getBooleanExtra("valid_media", true)) clear();
        else {
            if (i.hasExtra("filename")) {
                String t = trim(i.getStringExtra("filename"));
                if (!t.equals(CcncBar.title)) { CcncBar.artist = ""; CcncBar.art = null; }
                CcncBar.title = t;
            }
            if (i.hasExtra("artist_name")) {
                String t = trim(i.getStringExtra("artist_name"));
                int dot = t.indexOf('\u2022');
                CcncBar.artist = dot < 0 ? t : t.substring(0, dot).trim();
            }
            // seconds or milliseconds, depending on the source: no song is under 20 s
            if (i.hasExtra("audio_total_time")) { long t = i.getLongExtra("audio_total_time", 0); seconds = t > 0 && t < 20000; CcncBar.length = seconds ? t * 1000 : t; }
            if (i.hasExtra("audio_current_time")) { long t = i.getLongExtra("audio_current_time", 0); CcncBar.at = seconds ? t * 1000 : t; }
            byte[] b = i.getByteArrayExtra("artwork_raw_image");
            if (b != null && b.length > 0) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 4;
                try { CcncBar.art = BitmapFactory.decodeByteArray(b, 0, b.length, o); } catch (OutOfMemoryError ignored) { }
            }
            cover();
        }
        CcncBar.source = a;
        changed.run();
    }

    private static void clear() { CcncBar.title = CcncBar.artist = ""; CcncBar.art = null; CcncBar.at = CcncBar.length = 0; }

    /** no cover sent for this title: the one ccNC Home kept */
    private void cover() {
        final String t = CcncBar.title, a = from;
        if (CcncBar.art != null || t.isEmpty() || t.equals(asked)) return;
        asked = t;
        new Thread(new Runnable() { public void run() {
            InputStream in = null;
            Bitmap got = null;
            try {
                in = c.getContentResolver().openInputStream(Uri.parse("content://dev.ccnc.home.theme/npart/" + Uri.encode(a) + "/" + Uri.encode(t)));
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 4;
                got = BitmapFactory.decodeStream(in, null, o);
            } catch (Throwable ignored) {   // none, or an older ccNC
            } finally { if (in != null) try { in.close(); } catch (Throwable ignored) { } }
            final Bitmap b = got;
            if (b != null) h.post(new Runnable() { public void run() {
                if (CcncBar.art == null && t.equals(CcncBar.title)) { CcncBar.art = b; changed.run(); }
            } });
        } }, "kilowatch-cover").start();
    }

    private static String trim(String s) { return s == null ? "" : s.trim(); }

    private static String[] radio(Intent i) {
        android.os.Bundle x = i.getExtras();
        if (x == null) return null;
        if (i.getAction().contains("sxm")) {
            String n = trim(i.getStringExtra("channel_name"));
            Object no = x.get("channel_no");
            return n.isEmpty() ? null : new String[] { n, no == null ? "" : "Channel " + no };
        }
        String n = trim(i.getStringExtra("broad_name")), m = trim(i.getStringExtra("radio_mode"));
        Object f = x.get("frq_total");
        String band = f == null ? "" : (m.isEmpty() ? "FM" : m) + " " + (f instanceof Float || f instanceof Double
            ? String.format(java.util.Locale.US, "%.1f", ((Number) f).doubleValue()) : String.valueOf(f));
        return !n.isEmpty() ? new String[] { n, band } : band.isEmpty() ? null : new String[] { band, "" };
    }

    private Object modes;
    private int mode = -1;
    private long modeAt;

    /** a source that isn't playing sends the odd update too: only the one that has the sound counts */
    private boolean current(String a) {
        long now = android.os.SystemClock.uptimeMillis();
        if (modeAt == 0 || now - modeAt > 500) {
            modeAt = now;
            try {
                if (modes == null) modes = Class.forName("com.hkmc.mode.ModeManager").getConstructor(Context.class).newInstance(c.getApplicationContext());
                mode = (Integer) modes.getClass().getMethod("getCurrentMode").invoke(modes);
            } catch (Throwable t) { mode = -1; }
        }
        boolean radio = a.equals("com.hkmc.radio.widgetupdate"), sxm = a.contains("sxmradio"), bt = a.contains("btaudio"),
            stream = a.contains("melon_music") || a.contains("genie_music");
        switch (mode) {
            case -1: return true;
            case 0x2: case 0x3: case 0x4: return radio;
            case 0xd: return sxm;
            case 0x36: return bt;
            case 131: case 132: case 134: return stream;
            default: return !radio && !sxm && !bt && !stream && !a.contains("radio.dab");
        }
    }
}
