package com.krikbuzz.backend.leaderboard;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.leaderboard.LeaderboardResponse.Entry;
import com.krikbuzz.backend.match.MatchCycleResolver;
import com.krikbuzz.backend.prediction.PredictionRepository;
import com.krikbuzz.backend.prediction.PredictionRepository.LeaderboardRow;
import com.krikbuzz.backend.service.MatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class LeaderboardService {

    private static final Comparator<LeaderboardRow> RANKING = Comparator
            .comparingLong((LeaderboardRow r) -> r.getPoints().longValue()).reversed()
            .thenComparing(Comparator.comparingLong((LeaderboardRow r) -> r.getCorrect().longValue()).reversed())
            .thenComparingLong(LeaderboardRow::getUserId);

    private final PredictionRepository predictionRepository;
    private final MatchService matchService;

    /** The leaderboard of the ACTIVE match cycle only; earlier cycles stay in the database as history. */
    @Transactional(readOnly = true)
    public LeaderboardResponse getLeaderboard(String matchId) {
        Match match = matchService.getMatchById(matchId);
        String cycleId = match.getActiveCycleId() == null ? MatchCycleResolver.NO_CYCLE : match.getActiveCycleId();

        List<LeaderboardRow> rows = predictionRepository.leaderboardRows(cycleId).stream()
                .sorted(RANKING)
                .toList();

        // Competition ranking: equal points and equal correct predictions share a rank (1, 1, 3).
        List<Entry> entries = new ArrayList<>(rows.size());
        int position = 0;
        int rank = 0;
        long previousPoints = -1;
        long previousCorrect = -1;
        for (LeaderboardRow row : rows) {
            position++;
            long points = row.getPoints().longValue();
            long correct = row.getCorrect().longValue();
            if (points != previousPoints || correct != previousCorrect) {
                rank = position;
                previousPoints = points;
                previousCorrect = correct;
            }
            entries.add(new Entry(rank, row.getUserId(), row.getName(), points, correct));
        }
        return new LeaderboardResponse(entries);
    }
}