import com.nemesis.kilowatch.core.*;
import java.io.File;
import java.nio.file.Files;
import java.util.*;

/** the setup page's files with the app's own code, both ways (tests/test_setup.sh) */
public class SetupTest {
    static int bad;
    static void ok(String what, boolean v) { if (!v) { bad++; System.out.println("FAIL " + what); } }

    static boolean same(int[][] c, String js) {
        String j = c == null ? "null" : Arrays.deepToString(c).replace(" ", "");
        return j.equals(js);
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[1]);
        if (a[0].equals("read")) {
            int plans = 0;
            for (int n = 0; new File(dir, n + ".zip").exists(); n++) {
                Backup b = Backup.read(Files.readAllBytes(new File(dir, n + ".zip").toPath()));
                List<String> want = Files.readAllLines(new File(dir, n + ".txt").toPath());
                ok(n + " places " + b.places(), b.places() == Integer.parseInt(want.get(0)));
                Map<String, Object> m = b.settings.get("plans");
                for (String l : want.subList(1, want.size())) {
                    String[] w = l.split("\t");
                    ChargePlan p = ChargePlan.decode((String) m.get(w[0])), q = ChargePlan.decode(w[1]);
                    ok(n + " " + w[0] + " " + m.get(w[0]), p != null && q != null && p.encode().equals(q.encode()));
                    // what the app writes from it says the same as the page did, number by number
                    ok(n + " " + w[0] + "\n  page " + w[1] + "\n  app  " + p.encode(), norm(p.encode()).equals(norm(w[1])));
                    ok(n + " cheapest " + w[2] + " " + Arrays.deepToString(p.tou.cheapest(Float.isNaN(p.rate) ? 0.17f : p.rate)), same(p.tou.cheapest(Float.isNaN(p.rate) ? 0.17f : p.rate), w[2]));
                    plans++;
                }
                if (n > 0) ok(n + " DC price", Float.valueOf(0.56f).equals(b.settings.get("settings").get("publicRate")));
                if (n > 0) {
                    Map<String, Object> t = b.settings.get("settings");
                    ok(n + " settings " + t, Boolean.TRUE.equals(t.get("smartOn")) && Integer.valueOf(45).equals(t.get("smartFloor")) && Float.valueOf(9.6f).equals(t.get("smartKw"))
                        && "home|x".equals(t.get("mqttHost")) && Boolean.FALSE.equals(t.get("costAsk")) && Boolean.TRUE.equals(t.get("keepConditioning")) && !t.containsKey("plugReminder"));
                    ok(n + " needs " + b.needs, b.needs.equals("0.2.3") && b.newerThan("0.2.2") && !b.newerThan("0.2.3-beta.360") && !b.newerThan("0.3.0") && !b.newerThan("?"));
                } else ok("a plain one needs nothing new: " + b.needs, !b.newerThan("0.2.2"));
                ok(n + " no history", b.count(Sessions.LOG) == 0);
                if (n == 0) ok("presets as they came aren't written", !m.containsKey("preset0") && !m.containsKey("preset1"));
            }
            ok("files read", plans > 500);
            // a line no page or app would write: nothing the car or a screen can't take comes out of it
            ChargePlan p = ChargePlan.decode("Work|140|5|7|9999,-50|60,120|1,5000,1,1,0,0,-1|0,-1,0,0,0,0,-1|500,-74,99999|||-1");
            ok("limits " + p.encode(), p.acLimit == 100 && p.dcLimit == 50 && p.current == -1 && p.weekday == null && p.weekend == null && p.deps[0].minutes == -1 && Double.isNaN(p.lat) && Double.isNaN(p.lon) && p.radius == 1000);
            if (bad == 0) System.out.println("ok   " + plans + " places from the page, as the app reads them");
        } else if (a[0].equals("make")) {
            Random r = new Random(7);
            for (int n = 0; n < 60; n++) {
                Backup b = new Backup();
                b.made = 1767000000000L + n;
                b.version = "0.2.3";
                int count = r.nextInt(8);
                b.set("plans", "placeCount", count);
                for (int i = 0; i < count; i++) b.set("plans", "place" + i, plan(r, "Place \\ " + i));
                b.set("plans", "placeElse", plan(r, "Anywhere else"));
                if (n % 3 == 0) b.set("plans", "preset1", plan(r, "Long trip"));
                b.set("settings", "smartOn", true); b.set("settings", "smartFloor", 40); b.set("settings", "homeRate", 0.17f); b.set("settings", "publicRate", 0.48f);
                b.set("settings", "mqttTopic", "a|b\\c\nd");
                b.files.put(Sessions.LOG, "1766000000000,1766003600000,ac,50.0,80.0,23.2,3.94\n");
                b.files.put("samples-1766000000000.csv", "0,50,7\n");
                Files.write(new File(dir, n + ".zip").toPath(), b.zip());
            }
        } else {
            for (int n = 0; n < 60; n++) {
                Backup x = Backup.read(Files.readAllBytes(new File(dir, n + ".zip").toPath())), y = Backup.read(Files.readAllBytes(new File(dir, n + ".zip.again").toPath()));
                ok(n + " files", x.files.equals(y.files));
                Object rate = ChargePlan.decode(String.valueOf(x.settings.get("plans").get("place0"))) == null ? null : ChargePlan.decode((String) x.settings.get("plans").get("place0")).rate;
                if (rate != null && !((Float) rate).isNaN()) x.set("settings", "homeRate", rate);   // Home's own price goes there too
                ok(n + "\n  " + x.settings + "\n  " + y.settings, norm(x.settings.toString()).equals(norm(y.settings.toString())));
            }
            if (bad == 0) System.out.println("ok   the app's backups through the page and back: nothing lost");
        }
        System.exit(bad == 0 ? 0 : 1);
    }

    /** 0.0 and 0 are the same price */
    static String norm(String s) { return s.replaceAll("(?<=[,|=])(\\d+)\\.0(?=[,;|}:]|$)", "$1"); }

    static TimeOfUse hours(Random r) {
        TimeOfUse t = new TimeOfUse();
        t.on = r.nextBoolean(); t.start = r.nextInt(48) * 30; t.end = r.nextInt(48) * 30; t.rate = r.nextInt(600) / 1000f; t.days[r.nextInt(7)] = false;
        t.holidays = r.nextBoolean() ? 0 : Holidays.CA_USUAL;
        for (int k = r.nextInt(6); k > 0; k--) { TimeOfUse w = t.add(); if (w != null) w.rate = r.nextInt(60) / 100f; }
        return t;
    }

    static String plan(Random r, String name) {
        ChargePlan p = new ChargePlan();
        p.name = name; p.acLimit = 50 + r.nextInt(51); p.dcLimit = 100; p.current = r.nextInt(3);
        if (r.nextBoolean()) { p.weekday = new int[] { 1380, 420 }; p.weekend = new int[] { 0, 1430 }; p.offPeakMode = 2 + r.nextInt(2); }
        if (r.nextBoolean()) for (ChargePlan.Departure d : p.deps) { d.set = true; d.minutes = r.nextInt(144) * 10; d.on = r.nextBoolean(); d.climate = true; d.temp = 2 + r.nextInt(35); d.days[r.nextInt(7)] = true; }
        if (r.nextBoolean()) { p.lat = 12.3456789012; p.lon = -0.00001234; p.radius = 200; }
        if (r.nextInt(3) > 0) p.rate = r.nextInt(500) / 1000f;
        p.tou = hours(r);
        if (r.nextBoolean()) { p.winter.on = true; p.winter.rate = r.nextBoolean() ? Float.NaN : 0.2f; p.winter.tou = hours(r); }
        return p.encode();
    }
}
