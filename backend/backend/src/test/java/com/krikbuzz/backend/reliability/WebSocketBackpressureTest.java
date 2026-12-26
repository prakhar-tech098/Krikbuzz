package com.krikbuzz.backend.reliability;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.match.MatchStateChangedEvent;
import com.krikbuzz.backend.websocket.MatchStateBroadcaster;
import com.krikbuzz.backend.websocket.WebSocketSessionManager;
import com.krikbuzz.backend.websocket.WebSocketSessionManager.ClientSession;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSocketBackpressureTest {

    private static final int PENDING_CAP = 2000;     // WebSocketSessionManager.MAX_PENDING_MESSAGES

    private WebSocketSession stuck(String id, CountDownLatch release) throws Exception {
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        doAnswer(invocation -> {
            release.await();                              // a client that never reads: the send blocks
            return null;
        }).when(session).sendMessage(any(WebSocketMessage.class));
        return session;
    }

    @Test
    void aStuckClientNeverBlocksTheBroadcastingThread() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        ClientSession client = new WebSocketSessionManager().create("m", stuck("stuck", release));
        try {
            long start = System.nanoTime();
            int accepted = 0;
            for (int i = 0; i < 1500; i++) {
                if (client.enqueue(new TextMessage("ball " + i))) {
                    accepted++;
                }
            }
            assertThat((System.nanoTime() - start) / 1_000_000).as("enqueue must not wait for the client").isLessThan(500L);
            assertThat(accepted).isEqualTo(1500);
        } finally {
            release.countDown();
            client.shutdown(CloseStatus.NORMAL);
        }
    }

    @Test
    void aClientThatFallsTooFarBehindIsRejectedInsteadOfGrowingMemoryForever() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        ClientSession client = new WebSocketSessionManager().create("m", stuck("slow", release));
        try {
            int accepted = 0;
            for (int i = 0; i < PENDING_CAP + 100; i++) {
                if (client.enqueue(new TextMessage("ball " + i))) {
                    accepted++;
                }
            }
            assertThat(accepted).isEqualTo(PENDING_CAP);
            assertThat(client.enqueue(new TextMessage("one more"))).isFalse();
        } finally {
            release.countDown();
            client.shutdown(CloseStatus.NORMAL);
        }
    }

    @Test
    void aBlockedClientDoesNotDelayTheBroadcastToHealthyClients() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        WebSocketSessionManager manager = new WebSocketSessionManager();
        WebSocketSession healthy = mock(WebSocketSession.class);
        when(healthy.getId()).thenReturn("healthy");
        when(healthy.isOpen()).thenReturn(true);
        manager.register(manager.create("demo", stuck("stuck", release)));
        manager.register(manager.create("demo", healthy));
        MatchStateBroadcaster broadcaster = new MatchStateBroadcaster(manager, new ObjectMapper());

        try {
            long start = System.nanoTime();
            for (int i = 0; i < 3; i++) {
                broadcaster.onMatchStateChanged(new MatchStateChangedEvent("demo", "INNINGS_BREAK",
                        new MatchStateChangedEvent.Snapshot("demo", "India", "Australia", "INNINGS_BREAK", "T20",
                                1, 2, 20, 150, null, null, null, "India", "BAT", "cycle-1", 1L)));
            }
            assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(300L);
            verify(healthy, timeout(1000).times(3)).sendMessage(any(TextMessage.class));
        } finally {
            release.countDown();
        }
    }
}