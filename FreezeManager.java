package dev.anticheat.core;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/** Freezes are defined by an expiry time, so one can never outlive it even if no task runs. */
public final class FreezeManager {
    public static final long MAX_MILLIS = 30_000;

    public record Freeze(UUID uuid, long start, long duration, String reason) {
        public long remaining(long now) { return Math.max(0, start + duration - now); }
    }

    private final Map<UUID, Freeze> active = new ConcurrentHashMap<>();
    private final Map<UUID, Long> nextAutomatic = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private long cooldown;

    public FreezeManager(LongSupplier clock, long cooldownMillis) {
        this.clock = clock;
        this.cooldown = cooldownMillis;
    }

    public void cooldown(long millis) { cooldown = millis; }

    /** @param automatic automatic freezes obey the cooldown; staff freezes do not. */
    public Optional<Freeze> freeze(UUID id, long millis, String reason, boolean automatic) {
        long now = clock.getAsLong();
        if (get(id).isPresent() || millis <= 0) return Optional.empty();
        if (automatic && now < nextAutomatic.getOrDefault(id, 0L)) return Optional.empty();
        Freeze f = new Freeze(id, now, Math.min(millis, MAX_MILLIS), reason);
        active.put(id, f);
        nextAutomatic.put(id, now + f.duration() + cooldown);
        return Optional.of(f);
    }

    public Optional<Freeze> get(UUID id) {
        Freeze f = active.get(id);
        if (f != null && f.remaining(clock.getAsLong()) == 0) {
            active.remove(id, f);
            f = null;
        }
        return Optional.ofNullable(f);
    }

    /** Removes and returns freezes that have expired, so the caller can announce them. */
    public List<Freeze> expire() {
        long now = clock.getAsLong();
        List<Freeze> done = active.values().stream().filter(f -> f.remaining(now) == 0).toList();
        done.forEach(f -> active.remove(f.uuid(), f));
        return done;
    }

    public boolean unfreeze(UUID id) { return active.remove(id) != null; }
    public void clear() { active.clear(); }
}
