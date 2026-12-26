package com.krikbuzz.backend.match;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches/{id}/cycles")
@RequiredArgsConstructor
public class MatchCycleController {

    public record CycleSummary(String matchCycleId, long cycleNumber, boolean active, String format, String status,
                               String teamA, String teamB, String tossWinner, String winner, String result,
                               String playerOfTheMatch, LocalDateTime startedAt, LocalDateTime completedAt) {

        static CycleSummary from(MatchCycle c) {
            return new CycleSummary(c.getId(), c.getCycleNumber(), Boolean.TRUE.equals(c.getActive()),
                    c.getFormat() == null ? null : c.getFormat().name(), c.getStatus(), c.getTeamA(), c.getTeamB(),
                    c.getTossWinner(), c.getWinner(), c.getResult(), c.getPlayerOfTheMatch(),
                    c.getStartedAt(), c.getCompletedAt());
        }
    }

    public record CycleDetail(CycleSummary cycle, List<?> finalScorecard) {
    }

    private final MatchCycleRepository cycleRepository;
    private final ObjectMapper objectMapper;

    @GetMapping
    public Map<String, List<CycleSummary>> list(@PathVariable String id,
                                                @RequestParam(defaultValue = "20") int limit) {
        int size = Math.min(Math.max(limit, 1), 100);
        return Map.of("cycles", cycleRepository.findByMatchIdOrderByCycleNumberDesc(id, PageRequest.of(0, size))
                .stream().map(CycleSummary::from).toList());
    }

    @GetMapping("/{cycleId}")
    public CycleDetail detail(@PathVariable String id, @PathVariable String cycleId) {
        MatchCycle cycle = cycleRepository.findById(cycleId)
                .filter(c -> c.getMatchId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("Match cycle not found: " + cycleId));
        List<?> scorecard = null;
        if (cycle.getFinalScorecard() != null) {
            try {
                scorecard = objectMapper.readValue(cycle.getFinalScorecard(), List.class);
            } catch (JsonProcessingException ignored) {
                // stored snapshot unreadable: return the summary only
            }
        }
        return new CycleDetail(CycleSummary.from(cycle), scorecard);
    }
}