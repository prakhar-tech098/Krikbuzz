package com.krikbuzz.backend.leaderboard;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/matches")
@RequiredArgsConstructor
public class LeaderboardController {

    private final LeaderboardService leaderboardService;

    @GetMapping("/{id}/leaderboard")
    public LeaderboardResponse getLeaderboard(@PathVariable String id) {
        return leaderboardService.getLeaderboard(id);
    }
}