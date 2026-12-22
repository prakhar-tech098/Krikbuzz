package com.krikbuzz.backend.service;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import com.krikbuzz.backend.repository.MatchRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class MatchService {

    public static final String DEMO_MATCH_ID = "demo";

    private final MatchRepository matchRepository;

    public List<Match> getAllMatches() {
        return matchRepository.findAll();
    }

    public Match getMatchById(String id) {
        return matchRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Match not found: " + id));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initDemoMatch() {
        if (!matchRepository.existsById(DEMO_MATCH_ID)) {
            matchRepository.save(Match.builder()
                    .id(DEMO_MATCH_ID)
                    .teamA("India")
                    .teamB("Australia")
                    .status("LIVE")
                    .build());
        }
    }
}