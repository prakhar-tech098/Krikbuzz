package com.krikbuzz.backend.match;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.repository.MatchRepository;
import org.springframework.stereotype.Component;

/** Maps the public match id (always "demo") to the id of its active match cycle. */
@Component
public class MatchCycleResolver {

    /** Matches no rows; used while a match has no cycle yet. */
    public static final String NO_CYCLE = "-";

    private final MatchRepository matchRepository;

    public MatchCycleResolver(MatchRepository matchRepository) {
        this.matchRepository = matchRepository;
    }

    public String activeCycleId(String matchId) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + matchId));
        return match.getActiveCycleId() == null ? NO_CYCLE : match.getActiveCycleId();
    }
}