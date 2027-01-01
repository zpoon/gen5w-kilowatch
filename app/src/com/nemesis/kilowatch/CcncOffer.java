package com.nemesis.kilowatch;

import com.nemesis.kilowatch.core.Level;
import android.content.Context;

import com.nemesis.kilowatch.core.ChargeEnd;
import com.nemesis.kilowatch.core.FullCharge;
import com.nemesis.kilowatch.core.Power;
import com.nemesis.kilowatch.core.Precondition;
import com.nemesis.kilowatch.core.Shared;
import com.nemesis.kilowatch.core.Snapshot;

import dev.ccnc.sdk.CcncExtension;

/**
 * What Kilowatch adds to ccNC (2.1.2.1 on): widgets on its Home and in Quick Control, and steps, conditions and triggers in
 * its Automation. CcncExtension is ccNC's own SDK file, as its author gives it out; only ccNC can call this. Everything it does
 * goes through StarKey.answer, with the same checks as Kilowatch's buttons. The charge port's door is one of them (Nick,
 * 2026-12-26): only in Park, and it closes only when unplugged. Never here, as a routine runs without anyone looking: Utility Mode. Never told: places, positions, costs. Ids are kept in owners' layouts and routines: never
 * change or reuse one.
 */
public final class CcncOffer extends CcncExtension {
    static final String CHARGE = "charge", ENERGY = "energy", WARM = "precondition", FULL = "full_charge", SKIP = "skip_tonight", PORT = "charge_port";

    @Override
    protected void onList(Catalog c) {
        c.widget(CHARGE, "EV Charging").widget(ENERGY, "Energy Use")
            .switchAction(WARM, "Precondition Battery")
            .switchAction(FULL, "Full Charge Once")
            .action(SKIP, "Skip Smart Charging Tonight")
            .choiceAction(PORT, "Charge Port", "Open", "Close")   // 0, 1: new ones only after these
            .condition("waiting", "Smart Charging Is Waiting", "Smart Charging Is Not Waiting")
            .condition("limit", "Charge Limit Is Reached", "Charge Limit Is Not Reached")
            .condition("cold", "Battery Is Cold", "Battery Is Not Cold")
            .condition("warming", "Battery Is Being Warmed", "Battery Is Not Being Warmed")
            .condition("full", "Full Charge Is Set", "Full Charge Is Not Set")
            .condition("port_open", "Charge Port Is Open", "Charge Port Is Closed")
            .trigger("charge_finished", "Charge Finished")
            .trigger("charge_short", "Charge Stopped Early");
    }

    /** the last reading, if it's from the last minute */
    private static Snapshot live() {
        Snapshot s = Monitor.latest;
        return s == null || s.asleep || Float.isNaN(s.soc) || Math.abs(System.currentTimeMillis() - s.time) > 60000 ? null : s;
    }

    @Override
    protected Widget onWidget(String id) {
        Context c = getContext();
        Snapshot s = live();
        if (ENERGY.equals(id)) return energy(s).icon(CcncIcon.of(CcncIcon.ENERGY, CcncLook.light(c)));
        if (!CHARGE.equals(id)) return null;
        String[] t = Share.gather(c).card(s, System.currentTimeMillis());
        Widget w = new Widget().value(t[0]).lines(t[1], t[2]).icon(CcncIcon.of(CcncIcon.CHARGE, CcncLook.light(c)));
        if (s == null) return w;
        w.progress(Level.whole(s.soc)).on(s.charging);
        if (!CarWriter.allowed(c)) return w;
        Precondition p = PrecondControl.state;
        boolean port = s.park && !s.plugged;   // three at most: the door before the plug is in, the plan after
        if (port) w.button(PORT, s.portDoor == ChargePort.DOOR_OPEN ? "Close Port" : "Open Port", false);
        // short names: with three buttons, ccNC has room for about 10 letters in each
        if (p.shownOn(s) || p.offered(s) && !s.charging) w.button(WARM, "Warm Up", p.shownOn(s));
        w.button(FULL, "100% Once", fullSet(c));
        if (!port && SmartCharge.holding(c)) w.button(SKIP, "Skip Plan", false);
        return w;
    }

