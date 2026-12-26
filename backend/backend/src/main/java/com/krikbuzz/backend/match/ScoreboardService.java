package com.krikbuzz.backend.match;

import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.ball.BallRepository.InningsTotals;
import com.krikbuzz.backend.entity.Match;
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

    /** Scoreboard of the latest innings of the ACTIVE match cycle (0/0 at the start of a new match). */
    @Transactional(readOnly = true)
    public Scoreboard getScoreboard(String matchId) {
        Match match = matchService.getMatchById(matchId);
        String cycleId = match.getActiveCycleId() == null ? MatchCycleResolver.NO_CYCLE : match.getActiveCycleId();

        Integer latest = ballRepository.findMaxInnings(cycleId);
        int innings = latest == null ? 1 : latest;

        InningsTotals totals = ballRepository.totals(cycleId, innings);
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