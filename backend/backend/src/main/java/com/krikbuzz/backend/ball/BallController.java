package com.krikbuzz.backend.ball;

import com.krikbuzz.backend.match.ScoreboardService;
import com.krikbuzz.backend.service.MatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/matches")
@RequiredArgsConstructor
public class BallController {

    private static final int MAX_LAST = 500;

    public record BallsResponse(List<BallDto> balls) {
    }

    private final BallService ballService;
    private final ScoreboardService scoreboardService;
    private final MatchService matchService;

    @GetMapping("/{id}/balls")
    public BallsResponse getBalls(@PathVariable String id,
                                  @RequestParam(defaultValue = "0") long since,
                                  @RequestParam(required = false) Integer last) {
        matchService.getMatchById(id);

        List<Ball> balls = last != null
                ? ballService.getLastBalls(id, Math.min(Math.max(last, 1), MAX_LAST))
                : ballService.getBallsAfter(id, Math.max(0L, since));

        return new BallsResponse(balls.stream().map(BallDto::from).toList());
    }

    @GetMapping("/{id}/scoreboard")
    public ScoreboardService.Scoreboard getScoreboard(@PathVariable String id) {
        return scoreboardService.getScoreboard(id);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleBadParam(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.badRequest().body(Map.of(
                "status", 400,
                "error", "Bad Request",
                "message", "Invalid value for parameter '" + ex.getName() + "'"));
    }
}