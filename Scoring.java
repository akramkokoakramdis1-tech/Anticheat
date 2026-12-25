package dev.anticheat.core;

import java.util.*;

/** Violation levels with decay, plus confidence that rises with repetition and independent checks. */
public final class Scoring {
    public record Settings(double decayPerSecond, long windowMillis, int medium, int high, int critical) {}
    public record Score(double vl, int confidence, Severity severity) {}

    private static final class State { double vl; long last; long decayed; int hits; }

    private final Map<UUID, Map<String, State>> players = new HashMap<>();
    private Settings settings;

    public Scoring(Settings settings) { this.settings = settings; }
    public void settings(Settings s) { settings = s; }

    /**
     * @param weight how much VL one hit adds
     * @param cap    the highest confidence this check can reach on its own (heuristics get low caps)
     */
    public Score flag(UUID id, String check, double weight, int cap, long now) {
        Map<String, State> checks = players.computeIfAbsent(id, k -> new HashMap<>());
        State s = checks.computeIfAbsent(check, k -> new State());
        if (s.hits > 0 && now - s.last > settings.windowMillis()) s.hits = 0;
        decay(s, now);
        s.vl += weight;
        s.hits++;
        s.last = now;

        long others = checks.entrySet().stream()
                .filter(e -> !e.getKey().equals(check))
                .filter(e -> now - e.getValue().last <= settings.windowMillis() && e.getValue().hits >= 3)
                .count();
        // One hit is never strong evidence: confidence ramps over the first 8 hits.
        double own = Math.min(cap, cap * Math.min(1.0, s.hits / 8.0));
        int confidence = (int) Math.round(Math.min(99, own + (s.hits >= 3 ? others * 10 : 0)));

        Severity sev = confidence >= settings.critical() ? Severity.CRITICAL
                : confidence >= settings.high() ? Severity.HIGH
                : confidence >= settings.medium() ? Severity.MEDIUM : Severity.LOW;
        return new Score(s.vl, confidence, sev);
    }

    public Map<String, Double> levels(UUID id, long now) {
        Map<String, Double> out = new TreeMap<>();
        players.getOrDefault(id, Map.of()).forEach((k, s) -> {
            decay(s, now);
            out.put(k, s.vl);
        });
        return out;
    }

    private void decay(State s, long now) {
        long from = Math.max(s.last, s.decayed);
        if (from > 0 && now > from) s.vl = Math.max(0, s.vl - settings.decayPerSecond() * (now - from) / 1000.0);
        s.decayed = now;
    }

    public void forget(UUID id) { players.remove(id); }
}
