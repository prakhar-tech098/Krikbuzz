package com.krikbuzz.backend.match;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/matches")
@RequiredArgsConstructor
public class AdminMatchController {

    private final MatchLifecycleService lifecycle;

    @PostMapping("/{id}/abandon")
    public Map<String, String> abandon(@PathVariable String id,
                                       @RequestParam(defaultValue = "false") boolean noResult) {
        lifecycle.abandonMatch(id, noResult);
        return Map.of("status", noResult ? MatchStatus.NO_RESULT.name() : MatchStatus.ABANDONED.name());
    }

    /** Deletes the match's simulated deliveries, innings and predictions and returns it to UPCOMING. */
    @PostMapping("/{id}/reset")
    public Map<String, String> reset(@PathVariable String id,
                                     @RequestParam(defaultValue = "T20") MatchFormat format) {
        lifecycle.resetMatchData(id, format);
        return Map.of("status", MatchStatus.UPCOMING.name(), "format", format.name());
    }
}