    private static Widget energy(Snapshot s) {
        float[] now = s == null ? null : Power.now(s);
        if (now == null) return new Widget().value(Format.DASH).lines("", "Shows while the car is on");
        float w = s.usingW(), km = Monitor.drives == null ? Float.NaN : Monitor.drives.km(), wh = s.driveWh == null ? Float.NaN : Power.total(s.driveWh);
        String eff = km >= com.nemesis.kilowatch.core.Ride.ENOUGH_KM && wh > 100 ? Format.efficiency(s, km, wh / 1000f) + " this drive" : "";   // as on the Energy page
        String climate = "Climate " + Format.num(now[1] / 1000f, 1) + " kW";
        // short: a tile on Home's app pages has room for about "120 kW", and ccNC cuts off the rest
        float kw = Math.abs(w) / 1000f;
        return new Widget().value(Format.num(kw, kw < 9.95f ? Power.decimals(s) : 0) + " kW").lines(w < 0 ? "Recovering" : eff.isEmpty() ? "" : climate, eff.isEmpty() ? climate : eff);
    }

    private static boolean fullSet(Context c) { FullCharge f = FullChargeControl.get(c); return f.once || f.active(); }

    @Override
    protected boolean onTap(String id, String button) {
        Context c = getContext();
        Snapshot s = live();
        if (button == null || !CHARGE.equals(id)) return false;
        boolean on = WARM.equals(button) ? s == null || !PrecondControl.state.shownOn(s) : PORT.equals(button) ? s == null || s.portDoor != ChargePort.DOOR_OPEN : !fullSet(c);
        StarKey.Answer a = ask(button, on);
        if (a != null) StarKey.say(c, a.kind(), a.say, 1);   // what happened, as the buttons on Kilowatch's own page say it
        widgetChanged(c, CHARGE);
        return a != null && a.code == StarKey.DONE;
    }

    @Override
    protected boolean onAction(String id, int value) {
        StarKey.Answer a = ask(id, PORT.equals(id) ? value == 0 : value != 0);
        if (a != null && a.code != StarKey.DONE) StarKey.say(getContext(), a.kind(), a.say, 1);   // ccNC only says that a step didn't work
        widgetChanged(getContext(), CHARGE);
        return a != null && a.code == StarKey.DONE;
    }

    private StarKey.Answer ask(String id, boolean on) {
        String action = WARM.equals(id) ? StarKey.ACTION : FULL.equals(id) ? StarKey.ACTION_FULL : SKIP.equals(id) ? StarKey.ACTION_SKIP
            : PORT.equals(id) ? StarKey.ACTION_PORT : null;
        if (action == null) return null;
        try { return StarKey.answer(getContext(), action, true, on); }
        catch (Throwable t) { return new StarKey.Answer(false, "Kilowatch: couldn't do that (" + HevSource.root(t) + ")"); }
    }

    @Override
    protected Boolean onCondition(String id) {
        if ("full".equals(id)) return fullSet(getContext());
        Snapshot s = live();
        if (s == null) return null;
        if ("waiting".equals(id)) return Share.gather(getContext()).waits(s, System.currentTimeMillis());
        if ("limit".equals(id)) {
            float to = s.targetForState();
            return to > 0 ? s.soc >= to - 0.5f : null;
        }
        if ("cold".equals(id)) return s.battTempC == Integer.MIN_VALUE ? null : s.battTempC < Precondition.COLD_C;
        if ("port_open".equals(id)) return s.portDoor == 0 ? null : s.portDoor == ChargePort.DOOR_OPEN;
        if ("warming".equals(id)) return PrecondControl.state.shownOn(s);
        return null;
    }

    /** from the monitor, with every sample: ccNC reads a widget again only while it's on the screen */
    static void sampled(Context c, boolean charge) {
        if (charge) widgetChanged(c, CHARGE);
        Snapshot s = Monitor.latest;
        if (s != null && s.carOn) widgetChanged(c, ENERGY);
    }

    /** a charge ended with the cable still in; one stopped by hand starts nothing */
    static void ended(final Context c, ChargeEnd e, boolean stopped) {
        if (stopped) return;
        final String id = e.complete ? "charge_finished" : "charge_short";
        new Thread(new Runnable() { public void run() { fire(c, id); } }, "kilowatch-ccnc").start();
    }
}
