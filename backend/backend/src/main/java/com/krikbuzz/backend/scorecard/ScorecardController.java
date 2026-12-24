package com.krikbuzz.backend.scorecard;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Map;

@RestController
@RequestMapping("/api/matches")
@RequiredArgsConstructor
public class ScorecardController {

    private final ScorecardService scorecardService;

    /** Latest innings by default; {@code ?innings=N} shows an earlier one. */
    @GetMapping("/{id}/scorecard")
    public ScorecardResponse getScorecard(@PathVariable String id,
                                          @RequestParam(required = false) Integer innings) {
        return scorecardService.getScorecard(id, innings);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleBadParam(MethodArgumentTypeMismatchException ex) {
        return ResponseEntity.badRequest().body(Map.of(
                "status", 400,
                "error", "Bad Request",
                "message", "Invalid value for parameter '" + ex.getName() + "'"));
    }
}