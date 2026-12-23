package com.nemesis.kilowatch;

import android.content.Context;
import android.content.Intent;
import com.nemesis.kilowatch.core.*;
import java.io.File;
import java.util.*;

/** Timed climate and Nightshift (tests/test_climate.sh): the job left for it, its call, and "done". There is no car: a run fails at once. */
public class ClimateSim {
    static int fails;
    static void check(boolean ok, String what) { System.out.println((ok ? "ok   " : "FAIL ") + what); if (!ok) fails++; }

    static Context c = new Context();
    static Monitor.FileStore ns = new Monitor.FileStore(new File(c.getFilesDir(), "nightshift"));
    static String job() { return ns.read("climate.job"); }
    static boolean done() { return ns.read("climate.done") != null; }
    static void step(boolean on) throws Exception {
        Snapshot s = new Snapshot(); s.carOn = on;
        ClimateTimer.step(c, s);
        for (int i = 0; ClimateTimer.busy && i < 100; i++) Thread.sleep(50);
    }
    static void plan(ClimatePlan p) { c.getSharedPreferences("settings", 0).edit().putString("climatePlan", p.encode()).commit(); }
    static ClimatePlan dueNow() {   // every day, a minute ago, not dealt with yet
        ClimatePlan p = new ClimatePlan();
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(System.currentTimeMillis() - 60000);
        p.on = true; p.starts.get(0).minutes = k.get(Calendar.HOUR_OF_DAY) * 60 + k.get(Calendar.MINUTE);
        Arrays.fill(p.starts.get(0).days, true);
        p.done = System.currentTimeMillis() - 600000;
        return p;
    }

    public static void main(String[] a) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        ns.delete("climate.job"); ns.delete("climate.done");
        c.getSharedPreferences("settings", 0).edit().putBoolean("allowChanges", true).commit();
        check(CarWriter.allowed(c), "changes allowed");
        step(false); check(job() == null, "off: no job");
        ClimatePlan p = dueNow(); p.changed(System.currentTimeMillis()); plan(p);
        long next = p.next(System.currentTimeMillis(), TimeZone.getDefault());
        step(true);
        check(job() != null && job().contains("once=" + next / 1000 + "\n") && job().contains("broadcast=com.nemesis.kilowatch/.ClimateTimer$Alarm\n"), "tomorrow's start left, also with the car on: " + job());
        if (a.length > 0) new Monitor.FileStore(new File(a[0])).write("sample.job", job());
        p.on = false; plan(p); step(false); check(job() == null, "switched off: the job goes");

        plan(dueNow()); step(false);
        String was = job();
        check(ClimateTimer.said(c).isEmpty() && was != null, "due but not called: waits");
        new ClimateTimer.Alarm().onReceive(c, new Intent());
        step(false);
        check(ClimateTimer.said(c).length() > 0 && !ClimateTimer.busy, "called: it runs (" + ClimateTimer.said(c) + ")");
        check(was.equals(job()) && !done(), "its job stays, and isn't done, until the next reading");
        step(false);
        check(!was.equals(job()) && job() != null && done(), "then the next start, and done");
        ns.delete("climate.done"); step(false); check(!done(), "done only once");

        plan(dueNow()); new ClimateTimer.Alarm().onReceive(c, new Intent()); step(true);
        check(done() && ClimateTimer.said(c).contains("already on"), "the car is on: skipped, and done at once");
        ns.delete("climate.done");
        p = dueNow(); p.on = false; plan(p); new ClimateTimer.Alarm().onReceive(c, new Intent()); step(false);
        check(done() && job() == null, "switched off meanwhile: done, no job");
        p = dueNow(); p.idleRuns = 3; plan(p); step(false); check(job() == null, "paused: no job, so no wakes");
        System.out.println(fails == 0 ? "all passed" : fails + " failed");
        System.exit(fails == 0 ? 0 : 1);
    }
}
