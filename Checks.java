package dev.anticheat.core;

import java.util.*;

/** Server-independent detection maths. One instance of each stateful class per player. */
public final class Checks {
    private Checks() {}

    /** Distance from an eye point to the closest point of a player-sized box standing at (bx,by,bz). */
    public static double reach(double ex, double ey, double ez, double bx, double by, double bz,
                               double halfWidth, double height) {
        double dx = ex - clamp(ex, bx - halfWidth, bx + halfWidth);
        double dy = ey - clamp(ey, by, by + height);
        double dz = ez - clamp(ez, bz - halfWidth, bz + halfWidth);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Where a target was recently, so a high-ping attacker is judged fairly. */
    public static final class History {
        public record Pos(long time, double x, double y, double z) {}
        private final ArrayDeque<Pos> positions = new ArrayDeque<>();

        public void add(long time, double x, double y, double z) {
            positions.addLast(new Pos(time, x, y, z));
            while (positions.peekFirst().time() < time - 2000) positions.removeFirst();
        }

        public List<Pos> since(long time) { return positions.stream().filter(p -> p.time() >= time).toList(); }
    }

    /** Sustained clicking faster, or more regularly, than a threshold. */
    public static final class ClickRate {
        private final ArrayDeque<Long> clicks = new ArrayDeque<>();

        public Optional<String> click(long now, double maxCps, double minStdDevMillis) {
            if (!clicks.isEmpty() && now - clicks.peekLast() > 1000) clicks.clear();
            clicks.addLast(now);
            if (clicks.size() < 30) return Optional.empty();
            double[] gaps = new double[clicks.size() - 1];
            Iterator<Long> it = clicks.iterator();
            long prev = it.next();
            for (int i = 0; it.hasNext(); i++) {
                long next = it.next();
                gaps[i] = next - prev;
                prev = next;
            }
            clicks.clear();
            double mean = Arrays.stream(gaps).average().orElse(0);
            double sd = Math.sqrt(Arrays.stream(gaps).map(g -> (g - mean) * (g - mean)).average().orElse(0));
            double cps = mean <= 0 ? 1000 : 1000 / mean;
            if (cps > maxCps || (cps > 8 && sd < minStdDevMillis))
                return Optional.of("cps=%.1f intervalStdDev=%.1fms".formatted(cps, sd));
            return Optional.empty();
        }
    }

    /** Counts events (or distinct keys) inside a sliding window. */
    public static final class Window {
        private record Hit(long time, Object key) {}
        private final ArrayDeque<Hit> hits = new ArrayDeque<>();

        public int add(long now, long windowMillis, Object key) {
            hits.addLast(new Hit(now, key));
            while (hits.peekFirst().time() <= now - windowMillis) hits.removeFirst();
            return (int) hits.stream().map(Hit::key).distinct().count();
        }

        public void clear() { hits.clear(); }
    }

    /** Ground-profile speed and hover. The caller must reset() whenever any special mechanic applies. */
    public static final class Movement {
        private double excess;
        private int hover;

        /** Horizontal blocks moved this tick against a limit, with a buffer for bursts. */
        public Optional<String> speed(double horizontal, double limit) {
            excess = Math.max(0, excess + horizontal - limit);
            if (excess <= 2.0) return Optional.empty();
            excess = 0;
            return Optional.of("horizontal=%.3f/tick limit=%.3f".formatted(horizontal, limit));
        }

        /** Airborne without falling for too long. Vanilla gravity makes this impossible. */
        public Optional<String> hover(boolean airborne, double dy, int maxTicks) {
            if (!airborne || dy < -0.02) {
                hover = 0;
                return Optional.empty();
            }
            if (++hover <= maxTicks) return Optional.empty();
            hover = 0;
            return Optional.of("airborne without descending for more than " + maxTicks + " moves");
        }

        public void reset() { excess = 0; hover = 0; }
    }
}
