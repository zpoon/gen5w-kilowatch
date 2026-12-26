package com.nemesis.kilowatch.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;

/**
 * Just enough MQTT 3.1.1 to publish the car's status to a Home Assistant broker on the
 * home network: connect (optionally with a user name and password), publish retained
 * messages at QoS 0, disconnect. It subscribes to nothing, so nothing can be sent back
 * to the car this way.
 */
public final class Mqtt {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private Socket sock;
    private OutputStream out;

    public void connect(String host, int port, String clientId, String user, String pass) throws IOException {
        sock = new Socket();
        sock.connect(new InetSocketAddress(host, port), 5000);
        sock.setSoTimeout(5000);
        out = sock.getOutputStream();
        out.write(connectPacket(clientId, user, pass, 60));
        out.flush();
        InputStream in = sock.getInputStream();
        byte[] ack = new byte[4];
        int n = 0;
        while (n < 4) { int r = in.read(ack, n, 4 - n); if (r < 0) break; n += r; }
        if (n < 4 || (ack[0] & 0xff) != 0x20) throw new IOException("no CONNACK from the broker");
        if (ack[3] != 0) throw new IOException("broker refused the connection (code " + ack[3] + (ack[3] == 4 || ack[3] == 5 ? ": user name or password" : "") + ")");
    }

    public void publish(String topic, String payload, boolean retain) throws IOException {
        out.write(publishPacket(topic, payload, retain));
        out.flush();
    }

    public void close() {
        try { if (out != null) { out.write(new byte[] { (byte) 0xE0, 0 }); out.flush(); } } catch (IOException ignored) { }
        try { if (sock != null) sock.close(); } catch (IOException ignored) { }
        sock = null; out = null;
    }

    static byte[] connectPacket(String clientId, String user, String pass, int keepAlive) {
        ByteArrayOutputStream v = new ByteArrayOutputStream();
        str(v, "MQTT");
        v.write(4);                                   // protocol level 3.1.1
        int flags = 0x02;                             // clean session
        boolean u = user != null && !user.isEmpty(), p = u && pass != null && !pass.isEmpty();
        if (u) flags |= 0x80;
        if (p) flags |= 0x40;
        v.write(flags);
        v.write(keepAlive >> 8); v.write(keepAlive & 0xff);
        str(v, clientId);
        if (u) str(v, user);
        if (p) str(v, pass);
        return packet(0x10, v.toByteArray());
    }

    static byte[] publishPacket(String topic, String payload, boolean retain) {
        ByteArrayOutputStream v = new ByteArrayOutputStream();
        str(v, topic);
        byte[] b = payload.getBytes(UTF8);
        v.write(b, 0, b.length);
        return packet(0x30 | (retain ? 1 : 0), v.toByteArray());
    }

    private static void str(ByteArrayOutputStream v, String s) {
        byte[] b = s.getBytes(UTF8);
        v.write(b.length >> 8); v.write(b.length & 0xff);
        v.write(b, 0, b.length);
    }

    private static byte[] packet(int type, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(type);
        int len = body.length;
        do {
            int d = len % 128;
            len /= 128;
            o.write(len > 0 ? d | 0x80 : d);
        } while (len > 0);
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    // ---------------------------------------------------------------- Home Assistant discovery

    /** sensors Home Assistant makes from the status topic: { key, name, unit, device class, state class (for its
     *  history graphs; this month's energy also fits its Energy dashboard) } */
    public static final String[][] SENSORS = {
        { "battery", "Battery", "%", "battery", "measurement" },
        { "state", "Charging state", "", "" },
        { "power_kw", "Charging power", "kW", "power", "measurement" },
        { "minutes_left", "Time to limit", "min", "duration" },
        { "limit_ac", "AC charge limit", "%", "" },
        { "limit_dc", "DC charge limit", "%", "" },
        { "range", "Range", "", "distance", "measurement" },
        { "session_kwh", "Energy this session", "kWh", "energy" },
        { "battery_temp_c", "Battery temperature (lowest cell)", "°C", "temperature", "measurement" },
        { "place", "Place", "", "" },
        { "precondition", "Preconditioning", "", "" },
        { "full_charge", "Full charge", "", "" },
        { "month_kwh", "Energy this month", "kWh", "energy", "total_increasing" },
        { "month_cost", "Charging cost this month", "", "" },
        { "month_free_kwh", "Energy in free hours this month", "kWh", "energy" },
        { "odometer", "Odometer", "", "distance", "total_increasing" },
        { "outside_temp_c", "Outside temperature", "°C", "temperature", "measurement" },
        { "efficiency", "Driving efficiency", "", "" },
        { "battery_health", "Battery health", "%", "", "measurement" },
        { "charge_port", "Charge port door", "", "" },
        { "smart_charging", "Smart charging", "", "" },
        { "smart_start", "Smart charging starts", "", "timestamp" },
        { "smart_ready", "Smart charging ready by", "", "timestamp" },
        { "next_trip_to", "Usual next trip", "", "" },
        { "next_trip_battery", "Battery for the usual next trip", "%", "" },
        { "last_drive_end", "Last drive", "", "timestamp" },
        { "last_drive_to", "Last drive to", "", "" },
        { "last_drive_distance", "Last drive distance", "", "distance" },
        { "last_drive_minutes", "Last drive time", "min", "duration" },
        { "last_drive_kwh", "Last drive energy", "kWh", "energy" },
        { "last_drive_efficiency", "Last drive efficiency", "", "" },
        { "last_drive_cost", "Last drive cost", "", "" },
        { "last_drive_vs_usual", "Last drive against usual", "%", "" },
        { "last_drive_driving", "Last drive, from how it was driven", "%", "" },
        { "last_drive_recovered_kwh", "Last drive energy recovered", "kWh", "energy" },
        { "month_drive_distance", "Driven this month", "", "distance", "total_increasing" },
        { "month_drive_kwh", "Driving energy this month", "kWh", "energy" },
    };

    /** the discovery message for one sensor (retained, so Home Assistant keeps it) */
    public static String discovery(String base, String[] s, String rangeUnit) {
        String unit = "distance".equals(s[3]) ? rangeUnit
            : s[0].endsWith("efficiency") ? ("mi".equals(rangeUnit) ? "mi/kWh" : "kWh/100 km") : s[2];
        StringBuilder b = new StringBuilder("{");
        b.append("\"name\":\"").append(s[1]).append("\",");
        b.append("\"unique_id\":\"kilowatch_").append(s[0]).append("\",");
        b.append("\"state_topic\":\"").append(base).append("/status\",");
        // not every message has every value: "unknown" then, not an error in Home Assistant's log
        String v = "value_json.get('" + s[0] + "')";
        b.append("\"value_template\":\"{{ ").append("timestamp".equals(s[3]) ? "as_datetime(" + v + " / 1000) if " + v + " else None" : v).append(" }}\",");
        if (!unit.isEmpty()) b.append("\"unit_of_measurement\":\"").append(unit).append("\",");
        if (!s[3].isEmpty()) b.append("\"device_class\":\"").append(s[3]).append("\",");
        if (s.length > 4) b.append("\"state_class\":\"").append(s[4]).append("\",");
        b.append("\"device\":{\"identifiers\":[\"kilowatch\"],\"name\":\"Kilowatch\",\"manufacturer\":\"Kilowatch\"}");
        return b.append('}').toString();
    }
}
