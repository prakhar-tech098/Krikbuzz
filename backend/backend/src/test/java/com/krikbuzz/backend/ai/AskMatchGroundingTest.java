package com.krikbuzz.backend.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.match.ScoreboardService;
import com.krikbuzz.backend.service.MatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AskMatchGroundingTest {

    private static final String DB_ANSWER = "Top scorer in innings 1: S. Kapoor with 6 runs off 2 balls.";

    @Mock MatchService matchService;
    @Mock ScoreboardService scoreboardService;
    @Mock BallRepository ballRepository;
    @Mock GeminiClient gemini;
    @Mock PlatformTransactionManager transactionManager;

    private AskMatchService service;

    @BeforeEach
    void setUp() {
        service = new AskMatchService(matchService, scoreboardService, ballRepository, gemini,
                new ObjectMapper(), transactionManager);
        Match match = Match.builder().id("demo").teamA("India").teamB("Australia").status("LIVE").build();
        match.setActiveCycleId("c1");
        Ball one = Ball.builder().id(1L).matchId("demo").matchCycleId("c1").seq(1L).innings(1).overNumber(0)
                .ballNumber(1).runs(1).extras(0).wicket(false).batsman("R. Verma").bowler("A. Hughes")
                .commentary("x").legalDelivery(true).build();

        lenient().when(matchService.getMatchById("demo")).thenReturn(match);
        lenient().when(scoreboardService.getScoreboard("demo")).thenReturn(
                new ScoreboardService.Scoreboard("demo", 1, 16, 2, "1.1", 7, 3, new BigDecimal("13.71")));
        lenient().when(ballRepository.batterStats(eq("c1"), eq(1), any(Pageable.class)))
                .thenReturn(List.of(batter("S. Kapoor", 6, 2)));
        lenient().when(ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc("c1", 1)).thenReturn(List.of(one));
    }

    private static BallRepository.BatterRow batter(String name, long runs, long balls) {
        return new BallRepository.BatterRow() {
            public String getBatsman() { return name; }
            public Number getRuns() { return runs; }
            public Number getBalls() { return balls; }
        };
    }

    private void geminiSays(String text) {
        lenient().when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble()))
                .thenReturn(Optional.of(new GeminiClient.Response(text, false)));
    }

    @Test
    void aFabricatedNumberFromGeminiIsReplacedByTheDatabaseAnswer() {
        geminiSays("S. Kapoor has scored 150 runs.");
        assertThat(service.ask("demo", "Who is the top scorer?").answer()).isEqualTo(DB_ANSWER);
    }

    @Test
    void aFabricatedPlayerFromGeminiIsReplacedByTheDatabaseAnswer() {
        geminiSays("Virat Kohli is the top scorer.");
        assertThat(service.ask("demo", "Who is the top scorer?").answer()).isEqualTo(DB_ANSWER);
    }

    @Test
    void aGroundedAnswerPassesThroughUnchanged() {
        geminiSays("S. Kapoor leads with 6 runs off 2 balls.");
        assertThat(service.ask("demo", "Who is the top scorer?").answer())
                .isEqualTo("S. Kapoor leads with 6 runs off 2 balls.");
    }

    @Test
    void whenGeminiIsDownTheDatabaseAnswerIsReturned() {
        lenient().when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble())).thenReturn(Optional.empty());
        assertThat(service.ask("demo", "Who is the top scorer?").answer()).isEqualTo(DB_ANSWER);
    }

    @Test
    void unsupportedQuestionsAreRefusedWithoutCallingGemini() {
        assertThat(service.ask("demo", "Who will win the World Cup?").answer())
                .contains("I can only answer from this match's recorded data");
        verify(gemini, never()).generate(anyString(), anyString(), anyInt(), anyDouble());
    }

    @Nested
    class AnswerGuardRules {

        private static final String FACTS = "{\"teamA\":\"India\",\"innings\":1,\"runs\":16,\"runRate\":13.71,"
                + "\"topScorers\":[{\"name\":\"S. Kapoor\",\"runs\":6,\"ballsFaced\":2}]}";

        @Test
        void numbersAndNamesFoundInTheFactsAreAccepted() {
            assertThat(AnswerGuard.isGrounded("The run rate is 13.71 runs per over.", FACTS)).isTrue();
            assertThat(AnswerGuard.isGrounded("India are 16 runs in innings 1.", FACTS)).isTrue();
            assertThat(AnswerGuard.isGrounded("I can only answer from this match's recorded data.", FACTS)).isTrue();
        }

        @Test
        void anInventedNumberOrPlayerIsRejected() {
            assertThat(AnswerGuard.isGrounded("The run rate is 14.20.", FACTS)).isFalse();
            assertThat(AnswerGuard.isGrounded("V. Kohli scored 6 runs.", FACTS)).isFalse();
            assertThat(AnswerGuard.isGrounded("It is the top score. Virat Kohli leads.", FACTS)).isFalse();
        }

        @Test
        void emptyAnswersAreRejected() {
            assertThat(AnswerGuard.isGrounded("   ", FACTS)).isFalse();
            assertThat(AnswerGuard.isGrounded(null, FACTS)).isFalse();
        }
    }
}