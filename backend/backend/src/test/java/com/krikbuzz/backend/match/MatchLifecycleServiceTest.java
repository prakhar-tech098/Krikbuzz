package com.krikbuzz.backend.match;

import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.repository.MatchRepository;
import jakarta.persistence.EntityManager;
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
    @Mock InningsRepository inningsRepository;
    @Mock BallRepository ballRepository;
    @Mock ApplicationEventPublisher publisher;
    @Mock EntityManager entityManager;

    private MatchLifecycleService service;
    private Match match;
    private final List<Innings> store = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new MatchLifecycleService(matchRepository, inningsRepository, ballRepository, publisher, entityManager);
        match = Match.builder().id("demo").teamA("India").teamB("Australia").status("UPCOMING").build();
        match.resetToUpcoming(MatchFormat.T20);

        lenient().when(matchRepository.findByIdForUpdate("demo")).thenReturn(Optional.of(match));
        lenient().when(inningsRepository.save(any(Innings.class))).thenAnswer(inv -> {
            Innings i = inv.getArgument(0);
            store.add(i);
            return i;
        });
        lenient().when(inningsRepository.findByMatchIdOrderByInningsNumberAsc("demo"))
                .thenAnswer(inv -> new ArrayList<>(store));
        lenient().when(inningsRepository.findByMatchIdAndInningsNumber(eq("demo"), anyInt()))
                .thenAnswer(inv -> store.stream()
                        .filter(i -> i.getInningsNumber().equals(inv.<Integer>getArgument(1))).findFirst());
        lenient().when(ballRepository.findByMatchIdAndInningsOrderBySeqAsc(anyString(), anyInt())).thenReturn(List.of());
    }

    private void deliver(int innings, int runs, boolean wicket) {
        Ball ball = Ball.builder().matchId("demo").innings(innings).runs(runs).extras(0)
                .wicket(wicket).legalDelivery(true).build();
        service.afterDelivery(match, ball);
    }

    private void bowl(int innings, int balls, int runsEach) {
        for (int i = 0; i < balls; i++) {
            deliver(innings, runsEach, false);
        }
    }

    @Test
    void tossStartsTheMatchAndFirstInnings() {
        service.startMatch("demo", "India", "BOWL");

        assertThat(match.getStatus()).isEqualTo("LIVE");
        assertThat(match.getCurrentInnings()).isEqualTo(1);
        assertThat(store).hasSize(1);
        assertThat(store.get(0).getBattingTeam()).isEqualTo("Australia"); // India won the toss and bowled
        assertThat(match.getTossWinner()).isEqualTo("India");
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

        assertThat(match.getStatus()).isEqualTo("LIVE");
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

        bowl(2, 20, 6);            // 120, still short of 121
        assertThat(match.getStatus()).isEqualTo("LIVE");
        bowl(2, 1, 6);             // 126 >= target

        assertThat(match.getStatus()).isEqualTo("COMPLETED");
        assertThat(match.getWinner()).isEqualTo("Australia");
        assertThat(match.getResult()).isEqualTo("Australia won by 10 wickets");
    }

    @Test
    void defendingSideWinsByRuns() {
        service.startMatch("demo", "India", "BAT");
        bowl(1, 120, 1);
        service.startNextInnings("demo", false);
        bowl(2, 120, 0);

        assertThat(match.getStatus()).isEqualTo("COMPLETED");
        assertThat(match.getWinner()).isEqualTo("India");
        assertThat(match.getResult()).isEqualTo("India won by 120 runs");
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

        service.startMatch("demo", "India", "BAT");
        service.assertAcceptingDeliveries(match, 1);
        assertThatThrownBy(() -> service.assertAcceptingDeliveries(match, 2)).isInstanceOf(ApiException.class);

        bowl(1, 120, 1);
        service.startNextInnings("demo", false);
        bowl(2, 120, 0);
        assertThatThrownBy(() -> service.assertAcceptingDeliveries(match, 2)).isInstanceOf(ApiException.class);
    }

    @Test
    void illegalTransitionsAreRejected() {
        service.startMatch("demo", "India", "BAT");
        assertThatThrownBy(() -> service.startMatch("demo", "India", "BAT")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.startNextInnings("demo", false)).isInstanceOf(ApiException.class);
    }
}