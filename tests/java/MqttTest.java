package com.nemesis.kilowatch.core;

/** reaches Mqtt's packet builders (package-private) for CoreTest */
public final class MqttTest {
    public static byte[] connect(String id, String u, String p) { return Mqtt.connectPacket(id, u, p, 60); }
    public static byte[] publish(String t, String m, boolean r) { return Mqtt.publishPacket(t, m, r); }
}
