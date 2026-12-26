package com.krikbuzz.backend.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import com.krikbuzz.backend.ball.BallRepository;
import com.krikbuzz.backend.websocket.WebSocketSessionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AiCommentaryServiceTest {

    @Mock GeminiClient gemini;
    @Mock BallRepository ballRepository;

    private AiCommentaryService service;

    @BeforeEach
    void setUp() {
        service = new AiCommentaryService(gemini, ballRepository, new WebSocketSessionManager(), new ObjectMapper(), true);
        lenient().when(ballRepository.setAiCommentaryIfAbsent(anyLong(), anyString())).thenReturn(1);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    private Ball ball(long id, int runs) {
        return Ball.builder().id(id).matchId("demo").matchCycleId("cycle-1").seq(id).innings(1)
                .overNumber(0).ballNumber(1).runs(runs).extras(0).wicket(false)
                .batsman("R. Verma").bowler("A. Hughes").commentary("base").legalDelivery(true).build();
    }

    private void geminiReturns(Optional<GeminiClient.Response> response) {
        lenient().when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble())).thenReturn(response);
    }

    @Test
    void aSlowGeminiNeverBlocksTheCallerAndTheFallbackIsStoredLater() {
        lenient().when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble())).thenAnswer(inv -> {
            Thread.sleep(2000);
            return Optional.empty();
        });

        long start = System.nanoTime();
        service.onBallRecorded(new BallRecordedEvent(ball(1, 1)));
        long callerMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(callerMs).as("the broadcast path must not wait for Gemini").isLessThan(250L);
        verify(ballRepository, timeout(6000)).setAiCommentaryIfAbsent(eq(1L), eq("A. Hughes to R. Verma: a single."));
    }

    @Test
    void whenGeminiFailsTheDeterministicFallbackIsStored() {
        geminiReturns(Optional.empty());

        service.onBallRecorded(new BallRecordedEvent(ball(2, 4)));

        verify(ballRepository, timeout(3000)).setAiCommentaryIfAbsent(eq(2L), eq("A. Hughes to R. Verma: FOUR runs!"));
    }

    @Test
    void geminiTextIsStoredWhenItAnswers() {
        geminiReturns(Optional.of(new GeminiClient.Response("Smashed over cover for four!", false)));

        service.onBallRecorded(new BallRecordedEvent(ball(3, 4)));

        verify(ballRepository, timeout(3000)).setAiCommentaryIfAbsent(eq(3L), eq("Smashed over cover for four!"));
    }

    @Test
    void aSafetyBlockedAnswerFallsBackToTheDeterministicLine() {
        geminiReturns(Optional.of(new GeminiClient.Response("", true)));

        service.onBallRecorded(new BallRecordedEvent(ball(4, 0)));

        verify(ballRepository, timeout(3000)).setAiCommentaryIfAbsent(eq(4L), eq("A. Hughes to R. Verma: dot ball."));
    }


    @Test
    void anExceptionInsideGenerationDoesNotKillTheWorkerOrTheCaller() {
        lenient().when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble()))
                .thenThrow(new RuntimeException("boom"))
                .thenReturn(Optional.empty());

        service.onBallRecorded(new BallRecordedEvent(ball(5, 1)));          // fails inside the worker
        verify(gemini, timeout(3000)).generate(anyString(), anyString(), anyInt(), anyDouble());

        service.onBallRecorded(new BallRecordedEvent(ball(6, 1)));          // the next ball is still processed

        verify(ballRepository, timeout(3000)).setAiCommentaryIfAbsent(eq(6L), anyString());
        verify(ballRepository, never()).setAiCommentaryIfAbsent(eq(5L), anyString());
    }

    @Test
    void duplicateEventsForTheSameBallGenerateOnlyOnce() throws Exception {
        lenient().when(gemini.generate(anyString(), anyString(), anyInt(), anyDouble())).thenAnswer(inv -> {
            Thread.sleep(500);
            return Optional.of(new GeminiClient.Response("Lovely shot.", false));
        });

        service.onBallRecorded(new BallRecordedEvent(ball(7, 1)));
        service.onBallRecorded(new BallRecordedEvent(ball(7, 1)));

        verify(ballRepository, timeout(3000)).setAiCommentaryIfAbsent(eq(7L), eq("Lovely shot."));
        Thread.sleep(700);
        verify(gemini, times(1)).generate(anyString(), anyString(), anyInt(), anyDouble());
    }

    @Test
    void aDisabledServiceDoesNothing() throws Exception {
        AiCommentaryService disabled = new AiCommentaryService(gemini, ballRepository,
                new WebSocketSessionManager(), new ObjectMapper(), false);
        try {
            disabled.onBallRecorded(new BallRecordedEvent(ball(8, 1)));
            Thread.sleep(300);
            verify(gemini, never()).generate(anyString(), anyString(), anyInt(), anyDouble());
            verify(ballRepository, never()).setAiCommentaryIfAbsent(anyLong(), anyString());
        } finally {
            disabled.shutdown();
        }
    }
}