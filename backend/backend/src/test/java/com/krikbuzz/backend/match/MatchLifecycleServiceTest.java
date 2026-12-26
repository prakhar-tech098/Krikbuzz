package com.krikbuzz.backend.match;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.scorecard.ScorecardService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class MatchLifecycleServiceTest {

    @Mock MatchRepository matchRepository;
    @Mock MatchCycleRepository cycleRepository;
    @Mock InningsRepository inningsRepository;
    @Mock BallRepository ballRepository;
    @Mock ApplicationEventPublisher publisher;
    @Mock EntityManager entityManager;
    @Mock ScorecardService scorecardService;
    @Mock TypedQuery<Long> countQuery;

    private MatchLifecycleService service;
    private Match match;
    private final List<Innings> store = new ArrayList<>();
    private final List<MatchCycle> cycles = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new MatchLifecycleService(matchRepository, cycleRepository, inningsRepository, ballRepository,
                publisher, entityManager, scorecardService, new ObjectMapper());
        match = Match.builder().id("demo").teamA("India").teamB("Australia").status("UPCOMING").build();
        match.resetToUpcoming(MatchFormat.T20);

        lenient().when(matchRepository.findByIdForUpdate("demo")).thenReturn(Optional.of(match));

        lenient().when(entityManager.createQuery(anyString(), eq(Long.class))).thenReturn(countQuery);
        lenient().when(countQuery.setParameter(anyString(), any())).thenReturn(countQuery);
        lenient().when(countQuery.getSingleResult()).thenReturn(0L);

        lenient().when(cycleRepository.saveAndFlush(any(MatchCycle.class))).thenAnswer(inv -> {
            MatchCycle c = inv.getArgument(0);
            if (!cycles.contains(c)) cycles.add(c);
            return c;
        });
        lenient().when(cycleRepository.maxCycleNumber("demo")).thenAnswer(inv -> (long) cycles.size());
        lenient().when(cycleRepository.findById(anyString())).thenAnswer(inv -> cycles.stream()
                .filter(c -> c.getId().equals(inv.getArgument(0))).findFirst());
        lenient().when(cycleRepository.findByMatchIdAndActiveTrue("demo")).thenAnswer(inv -> cycles.stream()
                .filter(c -> Boolean.TRUE.equals(c.getActive())).findFirst());

        lenient().when(inningsRepository.save(any(Innings.class))).thenAnswer(inv -> {
            Innings i = inv.getArgument(0);
            store.add(i);
            return i;
        });
        lenient().when(inningsRepository.findByMatchCycleIdOrderByInningsNumberAsc(anyString()))
                .thenAnswer(inv -> store.stream()
                        .filter(i -> i.getMatchCycleId().equals(inv.getArgument(0))).toList());
        lenient().when(inningsRepository.findByMatchCycleIdAndInningsNumber(anyString(), anyInt()))
                .thenAnswer(inv -> store.stream()
                        .filter(i -> i.getMatchCycleId().equals(inv.getArgument(0))
                                && i.getInningsNumber().equals(inv.<Integer>getArgument(1)))
                        .findFirst());

        lenient().when(ballRepository.findByMatchCycleIdAndInningsOrderBySeqAsc(anyString(), anyInt()))
                .thenReturn(List.of());
        lenient().when(scorecardService.getCycleScorecards(any(Match.class), anyString())).thenReturn(List.of());

        service.ensureActiveCycle("demo", MatchFormat.T20);
    }

    private void deliver(int innings, int runs, boolean wicket) {
        Ball ball = Ball.builder().matchId("demo").matchCycleId(match.getActiveCycleId()).innings(innings)
                .runs(runs).extras(0).wicket(wicket).legalDelivery(true).build();
        service.afterDelivery(match, ball);
    }

    private void bowl(int innings, int balls, int runsEach) {
        for (int i = 0; i < balls; i++) {
            deliver(innings, runsEach, false);
        }
    }

    private void playFullMatch() {
        service.startMatch("demo", "India", "BAT");
        bowl(1, 120, 1);
        service.startNextInnings("demo", false);
        bowl(2, 120, 0);
    }

    @Test
    void theFirstCycleIsCreatedAndActive() {
        assertThat(cycles).hasSize(1);
        assertThat(cycles.get(0).getActive()).isTrue();
        assertThat(match.getActiveCycleId()).isEqualTo(cycles.get(0).getId());
        assertThat(match.getCycleNumber()).isEqualTo(1L);
    }

    @Test
    void tossStartsTheMatchAndFirstInnings() {
        service.startMatch("demo", "India", "BOWL");

        assertThat(match.getStatus()).isEqualTo("LIVE");
        assertThat(match.getCurrentInnings()).isEqualTo(1);
        assertThat(store).hasSize(1);
        assertThat(store.get(0).getBattingTeam()).isEqualTo("Australia"); // India won the toss and bowled
        assertThat(store.get(0).getMatchCycleId()).isEqualTo(match.getActiveCycleId());
    }

    @Test
    void firstInningsEndsAtTwentyOversAndSetsTheTarget() {
        service.startMatch("demo", "India", "BAT");
        bowl(1, 119, 1);
        assertThat(match.getStatus()).isEqualTo("LIVE");

        bowl(1, 1, 1);

        assertThat(match.getStatus()).isEqualTo("INNINGS_BREAK");
        assertThat(match.getTarget()).isEqualTo(121);
        assertThat(store.get(0).getCompleted()).isTrue();
        assertThat(store.get(0).getEndReason()).isEqualTo("OVERS_COMPLETE");

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, atLeastOnce()).publishEvent(events.capture());
        assertThat(events.getAllValues()).anyMatch(e -> e instanceof MatchStateChangedEvent m
                && m.event().equals("INNINGS_BREAK"));
    }

    @Test
    void secondInningsStartsWithTheTargetAndNeverCreatesAThirdInnings() {
        service.startMatch("demo", "India", "BAT");
        bowl(1, 120, 1);
        service.startNextInnings("demo", false);

        assertThat(match.getCurrentInnings()).isEqualTo(2);
        assertThat(store.get(1).getBattingTeam()).isEqualTo("Australia");
        assertThat(store.get(1).getTarget()).isEqualTo(121);

        bowl(2, 120, 0);
        assertThat(match.getStatus()).isEqualTo("COMPLETED");
        assertThat(store).hasSize(2);
        assertThatThrownBy(() -> service.startNextInnings("demo", false)).isInstanceOf(ApiException.class);
    }

    @Test
    void chasingSideWinningCompletesTheMatchImmediately() {
        service.startMatch("demo", "India", "BAT");
        bowl(1, 120, 1);
        service.startNextInnings("demo", false);

        bowl(2, 20, 6);
        assertThat(match.getStatus()).isEqualTo("LIVE");
        bowl(2, 1, 6);

        assertThat(match.getStatus()).isEqualTo("COMPLETED");
        assertThat(match.getWinner()).isEqualTo("Australia");
        assertThat(match.getResult()).isEqualTo("Australia won by 10 wickets");
    }

    @Test
    void levelScoresEndInATie() {
        service.startMatch("demo", "India", "BAT");
        bowl(1, 120, 1);
        service.startNextInnings("demo", false);
        bowl(2, 120, 1);

        assertThat(match.getStatus()).isEqualTo("COMPLETED");
        assertThat(match.getWinner()).isNull();
        assertThat(match.getResult()).isEqualTo("Match tied");
    }

    @Test
    void noDeliveriesAreAcceptedBeforeOrAfterTheMatch() {
        assertThatThrownBy(() -> service.assertAcceptingDeliveries(match, 1)).isInstanceOf(ApiException.class);

        playFullMatch();
        assertThatThrownBy(() -> service.assertAcceptingDeliveries(match, 2)).isInstanceOf(ApiException.class);
    }

    @Test
    void illegalTransitionsAreRejected() {
        service.startMatch("demo", "India", "BAT");
        assertThatThrownBy(() -> service.startMatch("demo", "India", "BAT")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.startNextInnings("demo", false)).isInstanceOf(ApiException.class);
    }

    // ---------------- match cycles / automatic restart ----------------

    @Test
    void aFinishedMatchIsArchivedWithItsResultAndFinalScorecard() {
        playFullMatch();

        MatchCycle finished = cycles.get(0);
        assertThat(finished.getStatus()).isEqualTo("COMPLETED");
        assertThat(finished.getResult()).isEqualTo("India won by 120 runs");
        assertThat(finished.getWinner()).isEqualTo("India");
        assertThat(finished.getFinalScorecard()).isEqualTo("[]");
    }

    @Test
    void restartCreatesAFreshCycleAtZeroAndKeepsTheOldOneAsHistory() {
        playFullMatch();
        String oldCycleId = match.getActiveCycleId();

        service.startNewCycle("demo", MatchFormat.T20);

        assertThat(cycles).hasSize(2);
        assertThat(match.getActiveCycleId()).isNotEqualTo(oldCycleId);
        assertThat(match.getCycleNumber()).isEqualTo(2L);
        assertThat(match.getStatus()).isEqualTo("UPCOMING");
        assertThat(match.getCurrentInnings()).isZero();
        assertThat(match.getWinner()).isNull();
        assertThat(match.getResult()).isNull();
        assertThat(match.getTarget()).isNull();

        MatchCycle old = cycles.stream().filter(c -> c.getId().equals(oldCycleId)).findFirst().orElseThrow();
        assertThat(old.getActive()).isFalse();
        assertThat(old.getResult()).isEqualTo("India won by 120 runs");
        assertThat(cycles.stream().filter(c -> Boolean.TRUE.equals(c.getActive()))).hasSize(1);

        // history is untouched: the old innings are still stored under the old cycle
        assertThat(store.stream().filter(i -> i.getMatchCycleId().equals(oldCycleId))).hasSize(2);

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, atLeastOnce()).publishEvent(events.capture());
        assertThat(events.getAllValues()).anyMatch(e -> e instanceof MatchStateChangedEvent m
                && m.event().equals("NEW_MATCH") && m.match().activeCycleId().equals(match.getActiveCycleId()));
    }

    @Test
    void restartIsANoOpWhileAMatchIsRunningSoOnlyOneCycleIsActive() {
        service.startMatch("demo", "India", "BAT");
        String cycleId = match.getActiveCycleId();

        service.startNewCycle("demo", MatchFormat.T20);
        service.startNewCycle("demo", MatchFormat.T20);

        assertThat(cycles).hasSize(1);
        assertThat(match.getActiveCycleId()).isEqualTo(cycleId);
        assertThat(match.getStatus()).isEqualTo("LIVE");
    }

    @Test
    void theNewCycleStartsWithFreshInningsIsolatedFromTheOldOne() {
        playFullMatch();
        String oldCycleId = match.getActiveCycleId();
        service.startNewCycle("demo", MatchFormat.T20);
        String newCycleId = match.getActiveCycleId();

        service.startMatch("demo", "Australia", "BAT");

        assertThat(store.stream().filter(i -> i.getMatchCycleId().equals(newCycleId))).hasSize(1);
        assertThat(store.stream().filter(i -> i.getMatchCycleId().equals(oldCycleId))).hasSize(2);
        assertThat(match.getCurrentInnings()).isEqualTo(1);
        assertThat(store.get(2).getTotalRuns()).isZero();
        assertThat(store.get(2).getWickets()).isZero();
        assertThat(store.get(2).getLegalBalls()).isZero();
        assertThat(store.get(2).getBattingTeam()).isEqualTo("Australia");
    }

    @Test
    void anAbandonedMatchAlsoRestarts() {
        service.startMatch("demo", "India", "BAT");
        service.abandonMatch("demo", false);
        assertThat(match.getStatus()).isEqualTo("ABANDONED");

        service.startNewCycle("demo", MatchFormat.T20);
        assertThat(match.getStatus()).isEqualTo("UPCOMING");
        assertThat(cycles).hasSize(2);
    }

    @Test
    void adminResetArchivesTheRunningMatchAndStartsAFreshCycleInTheChosenFormat() {
        service.startMatch("demo", "India", "BAT");
        bowl(1, 30, 1);
        String oldCycleId = match.getActiveCycleId();

        service.resetMatchData("demo", MatchFormat.ODI);

        MatchCycle old = cycles.stream().filter(c -> c.getId().equals(oldCycleId)).findFirst().orElseThrow();
        assertThat(old.getStatus()).isEqualTo("ABANDONED");
        assertThat(old.getResult()).isEqualTo("Match reset by admin");
        assertThat(old.getActive()).isFalse();

        assertThat(match.getActiveCycleId()).isNotEqualTo(oldCycleId);
        assertThat(match.getFormat()).isEqualTo(MatchFormat.ODI);
        assertThat(match.getOversPerInnings()).isEqualTo(50);
        assertThat(match.getStatus()).isEqualTo("UPCOMING");

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher, atLeastOnce()).publishEvent(events.capture());
        assertThat(events.getAllValues()).anyMatch(e -> e instanceof MatchStateChangedEvent m
                && m.event().equals("MATCH_RESET"));
    }
}