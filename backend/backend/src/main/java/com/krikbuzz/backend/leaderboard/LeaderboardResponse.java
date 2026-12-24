package com.krikbuzz.backend.leaderboard;

import java.util.List;

public record LeaderboardResponse(List<Entry> leaderboard) {

    public record Entry(int rank, Long userId, String name, long points, long correctPredictions) {
    }
}