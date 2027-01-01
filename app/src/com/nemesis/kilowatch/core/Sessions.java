package com.nemesis.kilowatch.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Charging sessions, from the snapshots the app sees while the head unit is on, plus a
 * "while the car was off" summary worked out from the battery level before and after.
 *
 * The head unit sleeps or is off while most charging happens, so most of it is never seen
 * live. What finds it is one rule, not one signal: while the car is parked, its battery level
 * only rises by charging. The lowest level since the car stopped (or since the last logged
 * charge) is kept, on disk too, and a rise above it that no session has is logged: see find().
 */
public final class Sessions {

    public static final class Session {
        public long start, end;
        public String kind;            // ac, dc, away
        public float soc0, soc1, kwh, cost, peakKw = Float.NaN;
        public float range0 = Float.NaN, range1 = Float.NaN;   // km, start and latest (while open; not logged)
        public boolean estimated;      // from the battery level change, not watched live
        public String place = "";      // the preset or place last sent to the car, if any
        public String where = "";      // the saved place the car was at (Geofence), if any
        public float rate = Float.NaN; // that place's cost, $/kWh; NaN: the AC/DC rate by kind
        public float touKwh;           // energy that went in during the place's time-of-use hours
        public float touRate = Float.NaN;   // their rate; NaN: the place has none
        public float odoKm = Float.NaN;  // the odometer while it charged (the car doesn't move)
        public float outC = Float.NaN;   // outside temperature at plug-in, °C
        public float wallKwh = Float.NaN;  // AC: energy from the wall, charging losses included; the cost is for this. NaN: DC, or before 0.1.2
        public float wallFull = Float.NaN; // AC: kWh from the wall for 0 to 100 % at this session's measured rate (Wall); NaN: not measured
        public float freeKwh;          // of touKwh, in hours that are free
        public float total = Float.NaN; // paid for the whole charge, as the owner typed it; NaN: worked out from the rate
        public float hourly = Float.NaN; // a charger that bills by time: $ an hour while it charges, in place of the rate (Nick, 2026-12-29)
        public boolean touMixed;       // touKwh went in at more than one rate; touRate is then the average
        public float shown;            // while open: kwh with the power added up since the level's last step (Added), for the screen; never logged
        float touCost;                 // while open: what touKwh cost, before the losses
        float battCost;                // the cost of kwh alone, before the losses
        TimeOfUse tou;                 // while open: the place's hours, for pricing as it charges
        int season;                    // while open: whose prices it goes by, 1 summer's or 2 winter's; 0: the place has one set, or the owner gave the price
        float lastSoc = Float.NaN;     // while open: the level last priced
        long lastAt;                   // while open: when that was
        boolean resumed;               // carried on after a restart: the range at plug-in isn't known any more

        public String csv() {
            return String.format(Locale.US, "%d,%d,%s,%.1f,%.1f,%.2f,%.2f,%s,%d,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s",
                start, end, kind, soc0, soc1, kwh, cost, Float.isNaN(peakKw) ? "" : String.format(Locale.US, "%.1f", peakKw),
                estimated ? 1 : 0, place.replace(',', ' '), where.replace(',', ' '),
                Float.isNaN(rate) ? "" : String.format(Locale.US, "%.3f", rate),
                Float.isNaN(touRate) ? "" : String.format(Locale.US, "%.2f", touKwh),
                Float.isNaN(touRate) ? "" : String.format(Locale.US, "%.3f", touRate),
                Float.isNaN(odoKm) ? "" : String.format(Locale.US, "%.1f", odoKm),
                Float.isNaN(outC) ? "" : String.format(Locale.US, "%.1f", outC),
                Float.isNaN(wallKwh) ? "" : String.format(Locale.US, "%.2f", wallKwh),
                Float.isNaN(wallFull) ? "" : String.format(Locale.US, "%.1f", wallFull),
                freeKwh > 0 ? String.format(Locale.US, "%.2f", freeKwh) : "",
                touMixed ? "1" : "",
                Float.isNaN(total) ? "" : String.format(Locale.US, "%.2f", total),
                Float.isNaN(hourly) ? "" : String.format(Locale.US, "%.2f", hourly));
        }

        /** what the cost is for: from the wall where that's known, else what reached the battery */
        public float paidKwh() { return wallKwh > 0 ? wallKwh : kwh; }
        /** the price of a kWh as it's paid, so the same as the rate typed in; NaN: nothing charged */
        public float each() { return paidKwh() > 0.05f ? cost / paidKwh() : Float.NaN; }
        /** the owner said what it cost */
        public boolean priced() { return !Float.isNaN(rate) || !Float.isNaN(total) || !Float.isNaN(hourly); }

        /** the owner gave a total or a price an hour */
        boolean ownPrice() { return !Float.isNaN(total) || !Float.isNaN(hourly); }

        /** hours from the start to the last time it charged */
        public float hours() { return Math.max(0, end - start) / 3600000f; }

        /** fast charging, also one that ran while the head unit was off, by how quickly the energy went in */
        public boolean fast() { return "dc".equals(kind) || ("away".equals(kind) && kwh > Wall.AC_MAX_KW * (end - start) / 3600000f); }

