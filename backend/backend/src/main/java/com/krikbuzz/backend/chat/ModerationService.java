package com.krikbuzz.backend.chat;

/**
 * Moderation extension point. Day 4 can add an AI-backed implementation
 * (or a composite that delegates to the keyword filter first).
 */
public interface ModerationService {

    record Verdict(boolean allowed, String reason) {

        public static Verdict allow() {
            return new Verdict(true, null);
        }

        public static Verdict reject(String reason) {
            return new Verdict(false, reason);
        }
    }

    Verdict check(String text);
}