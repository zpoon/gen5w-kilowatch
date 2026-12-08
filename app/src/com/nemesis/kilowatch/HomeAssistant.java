package com.nemesis.kilowatch;

import android.content.Context;
import android.content.SharedPreferences;

import com.nemesis.kilowatch.core.Mqtt;
import com.nemesis.kilowatch.core.Snapshot;

/**
 * Home Assistant over MQTT: publishes the status (retained, so Home Assistant keeps the
 * last values while the head unit is suspended) to <topic>/status, with discovery
 * messages so each value becomes a sensor. Off by default. Publishes only: nothing is
 * subscribed to, so Home Assistant can't change the car through this.
 */
final class HomeAssistant implements Runnable {
    private static HomeAssistant running;
    private final Context app;
    private volatile boolean stop;
    static volatile String state = "off";
    static volatile long lastSent;
    static volatile int lastCount;
    static volatile boolean testNow;

    private HomeAssistant(Context c) { app = c.getApplicationContext(); }

    static synchronized void apply(Context c) {
        SharedPreferences p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        boolean on = p.getBoolean("mqtt", false) && !p.getString("mqttHost", "").isEmpty();
        if (on && running == null) {
            running = new HomeAssistant(c);
            new Thread(running, "kilowatch-mqtt").start();
        } else if (!on && running != null) {
            running.stop = true;
            running = null;
            state = "off";
        }
    }

    @Override
    public void run() {
        Mqtt m = null;
        String sent = null;
        long sentAt = 0;
        boolean discovered = false;
        while (!stop) {
            SharedPreferences p = app.getSharedPreferences("settings", Context.MODE_PRIVATE);
            String base = p.getString("mqttTopic", "kilowatch");
            try {
                if (m == null) {
                    state = "connecting";
                    m = new Mqtt();
                    m.connect(p.getString("mqttHost", ""), p.getInt("mqttPort", 1883), "kilowatch",
                        p.getString("mqttUser", ""), p.getString("mqttPass", ""));
                    discovered = false;
                    state = "connected";
                }
                Snapshot s = Monitor.latest;
                if (!discovered) {
                    String unit = s != null && s.miles ? "mi" : "km";
                    for (String[] x : Mqtt.SENSORS) m.publish("homeassistant/sensor/kilowatch_" + x[0] + "/config", Mqtt.discovery(base, x, unit), true);
                    discovered = true;
                }
                String now = Remote.status();
                boolean changed = sent == null || !now.replaceAll("\"time\":\\d+,", "").equals(sent.replaceAll("\"time\":\\d+,", ""));
                long every = p.getInt("mqttEvery", 60) * 1000L;
                if (testNow || (s != null && changed && System.currentTimeMillis() - sentAt >= Math.min(every, 10000)) || System.currentTimeMillis() - sentAt >= every) {
                    m.publish(base + "/status", now, true);
                    sent = now;
                    sentAt = lastSent = System.currentTimeMillis();
                    lastCount = Mqtt.SENSORS.length;
                    testNow = false;
                    state = "connected";
                }
                Thread.sleep(2000);
            } catch (Exception e) {
                state = "error: " + HevSource.root(e);
                if (m != null) m.close();
                m = null;
                testNow = false;
                try { Thread.sleep(30000); } catch (InterruptedException ignored) { }
            }
        }
        if (m != null) m.close();
    }
}
