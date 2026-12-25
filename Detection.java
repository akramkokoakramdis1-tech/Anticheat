package dev.anticheat.core;

import java.util.UUID;

/** One scored piece of evidence. */
public record Detection(UUID uuid, String player, Platform platform, String category, String check,
                        double vl, int confidence, Severity severity, String evidence, int ping,
                        double tps, String world, double x, double y, double z, String state, long time) {}