        /** the file with this session's samples (time, battery %, kW), one every 30 s */
        public String samplesFile() {
            return "samples-" + start + ".csv";
        }

        public static Session parse(String line) {
            String[] p = line.split(",", -1);
            if (p.length < 9) return null;
            try {
                Session s = new Session();
                s.start = Long.parseLong(p[0]); s.end = Long.parseLong(p[1]); s.kind = p[2];
                s.soc0 = Float.parseFloat(p[3]); s.soc1 = Float.parseFloat(p[4]);
                s.kwh = Float.parseFloat(p[5]); s.cost = Float.parseFloat(p[6]);
                s.peakKw = p[7].isEmpty() ? Float.NaN : Float.parseFloat(p[7]);
                s.estimated = "1".equals(p[8]);
                if (p.length > 9) s.place = p[9];
                if (p.length > 10) s.where = p[10];
                if (p.length > 11 && !p[11].isEmpty()) s.rate = Float.parseFloat(p[11]);
                if (p.length > 13 && !p[13].isEmpty()) { s.touKwh = Float.parseFloat(p[12]); s.touRate = Float.parseFloat(p[13]); }
                if (p.length > 14 && !p[14].isEmpty()) s.odoKm = Float.parseFloat(p[14]);
                if (p.length > 15 && !p[15].isEmpty()) { s.outC = Float.parseFloat(p[15]); if (s.outC <= -40) s.outC = Float.NaN; }   // -40: no reading
                if (s.touRate == 0f) s.freeKwh = s.touKwh;   // before 0.1.2: one window only
                try {   // extras: a damaged one must not cost the session
                    if (p.length > 16 && !p[16].isEmpty()) s.wallKwh = Float.parseFloat(p[16]);
                    if (p.length > 17 && !p[17].isEmpty()) s.wallFull = Float.parseFloat(p[17]);
                    if (p.length > 18 && !p[18].isEmpty()) s.freeKwh = Float.parseFloat(p[18]);
                    s.touMixed = p.length > 19 && "1".equals(p[19]);
                    if (p.length > 20 && !p[20].isEmpty()) s.total = Float.parseFloat(p[20]);
                    if (p.length > 21 && !p[21].isEmpty()) s.hourly = Float.parseFloat(p[21]);
                } catch (NumberFormatException e) { s.wallKwh = s.wallFull = Float.NaN; }
                return s;
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    /** where the tracker keeps its last snapshot and appends sessions (the app: files in its data folder) */
    public interface Store {
        String read(String name);
        void write(String name, String text);
        void append(String name, String line);
        void delete(String name);
    }

    /** sessions whose samples are kept (older sample files are deleted) */
    public static final int KEEP_SAMPLES = 60;
    static final long SAMPLE_EVERY = 30000;

    public static final String LAST = "last.txt", LOG = "sessions.csv";
    /** the open session as of its last sample: the head unit can go off without warning */
    public static final String OPEN = "open.csv";

    private final Store store;
    public float homeRate = 0.17f, publicRate = 0.48f;   // $/kWh, from the settings
    /**
     * A pause while still plugged in shorter than this stays in the same session: solar
     * charging that stops and starts with the clouds, a charger that pauses, a top-up after the
     * limit. Longer (or unplugging) ends it, at the last time it charged.
     */
    public static final long PAUSE_MS = 60 * 60000L;
    private Session open;
    private final Added added = new Added();
    private long lastSample;
    /** the preset or place the app last sent to the car (set by the app) */
    public String place = "";
    /** the saved place the car is at and its cost (set by the app; "" and NaN: none) */
    public String where = "";
    public float whereRate = Float.NaN;
    /** that place's time-of-use hours, or null */
    public TimeOfUse whereTou;
    /** that place's prices in winter, or null: then whereRate and whereTou are summer's */
    public Winter whereWinter;

    private int season(long time) { return whereWinter == null || !whereWinter.on ? 0 : whereWinter.at(time) ? 2 : 1; }

    /** the place's prices at that time of the year, for s from here on */
    private void takePrices(Session s, long time) {
        s.season = season(time);
        s.rate = s.season == 2 ? whereWinter.rate : whereRate;
        TimeOfUse t = s.season == 2 ? whereWinter.tou : whereTou;
        s.tou = t != null && t.on ? t.copy() : null;
        if (s.tou != null && s.touKwh <= 0) s.touRate = s.tou.rate;
    }

    private boolean save;
    private final Wall wall = new Wall();       // the open session's losses, measured as it charges
    private float usualFull = -1;               // what earlier sessions measured (usual()); -1: read it from the log

    /** readings further apart than this: the head unit was off or asleep, and may have been driven */
    static final long GAP_MS = 10 * 60000L;
    /** the same for a car whose odometer says it hasn't moved */
    static final long GAP_PARKED_MS = 20000L;
    /** after a gap, how long the level may still catch up (the first readings can be old ones) */
    static final long SETTLE_MS = 3 * 60000L;
    /** driving starts here: further than this from where it was, km */
    static final float MOVED_KM = 0.3f;
    /** a rise with no gap, no plug and no charging read is only believed from here, % */
    static final float BLIND_RISE = 3f;
    /** a rise priced after this long without a reading went in over that time, not just now */
    static final long GAP_PRICE_MS = 2 * 60000L;
    /** a jump in the level bigger than this has to be read twice: a wrong reading isn't a charge, % */
    static final float JUMP = 5f;
    /** 2020-01-01: before it the head unit's clock isn't set yet (it starts in 2015) */
    static final long CLOCK_SET = 1577836800000L;

    /** a level at a time and an odometer reading */
    private static final class Mark {
        long time;
        float soc, cap, odo;
        Mark(long time, float soc, float cap, float odo) { this.time = time; this.soc = soc; this.cap = cap; this.odo = odo; }
        boolean moved(float km) { return Math.abs(km - odo) > MOVED_KM; }           // false when one isn't known
        boolean parked(float km) { return Math.abs(km - odo) <= MOVED_KM; }         // false too
    }

    private boolean loaded;
    private Mark last;        // the previous reading
    private Mark base;        // the lowest level since the car stopped or since the last charge logged
    private Mark ref;         // after a gap, until settled: the level before it
    private long refSince;
    private float refOdo;
    private float jump = Float.NaN;   // a level waiting for its second reading
    private long jumpAt, lastSaved;
    private int lastPlug = -1;
    private boolean blind;    // the open session was found by its rise, with no plug read
    private Session missed;
    private Session resume;   // left open when the app last stopped, until the first reading says whether it goes on
    private final List<Session> unsaved = new ArrayList<Session>();

    /** false while the head unit's clock isn't set: nothing can be logged with a right time yet */
    public static boolean clockSet(long now) {
        return now >= CLOCK_SET;
    }

    /** a charge nobody saw, found and logged by the last update(); once */
    public Session missed() {
        Session s = missed;
        missed = null;
        return s;
    }

    /** last.txt: time, level, plugged, pack size, odometer, then base's time, level and odometer */
    private void load() {
        if (loaded) return;
        loaded = true;
        String l = store.read(LAST);
        if (l == null) return;
        String[] p = l.trim().split(",");
        try {
            float cap = Float.parseFloat(p[3]);
            last = new Mark(Long.parseLong(p[0]), Float.parseFloat(p[1]), cap, p.length > 4 ? Float.parseFloat(p[4]) : Float.NaN);
            if (!(last.soc > 0)) { last = null; return; }   // read while the car was asleep (before 0.1.2)
            base = p.length > 7 ? new Mark(Long.parseLong(p[5]), Float.parseFloat(p[6]), cap, Float.parseFloat(p[7])) : last;
            if (!(base.soc > 0)) base = last;
        } catch (RuntimeException e) {
            last = base = null;   // from a version before 0.1.1 it's shorter; damaged: start over
        }
    }

    private void saveLast(Snapshot s) {
        int plug = s.plugged ? 1 : 0;
        boolean same = lastSaved != 0 && s.time - lastSaved < 30000 && s.time >= lastSaved && plug == lastPlug && last != null && last.soc == s.soc;
        float cap = capacity(s), odo = Float.isNaN(s.odoKm) && last != null ? last.odo : s.odoKm;   // a missed odometer reading isn't a move
        last = new Mark(s.time, s.soc, cap, odo);
        if (same) return;
        lastSaved = s.time;
        lastPlug = plug;
        store.write(LAST, s.time + "," + s.soc + "," + plug + "," + cap + "," + odo + "," + base.time + "," + base.soc + "," + base.odo);
    }

    /** false for a level far from the last one until a second reading agrees (20 s for a drop) */
    private boolean believed(Snapshot s) {
        if (last == null || Math.abs(s.soc - last.soc) <= JUMP) { jump = Float.NaN; return true; }
        if (!(Math.abs(s.soc - jump) <= 1) || s.time < jumpAt) { jump = s.soc; jumpAt = s.time; return false; }
        if (s.time - jumpAt < (s.soc < last.soc ? 20000 : 3000)) return false;
        jump = Float.NaN;
        return true;
    }

    /**
     * Finds a charge no session has, from the level alone. Charging now: the new session starts
     * where the level began to rise. A session still open: takes the rise. After a gap (head unit
     * off or asleep): logged as "away" once unplugged. No gap, but plugged in, or up by BLIND_RISE while parked:
     * the car charges without saying so; watched as a session from its rise on.
     */
    private void find(Snapshot s, boolean live) {
        long gap = last == null ? 0 : s.time < last.time ? Long.MAX_VALUE : s.time - last.time;   // clock put back: unknown, long
        if (last != null && (gap >= GAP_MS || (gap >= GAP_PARKED_MS && last.parked(s.odoKm)))) {
            ref = base.moved(s.odoKm) ? last : base;
            refSince = s.time;
            refOdo = s.odoKm;
        }
        if (ref != null && (s.time - refSince > SETTLE_MS || s.time < refSince || Math.abs(s.odoKm - refOdo) > MOVED_KM)) ref = null;
        boolean parked = base != null && base.parked(s.odoKm);
        Mark from = ref != null ? ref : parked ? base : null;
        if (from == null) return;
        float rise = s.soc - from.soc;
        if (open != null) {
            if (!live && s.soc > open.soc1 && (ref != null || s.plugged || blind || (parked && !s.carOn))) {   // went on charging unseen
                open.end = s.time;
                open.soc1 = s.soc;
                open.estimated = true;
                price(open, s.time, capacity(s));
                store.write(OPEN, open.csv());
                ref = null;
            }
            if (live) ref = null;   // update() carries on with it
            return;
        }
        if (live ? rise < 0.5f : rise < (ref != null || s.plugged ? 1f : BLIND_RISE)) return;
        if (!live && ref == null && !s.plugged && s.carOn) return;
        Session a = rise(from, s);
        if (live || ref == null || s.plugged) {   // still plugged in: may go on, one session for all of it
            if (!live && ref != null) missed = a;
            a.kind = s.state == Snapshot.State.DC || s.fast ? "dc" : "ac";
            a.place = place;
            if ("dc".equals(a.kind)) finish(a, a.kwh > 0 ? a.kwh / (a.soc1 - a.soc0) * 100 : capacity(s));   // at the DC rate, now that it's known
            a.estimated = !live;
            a.lastSoc = s.soc;
            a.lastAt = s.time;
            open = a;
            blind = !live && !s.plugged;
            lastSample = Long.MIN_VALUE / 2;
            store.write(OPEN, open.csv());
        } else {
            log(a);
            missed = a;
            base = new Mark(s.time, s.soc, capacity(s), s.odoKm);
        }
        ref = null;
    }

    /** a session for the rise from m to now, not logged */
    private Session rise(Mark m, Snapshot now) {
        Session s = new Session();
        s.start = Math.min(m.time, now.time); s.end = now.time; s.kind = "away"; s.estimated = true;
        s.soc0 = m.soc; s.soc1 = now.soc;
        s.odoKm = now.odoKm;
        s.outC = now.outsideC;
        s.where = where;   // where the car is parked now: where it charged
        takePrices(s, s.start / 2 + s.end / 2);   // over the day the season changes: the one most of it was in
        finish(s, Float.isNaN(m.cap) ? Decoder.DEFAULT_CAPACITY_KWH : m.cap);
        return s;
    }

    /** the lowest level since the car stopped; everything up to now is accounted for while a session runs */
    private void rebase(Snapshot s) {
        boolean driving = s.carOn && !s.plugged;   // READY: the level can rise by regen
        if (base == null || open != null || driving || base.moved(s.odoKm) || s.soc <= base.soc) {
            base = new Mark(s.time, s.soc, capacity(s), Float.isNaN(s.odoKm) && base != null ? base.odo : s.odoKm);
        } else if (Float.isNaN(base.odo)) base.odo = s.odoKm;
    }

    /** into sessions.csv, checked; kept and tried again if it didn't get there (storage full, ...) */
    private boolean log(Session s) {
        String line = s.csv();
        store.append(LOG, line);
        reload();
        String all = store.read(LOG);
        boolean ok = all != null && all.contains(line);
        if (!ok) { unsaved.add(s); return false; }
        usualFull = -1;
        trimSamples();
        return true;
    }

    private void retry() {
        if (unsaved.isEmpty()) return;
        List<Session> again = new ArrayList<Session>(unsaved);
        unsaved.clear();
        for (Session s : again) log(s);
    }

    /**
     * On start-up, before the first update(): a session that was still open when the app last
     * stopped (the head unit went off while charging, or within PAUSE_MS of charging stopping),
     * or null. The first reading decides (carryOn): the same charge goes on, or it's logged as of
     * its last saved sample. Its file stays until then, so a power cut in between can't lose it;
     * one that got into the log already isn't logged twice.
     */
    public Session recover() {
        String line = store.read(OPEN);
        if (line == null) return null;
        Session s = null;
        try { s = Session.parse(line.trim()); } catch (RuntimeException ignored) { }
        if (s == null) { store.delete(OPEN); return null; }
        for (Session h : history()) if (h.start == s.start) { store.delete(OPEN); return null; }
        return resume = s;
    }

    /** the time-of-use hours of the place a recovered session was at (they aren't saved with it) */
    public void resumePrices(ChargePlan p) {
        if (resume == null || p == null) return;
        ChargePlan q = p.pricedAt(resume.end);
        resumeHours(q.tou);
        // a price the owner gave stays when the season changes
        boolean its = Float.isNaN(q.rate) ? Float.isNaN(resume.rate) : Math.abs(q.rate - resume.rate) < 0.0006f;
        if (p.winter.on && its && !resume.ownPrice()) resume.season = p.winter.at(resume.end) ? 2 : 1;
    }
    public void resumeHours(TimeOfUse t) {
        if (resume != null && t != null && t.on && !Float.isNaN(resume.touRate)) resume.tou = t.copy();
    }

    /**
     * The first reading after a start with a session left open: still plugged in, not moved, no
     * lower level and the same kind is the same charge, so it goes on, with whatever went in
     * while the head unit was off (it used to be logged there and a new one begun, so the
     * Charging page counted from 0 again, 2026-12-24). Otherwise it ends as it was, and what
     * charged after it is found by find(). Returns it if it ended.
     */
    private Session carryOn(Snapshot s, boolean live) {
        Session r = resume;
        resume = null;
        boolean same = (live || s.plugged) && s.time >= r.end && s.soc >= r.soc1 - 1
            && !(Math.abs(s.odoKm - r.odoKm) > MOVED_KM)
            && (!live || r.kind.equals(s.state == Snapshot.State.DC ? "dc" : "ac"));
        open = r;
        if (!same) return close();
        r.resumed = true;
        r.lastSoc = r.soc1;
        r.lastAt = r.end;
        r.battCost = r.wallKwh > 0 && r.kwh > 0 ? r.cost * r.kwh / r.wallKwh : r.cost;
        r.touCost = Float.isNaN(r.touRate) ? 0 : r.touKwh * r.touRate;
        lastSample = Long.MIN_VALUE / 2;
        return null;
    }

    public Sessions(Store store) {
        this.store = store;
    }

    public Session current() {
        return open;
    }

    /**
     * Called with every snapshot while the app runs. Returns a session that just ended
     * (to show or log), or null.
     */
    public Session update(Snapshot s) {
        retry();
        if (Float.isNaN(s.soc)) return null;   // nothing to go by; also no reason to end a session
        load();
        if (!believed(s)) return null;
        Session ended = null;
        boolean live = s.state == Snapshot.State.AC || s.state == Snapshot.State.DC;
        if (resume != null) ended = carryOn(s, live);
        if (open != null && (live && !open.kind.equals(s.state == Snapshot.State.DC ? "dc" : "ac")   // AC to DC: a new one
            || Math.abs(s.odoKm - open.odoKm) > MOVED_KM)) ended = close();                             // driven since: another charge
        find(s, live);
        if (open != null && !where.isEmpty() && !where.equals(open.where)) moveTo(s);
        if (live) {
            blind = false;
            if (open == null) {
                open = new Session();
                open.start = s.time;
                open.kind = s.state == Snapshot.State.DC ? "dc" : "ac";
                open.soc0 = s.soc;
                open.range0 = s.rangeKm;
                open.odoKm = s.odoKm;
                open.outC = s.outsideC;
                open.place = place;
                open.where = where;
                takePrices(open, s.time);
                lastSample = Long.MIN_VALUE / 2;
            }
            if (Math.abs(s.time - lastSample) >= SAMPLE_EVERY) {
                lastSample = s.time;
                store.append(open.samplesFile(), s.time + "," + s.soc + "," + (Float.isNaN(s.powerKw) ? "" : String.format(Locale.US, "%.1f", s.powerKw)));
                save = true;
            }
            if (open.soc1 != s.soc) save = true;   // on disk at every step: a restart then loses none of it
            open.end = s.time;
            open.soc1 = s.soc;
            if (!Float.isNaN(s.rangeKm)) { open.range1 = s.rangeKm; if (Float.isNaN(open.range0) && !open.resumed) open.range0 = s.rangeKm; }
            if (!Float.isNaN(s.powerKw) && (Float.isNaN(open.peakKw) || s.powerKw > open.peakKw)) open.peakKw = s.powerKw;
            boolean ac = s.state == Snapshot.State.AC && !s.powerEstimated;
            float w = wall.add(open.start, s.time, s.soc, ac ? s.powerKw : Float.NaN);
            if (!Float.isNaN(w)) open.wallFull = w;   // else what was measured before a restart stays
            if (open.season > 0 && where.equals(open.where)) {   // over midnight into the other season: its prices from there on
                long t = open.lastAt > 0 ? open.lastAt / 2 + s.time / 2 : s.time;   // after a pause, the season most of it was in
                if (season(t) > 0 && season(t) != open.season) takePrices(open, t);
            }
            price(open, s.time, capacity(s));
            open.shown = added.add(open.start, s.time, ac ? s.powerKw / lossFactor(open, capacity(s)) : s.powerKw, open.kwh, capacity(s));
            if (save) { store.write(OPEN, open.csv()); save = false; }
        } else {
            added.pause();
            if (open != null) open.shown = Math.max(open.shown, open.kwh);   // a last step seen just as it stopped (find)
        }
        if (!live && open != null && ended(s)) {
            ended = close();
            base = null;   // all of it is in that session: from here on it's a new start
        }
        rebase(s);
        saveLast(s);
        return ended;
    }

    /** where the car is became known after the session began (no GPS at first): its place and price, from the start */
    private void moveTo(Snapshot s) {
        open.where = where;
        open.hourly = Float.NaN;
        open.touKwh = open.freeKwh = open.touCost = 0;
        open.touMixed = false;
        open.touRate = Float.NaN;
        takePrices(open, open.start / 2 + open.end / 2);
        finish(open, capacity(s));
        open.touCost = Float.isNaN(open.touRate) ? 0 : open.touKwh * open.touRate;
        open.lastSoc = open.soc1;
        open.lastAt = open.end;
        store.write(OPEN, open.csv());
    }

    /**
     * Unplugged, or paused longer than PAUSE_MS. The plug not read at all isn't unplugged; a
     * session with no plug read from the start ends when the car moves or the level stays put.
     */
    private boolean ended(Snapshot s) {
        if (s.time < open.end || s.time - open.end >= PAUSE_MS) return true;
        if (blind) return s.carOn || (base != null && base.moved(s.odoKm));
        return !s.plugged && s.raw.get("STD_CHA") != null;
    }

    /** ends an open session (the app is stopping, or charging stopped) and logs it */
    public Session close() {
        Session s = open;
        open = null;
        blind = false;
        if (s != null && s.soc1 - s.soc0 >= 0.5f) {
            if (log(s)) store.delete(OPEN);   // in this order: a power cut in between can't lose it
            return s;
        }
        store.delete(OPEN);
        if (s != null) store.delete(s.samplesFile());
        return null;
    }

    /** samples of a session: { time, battery %, kW (NaN if unknown) } */
    public List<float[]> samples(Session s) {
        List<float[]> out = new ArrayList<float[]>();
        String all = store.read(s.samplesFile());
        if (all == null) return out;
        for (String l : all.split("\n")) {
            String[] p = l.trim().split(",", -1);
            if (p.length < 3) continue;
            try {
                out.add(new float[] { (Long.parseLong(p[0]) - s.start) / 60000f, Float.parseFloat(p[1]), p[2].isEmpty() ? Float.NaN : Float.parseFloat(p[2]) });
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    private void trimSamples() {
        List<Session> h = history();
        for (int i = 0; i < h.size() - KEEP_SAMPLES; i++) store.delete(h.get(i).samplesFile());
    }

    /** takes out "charged while off" sessions from exactly 0 %: the car was asleep and read 0 (0.1.1 and test builds); how many */
    public int dropFromZero() {
        String all = store.read(LOG);
        if (all == null) return 0;
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (String l : all.split("\n")) {
            String[] p = l.split(",", -1);
            if (p.length > 4 && p[2].equals("away") && p[3].equals("0.0")) { n++; continue; }
            if (!l.isEmpty()) b.append(l).append('\n');
        }
        if (n > 0) { store.write(LOG, b.toString()); reload(); }
        return n;
    }

    /**
     * Multiplies the odometer reading kept with each logged session (CSV column 15) and the
     * open one by f, leaving every other field as written. For the readings logged on a car
     * showing miles before the odometer was read as km (Decoder.odometer): f = 1 / 1.609344.
     * Returns how many were changed.
     */
    public int scaleOdometer(float f) {
        int n = 0;
        for (String file : new String[] { LOG, OPEN }) {
            String all = store.read(file);
            if (all == null || all.isEmpty()) continue;
            String[] lines = all.split("\n", -1);   // -1 keeps the trailing empty piece: same line endings back
            for (int k = 0; k < lines.length; k++) {
                String[] p = lines[k].split(",", -1);
                if (p.length <= 14 || p[14].trim().isEmpty()) continue;
                try {
                    p[14] = String.format(Locale.US, "%.1f", Float.parseFloat(p[14].trim()) * f);
                } catch (NumberFormatException e) {
                    continue;
                }
                StringBuilder l = new StringBuilder();
                for (int i = 0; i < p.length; i++) { if (i > 0) l.append(','); l.append(p[i]); }
                lines[k] = l.toString();
                n++;
            }
            StringBuilder b = new StringBuilder();
            for (int k = 0; k < lines.length; k++) { if (k > 0) b.append('\n'); b.append(lines[k]); }
            String out = b.toString();
            store.write(file, out);
            reload();
        }
        if (open != null && !Float.isNaN(open.odoKm)) open.odoKm *= f;
        return n;
    }

    /** every logged session, oldest first. Kept in memory: the Energy page asks with every frame. The sessions in it are only to be read */
    public List<Session> history() {
        int v;
        synchronized (kept) {
            if (keptIs) return new ArrayList<Session>(kept);
            v = version;
        }
        List<Session> out = parse();
        synchronized (kept) {
            if (v == version) { kept.clear(); kept.addAll(out); keptIs = true; }   // not when it was written to meanwhile
        }
        return out;
    }

    private final List<Session> kept = new ArrayList<Session>();
    private boolean keptIs;
    private int version;

    /** the log was written: read it again. For whoever writes it from outside too (a restored backup) */
    public void reload() {
        synchronized (kept) { version++; keptIs = false; kept.clear(); }
    }

    private List<Session> parse() {
        List<Session> out = new ArrayList<Session>();
        String all = store.read(LOG);
        if (all == null) return out;
        for (String l : all.split("\n")) {
            Session s = Session.parse(l.trim());
            if (s != null) out.add(s);
        }
        return out;
    }

    /**
     * A session the car charged while off (no samples): energy from the level change, and with
     * time-of-use hours, split by the share of the time between the two readings that was in
     * them (an estimate, like the session itself).
     */
    private void finish(Session s, float cap) {
        s.kwh = Math.max(0, (s.soc1 - s.soc0) / 100f * cap);
        if (s.tou != null) {
            float[] w = s.tou.shares(s.start, s.end);
            s.touKwh = s.kwh * w[0]; s.touRate = w[1]; s.freeKwh = s.kwh * w[2]; s.touMixed = w[3] > 0;
            s.battCost = s.touKwh * s.touRate + (s.kwh - s.touKwh) * rateFor(s);
        } else {
            s.battCost = s.kwh * rateFor(s);
        }
        losses(s, cap);
    }

    /**
     * What came from the wall, and the cost for that: on AC the car's charger and the car itself
     * use some of it, and the owner pays for it too. By the session's own measurement, else what
     * earlier ones measured, else Wall.USUAL. DC is metered after the charger's own losses: left as it is.
     */
    private void losses(Session s, float cap) {
        float h = (s.end - s.start) / 3600000f;
        boolean dc = "dc".equals(s.kind) || ("away".equals(s.kind) && s.kwh > Wall.AC_MAX_KW * h);   // too fast for AC
        if (dc || !(cap > 0)) { s.wallKwh = Float.NaN; s.cost = paid(s, s.battCost); return; }
        if (!(s.wallFull >= 0.95f * cap && s.wallFull <= Wall.MAX * cap)) s.wallFull = Float.NaN;   // less than the battery gained: a bad reading
        float f = lossFactor(s, cap);
        s.wallKwh = s.kwh * f;
        s.cost = paid(s, s.battCost * f);
    }

    private static float paid(Session s, float cost) { return !Float.isNaN(s.total) ? s.total : !Float.isNaN(s.hourly) ? s.hourly * s.hours() : cost; }

    /** a charge by its start: the one running, or from the log; null: not there */
    public Session find(long start) {
        if (open != null && open.start == start) return open;
        for (Session s : parse()) if (s.start == start) return s;   // one of its own: price() writes in it
        return null;
    }

    /** the average price paid for a kWh, over the last charges up to this much energy; NaN: nothing to go by */
    public static float paid(List<Session> l, float upTo) {
        float kwh = 0, cost = 0;
        for (int i = l.size() - 1; i >= 0 && kwh < upTo; i--) if (l.get(i).kwh > 0 && !Float.isNaN(l.get(i).cost)) { kwh += l.get(i).paidKwh(); cost += l.get(i).cost; }
        return kwh > 0 ? cost / kwh : Float.NaN;
    }

    /**
     * What the owner says a charge cost: a price per kWh, the total or a price an hour (the others NaN). It takes the place of the place's price and
     * hours. A charge that's running goes on at that price; one from the log is written over in it. Returns it, null: not there.
     */
    public Session price(long start, float rate, float total) { return price(start, rate, total, Float.NaN); }
    public Session price(long start, float rate, float total, float hourly) {
        Session s = find(start);
        if (s == null) return null;
        s.rate = rate; s.total = total; s.hourly = hourly;
        s.season = 0; s.tou = null; s.touRate = Float.NaN; s.touKwh = s.freeKwh = s.touCost = 0; s.touMixed = false;
        s.battCost = s.kwh * rateFor(s);
        s.cost = paid(s, s.wallKwh > 0 && s.kwh > 0 ? s.battCost * s.wallKwh / s.kwh : s.battCost);
        if (s == open) { store.write(OPEN, s.csv()); return s; }
        StringBuilder b = new StringBuilder();
        String all = store.read(LOG);
        for (String l : all.split("\n")) if (!l.isEmpty()) b.append(l.startsWith(start + ",") ? s.csv() : l).append('\n');
        store.write(LOG, b.toString());
        reload();
        return s;
    }

    /** AC: kWh from the wall for each kWh the battery gains */
    private float lossFactor(Session s, float cap) {
        boolean own = !Float.isNaN(s.wallFull);
        float full = own ? s.wallFull : usual();
        return full > 0 ? Math.max(1, Math.min(own ? Wall.MAX : Wall.MAX_USUAL, full / cap)) : Wall.USUAL;
    }

    /** the middle of what the last sessions measured (Session.wallFull), 0 if none did */
    private float usual() {
        if (usualFull < 0) usualFull = Wall.usual(history());
        return usualFull;
    }

    /**
     * A session watched live: each rise in the battery level is priced at the rate of the time
     * it went in (the time-of-use hours' rate inside them, the session's rate outside), so a
     * charge from the afternoon into the evening is split. Energy as before: level change x
     * pack size. A rise with no readings for GAP_PRICE_MS (the head unit was off) is split by
     * the share of that time in each of the hours, as finish() does.
     */
    private void price(Session s, long now, float cap) {
        if (Float.isNaN(s.lastSoc)) { s.lastSoc = s.soc0; s.lastAt = now; s.battCost = 0; s.touKwh = 0; s.touCost = 0; s.freeKwh = 0; s.touMixed = false; }
        float d = s.soc1 - s.lastSoc;
        if (d > 0) {
            float e = d / 100f * cap;
            boolean gap = s.tou != null && now - s.lastAt >= GAP_PRICE_MS;
            TimeOfUse in = s.tou == null || gap ? null : s.tou.at(now);
            float[] w = gap ? s.tou.shares(s.lastAt, now) : null;
            if (gap && w[0] > 0) {
                float k = e * w[0];
                if (s.touKwh <= 0) s.touRate = w[1];
                else if (s.touRate != w[1]) s.touMixed = true;
                if (w[3] > 0) s.touMixed = true;
                s.touKwh += k; s.touCost += k * w[1]; s.freeKwh += e * w[2];
                if (s.touMixed) s.touRate = s.touCost / s.touKwh;
                s.battCost += k * w[1] + (e - k) * rateFor(s);
            } else if (in != null) {
                if (s.touKwh <= 0) s.touRate = in.rate;
                else if (s.touRate != in.rate) s.touMixed = true;
                s.touKwh += e; s.touCost += e * in.rate;
                if (in.rate <= 0) s.freeKwh += e;
                if (s.touMixed) s.touRate = s.touCost / s.touKwh;
            }
            if (!(gap && w[0] > 0)) s.battCost += e * (in != null ? in.rate : rateFor(s));
            s.lastSoc = s.soc1;
        }
        s.lastAt = now;
        s.kwh = Math.max(0, (s.soc1 - s.soc0) / 100f * cap);
        losses(s, cap);
    }

    /** this calendar month (local time) so far: { kWh, cost, kWh in free time-of-use hours } */
    public float[] month(long now) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(now);
        int m = c.get(java.util.Calendar.MONTH), y = c.get(java.util.Calendar.YEAR);
        float kwh = 0, cost = 0, free = 0;
        for (Session x : history()) {
            c.setTimeInMillis(x.end);
            if (c.get(java.util.Calendar.MONTH) != m || c.get(java.util.Calendar.YEAR) != y) continue;
            kwh += x.kwh; cost += x.cost;
            free += x.freeKwh;
        }
        return new float[] { kwh, cost, free };
    }

    /** the session's own rate (its place's), else the DC rate for fast charging and the AC rate otherwise */
    public float rateFor(Session s) {
        if (!Float.isNaN(s.rate)) return s.rate;
        return "dc".equals(s.kind) ? publicRate : homeRate;
    }

    /**
     * Driving between two charges: {km, kWh} from session a (earlier) to b. Distance from the
     * odometer, energy from the battery level drop (a's end to b's start) × capacity, so it
     * includes everything the car spent meanwhile (climate, parked). null when it can't be told
     * or doesn't look right (no odometer, under 1 km or a 3-point drop, or outside 1–13 km/kWh,
     * e.g. when a charge in between wasn't logged).
     */
    public static float[] between(Session a, Session b, float capKwh) {
        if (a == null || b == null || Float.isNaN(a.odoKm) || Float.isNaN(b.odoKm)) return null;
        float km = b.odoKm - a.odoKm, drop = a.soc1 - b.soc0;
        if (km < 1 || drop < 3) return null;
        float kwh = drop / 100f * capKwh, per = km / kwh;
        if (per < 1 || per > 13) return null;
        return new float[] { km, kwh };
    }

    /**
     * Driving efficiency by month for the last n months (oldest first), by the month a stretch
     * ended: {km, kWh, outside °C weighted by distance (NaN if none)}. Months start at
     * firstMonth (Calendar YEAR*12+MONTH of the oldest one).
     */
    public static float[][] monthly(List<Session> h, float capKwh, int firstMonth, int n, java.util.TimeZone tz) {
        float[][] m = new float[n][3];
        float[] tKm = new float[n];
        java.util.Calendar k = java.util.Calendar.getInstance(tz);
        for (int i = 1; i < h.size(); i++) {
            Session a = h.get(i - 1), b = h.get(i);
            float[] d = between(a, b, capKwh);
            if (d == null) continue;
            k.setTimeInMillis(b.start);
            int idx = k.get(java.util.Calendar.YEAR) * 12 + k.get(java.util.Calendar.MONTH) - firstMonth;
            if (idx < 0 || idx >= n) continue;
            m[idx][0] += d[0]; m[idx][1] += d[1];
            float t = Float.isNaN(a.outC) ? b.outC : Float.isNaN(b.outC) ? a.outC : (a.outC + b.outC) / 2;
            if (!Float.isNaN(t)) { m[idx][2] += t * d[0]; tKm[idx] += d[0]; }
        }
        for (int i = 0; i < n; i++) m[i][2] = tKm[i] > 0 ? m[i][2] / tKm[i] : Float.NaN;
        return m;
    }

    /** the last stretches between charges, newest first, until at least minKm: {km, kWh, stretches} */
    public static float[] recent(List<Session> h, float capKwh, float minKm) {
        float km = 0, kwh = 0; int n = 0;
        for (int i = h.size() - 1; i > 0 && km < minKm; i--) {
            float[] d = between(h.get(i - 1), h.get(i), capKwh);
            if (d == null) continue;
            km += d[0]; kwh += d[1]; n++;
        }
        return n == 0 ? null : new float[] { km, kwh, n };
    }

    private static float capacity(Snapshot s) {
        return Float.isNaN(s.capacityKwh) ? Decoder.DEFAULT_CAPACITY_KWH : s.capacityKwh;
    }
}
