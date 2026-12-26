package com.krikbuzz.backend.prediction;

import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.entity.Match;
import com.krikbuzz.backend.entity.User;
import com.krikbuzz.backend.exception.ApiException;
import com.krikbuzz.backend.leaderboard.LeaderboardService;
import com.krikbuzz.backend.match.InningsRepository;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.repository.MatchRepository;
import com.krikbuzz.backend.repository.UserRepository;
import com.krikbuzz.backend.service.MatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PredictionCycleIsolationTest {

    @Mock PredictionRepository predictionRepository;
    @Mock BallRepository ballRepository;
    @Mock InningsRepository inningsRepository;
    @Mock MatchRepository matchRepository;
    @Mock UserRepository userRepository;
    @Mock PlatformTransactionManager transactionManager;
    @Mock MatchService matchService;

    private PredictionService service;
    private Match match;
    private User fan;

    @BeforeEach
    void setUp() {
        service = new PredictionService(predictionRepository, ballRepository, inningsRepository, matchRepository,
                userRepository, transactionManager);
        match = Match.builder().id("demo").teamA("India").teamB("Australia").status("LIVE").build();
        match.resetToUpcoming(MatchFormat.T20);
        match.setStatus("LIVE");
        match.setCurrentInnings(1);
        match.setActiveCycleId("cycle-1");
        fan = User.builder().id(1L).name("Fan").email("fan@example.com").role(User.Role.FAN).build();

        lenient().when(userRepository.findByEmail("fan@example.com")).thenReturn(Optional.of(fan));
        lenient().when(matchRepository.findByIdForUpdate("demo")).thenReturn(Optional.of(match));
        lenient().when(matchRepository.findById("demo")).thenReturn(Optional.of(match));
        lenient().when(ballRepository.existsByMatchCycleIdAndInningsAndOverNumberGreaterThanEqual(
                anyString(), anyInt(), anyInt())).thenReturn(false);
        lenient().when(predictionRepository.saveAndFlush(any(Prediction.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    void theSameOverCanBePredictedAgainInANewCycleButNotTwiceInOne() {
        when(predictionRepository.existsByUser_IdAndMatchCycleIdAndInningsAndOverNumber(1L, "cycle-1", 1, 3))
                .thenReturn(false, true);
        when(predictionRepository.existsByUser_IdAndMatchCycleIdAndInningsAndOverNumber(1L, "cycle-2", 1, 3))
                .thenReturn(false);
        PredictionRequest request = new PredictionRequest(1, 3, "6-10");

        service.submit("demo", "fan@example.com", request);
        assertThatThrownBy(() -> service.submit("demo", "fan@example.com", request))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("already predicted");

        match.setActiveCycleId("cycle-2"); // the next match
        service.submit("demo", "fan@example.com", request);

        ArgumentCaptor<Prediction> saved = ArgumentCaptor.forClass(Prediction.class);
        verify(predictionRepository, times(2)).saveAndFlush(saved.capture());
        assertThat(saved.getAllValues()).extracting(Prediction::getMatchCycleId)
                .containsExactly("cycle-1", "cycle-2");
    }

    @Test
    void myPredictionsOnlyComeFromTheActiveCycle() {
        match.setActiveCycleId("cycle-2");
        when(predictionRepository.findByUser_IdAndMatchCycleIdOrderByInningsAscOverNumberAsc(1L, "cycle-2"))
                .thenReturn(List.of());

        assertThat(service.getMyPredictions("demo", "fan@example.com")).isEmpty();
        verify(predictionRepository, never())
                .findByUser_IdAndMatchCycleIdOrderByInningsAscOverNumberAsc(1L, "cycle-1");
    }

    @Test
    void theLeaderboardOnlyReadsTheActiveCycleSoPointsDoNotCarryOver() {
        LeaderboardService leaderboard = new LeaderboardService(predictionRepository, matchService);
        match.setActiveCycleId("cycle-2");
        when(matchService.getMatchById("demo")).thenReturn(match);
        when(predictionRepository.leaderboardRows("cycle-2")).thenReturn(List.of());

        assertThat(leaderboard.getLeaderboard("demo").leaderboard()).isEmpty();
        verify(predictionRepository).leaderboardRows("cycle-2");
        verify(predictionRepository, never()).leaderboardRows("cycle-1");
    }

    @Test
    void predictionsAreRejectedBeforeAnyCycleExists() {
        match.setActiveCycleId(null);
        assertThatThrownBy(() -> service.submit("demo", "fan@example.com", new PredictionRequest(1, 3, "0-5")))
                .isInstanceOf(ApiException.class);
    }
}