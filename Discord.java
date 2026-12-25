package dev.anticheat.core;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Single background worker with a bounded queue; never blocks the caller. Errors never include the URL. */
public final class Discord implements AutoCloseable {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(200), new ThreadPoolExecutor.DiscardOldestPolicy());
    private final Consumer<String> log;

    public Discord(Consumer<String> log) { this.log = log; }

    public void send(String url, String title, int colour, Map<String, String> fields) {
        if (url == null || url.isBlank()) return;
        String body = payload(title, colour, fields);
        worker.execute(() -> deliver(url, body));
    }

    private void deliver(String url, String body) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
                HttpResponse<Void> res = http.send(req, HttpResponse.BodyHandlers.discarding());
                int code = res.statusCode();
                if (code < 300) return;
                if (code != 429 && code < 500) {
                    log.accept("Discord rejected a message: HTTP " + code);
                    return;
                }
                double wait = res.headers().firstValue("Retry-After").map(Double::parseDouble).orElse((double) attempt);
                Thread.sleep((long) (Math.min(wait, 30) * 1000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.accept("Discord delivery failed: " + e.getClass().getSimpleName());
                try { Thread.sleep(1000L * attempt); } catch (InterruptedException i) { return; }
            }
        }
        log.accept("Discord message dropped after 3 attempts");
    }

    public static String payload(String title, int colour, Map<String, String> fields) {
        StringJoiner f = new StringJoiner(",", "[", "]");
        fields.forEach((k, v) -> f.add("{\"name\":" + json(k) + ",\"value\":" + json(v) + ",\"inline\":true}"));
        return "{\"allowed_mentions\":{\"parse\":[]},\"embeds\":[{\"title\":" + json(title) + ",\"color\":" + colour
                + ",\"timestamp\":\"" + Instant.now() + "\",\"fields\":" + f + "}]}";
    }

    static String json(String s) {
        if (s == null || s.isEmpty()) s = "-";
        if (s.length() > 1000) s = s.substring(0, 1000);
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32) b.append("\\u%04x".formatted((int) c));
            else b.append(c);
        }
        return b.append('"').toString();
    }

    @Override public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS)) worker.shutdownNow();
        } catch (InterruptedException e) {
            worker.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
