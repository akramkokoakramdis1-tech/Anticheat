package dev.anticheat.core;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class CoreTest {
    static int passed;

    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAILED: " + name);
        passed++;
        System.out.println("ok  " + name);
    }

    public static void main(String[] args) throws Exception {
        UUID id = UUID.randomUUID();

        Scoring s = new Scoring(new Scoring.Settings(0.5, 30_000, 50, 75, 90));
        Scoring.Score first = s.flag(id, "reach", 1, 85, 1000);
        check("one hit is LOW", first.severity() == Severity.LOW);
        Scoring.Score last = first;
        for (int i = 1; i < 8; i++) last = s.flag(id, "reach", 1, 85, 1000 + i);
        check("repetition reaches HIGH, not CRITICAL, on one check", last.severity() == Severity.HIGH);
        for (int i = 0; i < 8; i++) last = s.flag(id, "multiaura", 1, 85, 2000 + i);
        check("independent checks corroborate to CRITICAL", last.severity() == Severity.CRITICAL);
        check("VL decays", s.levels(id, 12_000).get("reach") < 4);
        check("decay is not applied twice", s.levels(id, 12_000).get("reach") > 2);
        check("old hits expire", s.flag(id, "reach", 1, 85, 200_000).severity() == Severity.LOW);

        AtomicLong now = new AtomicLong(10_000);
        FreezeManager f = new FreezeManager(now::get, 5000);
        check("freeze starts", f.freeze(id, 2000, "t", true).isPresent());
        check("no stacking", f.freeze(id, 2000, "t", false).isEmpty());
        now.addAndGet(2000);
        check("expires on time without a task", f.get(id).isEmpty());
        check("cooldown blocks loops", f.freeze(id, 2000, "t", true).isEmpty());
        check("staff bypass cooldown", f.freeze(id, 999_999, "t", false).orElseThrow().duration() == FreezeManager.MAX_MILLIS);
        check("manual unfreeze", f.unfreeze(id) && f.get(id).isEmpty());

        check("reach maths", Math.abs(Checks.reach(0, 1.6, 0, 4, 0, 0, 0.3, 1.8) - 3.7) < 1e-9);

        Checks.ClickRate human = new Checks.ClickRate(), bot = new Checks.ClickRate();
        Random r = new Random(1);
        long t1 = 0, t2 = 0;
        boolean humanFlag = false, botFlag = false;
        for (int i = 0; i < 300; i++) {
            humanFlag |= human.click(t1 += 90 + r.nextInt(80), 18, 8).isPresent();
            botFlag |= bot.click(t2 += 100, 18, 8).isPresent();
        }
        check("irregular clicking passes", !humanFlag);
        check("metronomic clicking flags", botFlag);

        Checks.Movement m = new Checks.Movement();
        boolean flagged = false;
        for (int i = 0; i < 200; i++) flagged |= m.speed(0.28, 0.40).isPresent();
        check("normal sprint passes", !flagged);
        check("single burst passes", m.speed(1.5, 0.40).isEmpty());
        for (int i = 0; i < 20; i++) flagged |= m.speed(0.8, 0.40).isPresent();
        check("sustained speed flags", flagged);
        boolean jumpFlag = false, hoverFlag = false;
        double vy = 0.42;
        for (int i = 0; i < 20; i++, vy = (vy - 0.08) * 0.98) jumpFlag |= m.hover(true, vy, 20).isPresent();
        m.reset();
        for (int i = 0; i < 30; i++) hoverFlag |= m.hover(true, 0, 20).isPresent();
        check("vanilla jump passes", !jumpFlag);
        check("hovering flags", hoverFlag);

        Checks.Window w = new Checks.Window();
        w.add(0, 250, "a");
        check("distinct targets counted", w.add(100, 250, "b") == 2);
        check("window slides", w.add(1000, 250, "c") == 1);

        String p = Discord.payload("x\"y", 1, Map.of("Name", "a\nb"));
        check("JSON escaped and mentions disabled", p.contains("x\\\"y") && p.contains("a\\u000ab") && p.contains("\"parse\":[]"));

        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            x.getRequestBody().readAllBytes();
            boolean limit = requests.incrementAndGet() == 1;
            if (limit) x.getResponseHeaders().add("Retry-After", "0.1");
            x.sendResponseHeaders(limit ? 429 : 204, -1);
            x.close();
        });
        server.start();
        try (Discord d = new Discord(System.out::println)) {
            d.send("http://127.0.0.1:" + server.getAddress().getPort() + "/", "t", 1, Map.of("a", "b"));
        }
        server.stop(0);
        check("429 is retried", requests.get() == 2);

        Path db = Files.createTempFile("ac", ".db");
        String url = "jdbc:sqlite:" + db;
        try (Store st = new Store(url, null, null, System.out::println)) {
            st.save(new Detection(id, "Steve", Platform.BEDROCK, "combat", "reach", 3, 40, Severity.LOW,
                    "d=4.1'; DROP TABLE detections;--", 40, 20, "world", 1, 2, 3, "ground", 5));
            st.action(id, "console", "freeze", "test");
        }
        try (Store st = new Store(url, null, null, System.out::println)) {
            var h = st.history(id, 10).join();
            check("evidence survives restart", h.size() == 1 && h.get(0).platform() == Platform.BEDROCK);
        }
        Files.delete(db);
        System.out.println(passed + " checks passed");
    }
}
