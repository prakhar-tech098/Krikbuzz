package com.krikbuzz.backend.simulator;

import java.util.concurrent.ThreadLocalRandom;

/** Timing of the automatic restart after a match finishes. */
public final class RestartPolicy {

    private RestartPolicy() {
    }

    public static long randomDelayMs(long minMs, long maxMs) {
        long max = Math.max(minMs, maxMs);
        return minMs + ThreadLocalRandom.current().nextLong(max - minMs + 1);
    }

    /** The restart is due {@code delayMs} after completion, but never in the past (covers application restarts). */
    public static long dueAt(long completedAtMillis, long nowMillis, long delayMs) {
        return Math.max(completedAtMillis + delayMs, nowMillis);
    }
}