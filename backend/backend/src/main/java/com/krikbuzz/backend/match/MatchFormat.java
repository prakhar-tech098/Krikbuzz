package com.krikbuzz.backend.match;

public enum MatchFormat {
    T20(20, 2),
    ODI(50, 2),
    TEST(null, 4);

    /** Test time limit: 5 days x 90 overs. Reaching it without a result is a draw. */
    public static final int TEST_MAX_TOTAL_OVERS = 450;

    private final Integer oversPerInnings;
    private final int maxInnings;

    MatchFormat(Integer oversPerInnings, int maxInnings) {
        this.oversPerInnings = oversPerInnings;
        this.maxInnings = maxInnings;
    }

    /** Null for Test cricket (no per-innings over limit). */
    public Integer oversPerInnings() {
        return oversPerInnings;
    }

    public int maxInnings() {
        return maxInnings;
    }

    public boolean isLimitedOvers() {
        return oversPerInnings != null;
    }

    public int ballsPerInnings() {
        return oversPerInnings * 6;
    }
}