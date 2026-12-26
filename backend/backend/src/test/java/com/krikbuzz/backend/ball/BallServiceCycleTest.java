package com.krikbuzz.backend.ball;

import com.krikbuzz.backend.ball.BallService.NewBall;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.match.MatchCycleResolver;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchLifecycleService;
import com.krikbuzz.backend.repository.MatchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BallServiceCycleTest {

    @Mock BallRepository ballRepository;
    @Mock MatchRepository matchRepository;
    @Mock MatchLifecycleService lifecycle;
    @Mock MatchCycleResolver cycleResolver;
    @Mock ApplicationEventPublisher publisher;

    private BallService service;
    private Match match;

    @BeforeEach
    void setUp() {
        service = new BallService(ballRepository, matchRepository, lifecycle,cycleResolver, publisher);
        match = Match.builder().id("demo").teamA("India").teamB("Australia").status("LIVE").build();
        match.resetToUpcoming(MatchFormat.T20);
        match.setStatus("LIVE");
        match.setCurrentInnings(1);
        lenient().when(matchRepository.findByIdForUpdate("demo")).thenReturn(Optional.of(match));
        lenient().when(ballRepository.saveAndFlush(any(Ball.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private NewBall delivery() {
        return new NewBall("demo", 1, 0, 1, 1, 0, null, false, null, null, "R. Verma", "T. Hall", "Single", true);
    }

    @Test
    void replayOnlyReturnsBallsOfTheActiveCycle() {
        when(cycleResolver.activeCycleId("demo")).thenReturn("cycle-2");
        when(ballRepository.findByMatchCycleIdAndSeqGreaterThanOrderBySeqAsc("cycle-2", 5L)).thenReturn(List.of());

        assertThat(service.getBallsAfter("demo", 5)).isEmpty();
        verify(ballRepository).findByMatchCycleIdAndSeqGreaterThanOrderBySeqAsc("cycle-2", 5L);
        verify(ballRepository, never()).findByMatchCycleIdAndSeqGreaterThanOrderBySeqAsc("cycle-1", 5L);
    }

    @Test
    void recentBallsAreScopedToTheActiveCycle() {
        when(cycleResolver.activeCycleId("demo")).thenReturn("cycle-2");
        when(ballRepository.findByMatchCycleIdOrderBySeqDesc("cycle-2", PageRequest.of(0, 60))).thenReturn(List.of());

        assertThat(service.getLastBalls("demo", 60)).isEmpty();
        verify(ballRepository).findByMatchCycleIdOrderBySeqDesc("cycle-2", PageRequest.of(0, 60));
    }

    @Test
    void sequenceNumbersKeepIncreasingAcrossCycles() {
        match.setActiveCycleId("cycle-1");
        match.setSeqCounter(600L);                                   // last seq issued in the previous cycle
        when(ballRepository.findMaxSeq("demo")).thenReturn(600L);
        match.setActiveCycleId("cycle-2");                           // the new match has no balls yet

        Ball first = service.recordBall(delivery());
        Ball second = service.recordBall(delivery());

        assertThat(first.getSeq()).isEqualTo(601L);
        assertThat(second.getSeq()).isEqualTo(602L);
        assertThat(first.getMatchCycleId()).isEqualTo("cycle-2");
        assertThat(match.getSeqCounter()).isEqualTo(602L);
    }

    @Test
    void everyDeliveryIsStampedWithTheCycleAndBroadcastWithIt() {
        match.setActiveCycleId("cycle-7");
        when(ballRepository.findMaxSeq("demo")).thenReturn(0L);

        Ball saved = service.recordBall(delivery());

        ArgumentCaptor<Object> events = ArgumentCaptor.forClass(Object.class);
        verify(publisher).publishEvent(events.capture());
        assertThat(events.getValue()).isInstanceOf(BallRecordedEvent.class);
        assertThat(BallDto.from(saved).matchCycleId()).isEqualTo("cycle-7");
        assertThat(BallDto.from(((BallRecordedEvent) events.getValue()).ball()).type()).isEqualTo("ball");
    }
}