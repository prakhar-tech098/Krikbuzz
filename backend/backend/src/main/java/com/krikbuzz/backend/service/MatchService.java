package com.krikbuzz.backend.service;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.repository.MatchRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

@Service
public class MatchService {

    public static final String DEMO_MATCH_ID = "demo";

    private final MatchRepository matchRepository;
    private final MatchFormat demoFormat;

    public MatchService(MatchRepository matchRepository,
                        @Value("${simulator.format:T20}") String demoFormat) {
        this.matchRepository = matchRepository;
        this.demoFormat = MatchFormat.valueOf(demoFormat.trim().toUpperCase(Locale.ROOT));
    }

    public List<Match> getAllMatches() {
        return matchRepository.findAll();
    }

    public Match getMatchById(String id) {
        return matchRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + id));
    }

    /** Creates the demo India vs Australia match (UPCOMING, T20 by default) if it does not exist. */
    @EventListener(ApplicationReadyEvent.class)
    public void initDemoMatch() {
        if (!matchRepository.existsById(DEMO_MATCH_ID)) {
            Match match = Match.builder()
                    .id(DEMO_MATCH_ID)
                    .teamA("India")
                    .teamB("Australia")
                    .status("UPCOMING")
                    .build();
            match.resetToUpcoming(demoFormat);
            matchRepository.save(match);
        }
    }
}