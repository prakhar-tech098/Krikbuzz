package com.krikbuzz.backend.match;

import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.ball.BallRepository.InningsTotals;
import com.krikbuzz.backend.service.MatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
@RequiredArgsConstructor
public class ScoreboardService {

    public record Scoreboard(
            String matchId,
            int innings,
            int runs,
            int wickets,
            String overs,
            int legalBalls,
            int extras,
            BigDecimal runRate
    ) {
    }

    private final BallRepository ballRepository;
    private final MatchService matchService;

    @Transactional(readOnly = true)
    public Scoreboard getScoreboard(String matchId) {
        matchService.getMatchById(matchId);

        Integer latest = ballRepository.findMaxInnings(matchId);
        int innings = latest == null ? 1 : latest;

        InningsTotals totals = ballRepository.totals(matchId, innings);
        int batRuns = totals.getBatRuns().intValue();
        int extras = totals.getExtras().intValue();
        int wickets = totals.getWickets().intValue();
        int legalBalls = totals.getLegalBalls().intValue();

        int totalRuns = batRuns + extras;
        String overs = (legalBalls / 6) + "." + (legalBalls % 6);
        BigDecimal runRate = legalBalls == 0
                ? BigDecimal.ZERO.setScale(2)
                : BigDecimal.valueOf(totalRuns * 6L).divide(BigDecimal.valueOf(legalBalls), 2, RoundingMode.HALF_UP);

        return new Scoreboard(matchId, innings, totalRuns, wickets, overs, legalBalls, extras, runRate);
    }
}