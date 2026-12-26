package com.krikbuzz.backend.controller;

import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.simulator.BallSimulator;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** /api/health = liveness (process is up). /api/health/ready = readiness (database reachable, demo match active). */
@RestController
@RequestMapping("/api/health")
public class ReadinessController {

    private final JdbcTemplate jdbc;
    private final MatchRepository matchRepository;
    private final BallSimulator simulator;

    public ReadinessController(JdbcTemplate jdbc, MatchRepository matchRepository, BallSimulator simulator) {
        this.jdbc = jdbc;
        this.matchRepository = matchRepository;
        this.simulator = simulator;
    }

    @GetMapping("/ready")
    public ResponseEntity<Map<String, Object>> ready() {
        Map<String, Object> body = new LinkedHashMap<>();
        try {
            jdbc.queryForObject("select 1", Integer.class);
            body.put("database", "up");
        } catch (Exception ex) {
            body.put("status", "down");
            body.put("database", "unreachable");
            return ResponseEntity.status(503).body(body);
        }

        if (simulator.isEnabled()) {
            boolean hasCycle = matchRepository.findById(simulator.matchId())
                    .map(m -> m.getActiveCycleId() != null).orElse(false);
            boolean running = simulator.isRunning();
            body.put("simulator", running ? "running" : "stopped");
            if (!hasCycle || !running) {
                body.put("status", "starting");
                return ResponseEntity.status(503).body(body);
            }
        }
        body.put("status", "ready");
        return ResponseEntity.ok(body);
    }
}