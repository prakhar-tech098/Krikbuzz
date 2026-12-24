package com.krikbuzz.backend.simulator;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/simulator")
@RequiredArgsConstructor
public class AdminSimulatorController {

    private final BallSimulator simulator;

    @GetMapping
    public Map<String, Object> status() {
        return Map.of(
                "matchId", simulator.matchId(),
                "enabled", simulator.isEnabled(),
                "running", simulator.isRunning(),
                "speed", simulator.getSpeed().name());
    }

    @PostMapping("/speed")
    public Map<String, Object> setSpeed(@RequestParam SimulatorSpeed mode) {
        simulator.setSpeed(mode);
        return status();
    }
}