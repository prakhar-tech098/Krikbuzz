package com.krikbuzz.backend.deploy;

import com.krikbuzz.backend.controller.HealthController;
import com.krikbuzz.backend.controller.ReadinessController;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.simulator.BallSimulator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReadinessTest {

    private JdbcTemplate jdbc;
    private MatchRepository matches;
    private BallSimulator simulator;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        matches = mock(MatchRepository.class);
        simulator = mock(BallSimulator.class);
        when(simulator.isEnabled()).thenReturn(true);
        when(simulator.isRunning()).thenReturn(true);
        when(simulator.matchId()).thenReturn("demo");
        mvc = MockMvcBuilders.standaloneSetup(new ReadinessController(jdbc, matches, simulator), new HealthController()).build();
    }

    private Match demoWithCycle(String cycle) {
        Match match = Match.builder().id("demo").teamA("India").teamB("Australia").status("LIVE").build();
        match.setActiveCycleId(cycle);
        return match;
    }

    @Test
    void readyWhenTheDatabaseIsUpAndTheDemoMatchIsActive() throws Exception {
        when(jdbc.queryForObject("select 1", Integer.class)).thenReturn(1);
        when(matches.findById("demo")).thenReturn(Optional.of(demoWithCycle("c1")));

        mvc.perform(get("/api/health/ready")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ready")).andExpect(jsonPath("$.database").value("up"));
    }

    @Test
    void notReadyWhenTheDatabaseIsDownButLivenessStaysOk() throws Exception {
        when(jdbc.queryForObject("select 1", Integer.class)).thenThrow(new DataAccessResourceFailureException("down"));

        mvc.perform(get("/api/health/ready")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("down"));
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void notReadyWhileTheDemoMatchHasNoActiveCycleOrTheSimulatorIsStopped() throws Exception {
        when(jdbc.queryForObject("select 1", Integer.class)).thenReturn(1);
        when(matches.findById("demo")).thenReturn(Optional.of(demoWithCycle(null)));
        mvc.perform(get("/api/health/ready")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value("starting"));

        when(matches.findById("demo")).thenReturn(Optional.of(demoWithCycle("c1")));
        when(simulator.isRunning()).thenReturn(false);
        mvc.perform(get("/api/health/ready")).andExpect(status().isServiceUnavailable());
    }
}