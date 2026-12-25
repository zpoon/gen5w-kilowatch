package com.nemesis.kilowatch;

import android.content.Context;

import com.nemesis.kilowatch.core.ChargePlan;
import com.nemesis.kilowatch.core.Drives;
import com.nemesis.kilowatch.core.Redact;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Copies Kilowatch's logs to a USB drive (a "Kilowatch" folder at the top of it), as
 * the app itself: WRITE_EXTERNAL_STORAGE gives it the media_rw group on these units.
 * The raw signal log is what calibrates the readings. Nothing in it identifies the car
 * (no VIN, no Plug & Charge ids, no location), but it all shows when the car drove and charged:
 * names of places are replaced (core/Redact) and the drive log only goes along when asked for. "Saved" only once the files are on the drive
 * itself: before, a drive pulled out right after had them all at 0 bytes (2026-12-22).
 */
final class Export {
    private Export() {}

    static final String[] ROOTS = { "/storage/usb0", "/storage/usb1", "/storage/usb2", "/mnt/media_rw/usb0", "/mnt/media_rw/usb1" };
    static final String[] FILES = { "signals.csv", "signals.1.csv", "sessions.csv", "commands.log", "power.log", "power.1.log", "trips.csv", "drives.csv" };

    /** drives: the drive log too */
    static String run(Context c, boolean drives) {
        Redact redact = names(c);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        for (String r : ROOTS) {
            File root = new File(r);
            if (!root.isDirectory()) continue;
            File dir = new File(root, "Kilowatch/export-" + stamp);
            if (!dir.mkdirs() && !dir.isDirectory()) continue;
            int n = 0;
            for (String f : FILES) {
                if (!drives && f.equals(Drives.LOG)) continue;
                File src = new File(c.getFilesDir(), f);
                if (!src.exists()) continue;
                try { if (NAMED.contains(f)) copy(src, new File(dir, f), redact); else copy(src, new File(dir, f)); n++; } catch (IOException e) { return "Couldn't write to the USB drive: " + e.getMessage(); }
            }
            flush();   // the folder's own entries (names, sizes) too
            return n == 0 ? "Nothing to save yet." : "Saved " + n + " file" + (n == 1 ? "" : "s") + " to the Kilowatch folder. You can take it out.";
        }
        return "No USB drive found (FAT32 or exFAT).";
    }

    /** the files that can hold a place's name or an address; the others are only numbers */
    private static final List<String> NAMED = Arrays.asList("sessions.csv", "commands.log", "trips.csv", "drives.csv");

    private static Redact names(Context c) {
        Redact r = new Redact();
        for (ChargePlan p : Plans.all(c)) r.place(p.name);
        for (int i = 0; i < 4; i++) r.preset(Plans.preset(c, i).name);
        for (String f : NAMED) {
            try {
                BufferedReader in = reader(new File(c.getFilesDir(), f));
                try { for (String l; (l = in.readLine()) != null;) r.learn(f, l); } finally { in.close(); }
            } catch (IOException ignored) { }   // not there yet
        }
        return r;
    }

    private static BufferedReader reader(File f) throws IOException { return new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8")); }

    private static void copy(File a, File b, Redact r) throws IOException {
        BufferedReader in = reader(a);
        try {
            FileOutputStream out = new FileOutputStream(b);
            try {
                BufferedOutputStream o = new BufferedOutputStream(out);
                for (String l; (l = in.readLine()) != null;) o.write((r.line(a.getName(), l) + "\n").getBytes("UTF-8"));
                o.flush();
                out.getFD().sync();
            } finally { out.close(); }
        } finally { in.close(); }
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
