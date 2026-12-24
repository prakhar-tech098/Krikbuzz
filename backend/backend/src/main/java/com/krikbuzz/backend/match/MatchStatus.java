package com.krikbuzz.backend.match;

public enum MatchStatus {
    UPCOMING, LIVE, INNINGS_BREAK, COMPLETED, ABANDONED, NO_RESULT;

    public boolean isFinished() {
        return this == COMPLETED || this == ABANDONED || this == NO_RESULT;
    }

    /** The match state machine. Finished states are terminal. */
    public boolean canTransitionTo(MatchStatus next) {
        return switch (this) {
            case UPCOMING -> next == LIVE || next == ABANDONED || next == NO_RESULT;
            case LIVE -> next == INNINGS_BREAK || next == COMPLETED || next == ABANDONED || next == NO_RESULT;
            case INNINGS_BREAK -> next == LIVE || next == ABANDONED || next == NO_RESULT;
            case COMPLETED, ABANDONED, NO_RESULT -> false;
        };
    }
}