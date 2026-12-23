package com.nemesis.kilowatch;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Copies Kilowatch's logs to a USB drive (a "Kilowatch" folder at the top of it), as
 * the app itself: WRITE_EXTERNAL_STORAGE gives it the media_rw group on these units.
 * The raw signal log is what calibrates the readings. Nothing in it identifies the car
 * (no VIN, no Plug & Charge ids, no location). "Saved" only once the files are on the drive
 * itself: before, a drive pulled out right after had them all at 0 bytes (2026-12-22).
 */
final class Export {
    private Export() {}

    static final String[] ROOTS = { "/storage/usb0", "/storage/usb1", "/storage/usb2", "/mnt/media_rw/usb0", "/mnt/media_rw/usb1" };
    static final String[] FILES = { "signals.csv", "signals.1.csv", "sessions.csv", "commands.log", "power.log", "power.1.log", "wake.log", "trips.csv" };

    static String run(Context c) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        for (String r : ROOTS) {
            File root = new File(r);
            if (!root.isDirectory()) continue;
            File dir = new File(root, "Kilowatch/export-" + stamp);
            if (!dir.mkdirs() && !dir.isDirectory()) continue;
            int n = 0;
            for (String f : FILES) {
                File src = new File(c.getFilesDir(), f);
                if (!src.exists()) continue;
                try { copy(src, new File(dir, f)); n++; } catch (IOException e) { return "Couldn't write to the USB drive: " + e.getMessage(); }
            }
            File ns = new File("/data/nemesis/state/nightshift/nightshift.log");   // who woke the head unit, and when
            if (ns.canRead()) try { copy(ns, new File(dir, "nightshift.log")); n++; } catch (IOException e) { return "Couldn't write to the USB drive: " + e.getMessage(); }
            flush();   // the folder's own entries (names, sizes) too
            return n == 0 ? "Nothing to save yet." : "Saved " + n + " file" + (n == 1 ? "" : "s") + " to Kilowatch/export-" + stamp + " on the USB drive. You can take it out now.";
        }
        return "No USB drive found. Insert a FAT32 or exFAT drive and try again.";
    }

    private static void flush() {
        try {
            Runtime.getRuntime().exec("sync").waitFor();
        } catch (IOException ignored) {   // each file was synced on its own already
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void copy(File a, File b) throws IOException {
        FileInputStream in = new FileInputStream(a);
        try {
            FileOutputStream out = new FileOutputStream(b);
            try {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.getFD().sync();
            } finally { out.close(); }
        } finally { in.close(); }
    }
}
