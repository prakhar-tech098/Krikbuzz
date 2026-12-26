package com.krikbuzz.backend.controller;

import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.match.MatchStatus;
import com.krikbuzz.backend.service.MatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches")
@RequiredArgsConstructor
public class MatchController {

    private final MatchService matchService;
    private final MatchLifecycleService matchLifecycleService;

    @GetMapping
    public List<Match> getAllMatches() {
        return matchService.getAllMatches();
    }

    @GetMapping("/{id}")
    public Match getMatch(@PathVariable String id) {
        return matchService.getMatchById(id);
    }

    @PostMapping("/{id}/simulate")
    public Map<String, String> simulate(@PathVariable String id,
                                        @RequestParam(defaultValue = "T20") MatchFormat format) {
        matchLifecycleService.resetMatchData(id, format);
        return Map.of("status", MatchStatus.UPCOMING.name(), "format", format.name());
    }
}