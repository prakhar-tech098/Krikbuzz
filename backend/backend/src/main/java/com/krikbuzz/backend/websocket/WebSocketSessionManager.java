package com.krikbuzz.backend.websocket;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

@Component
public class WebSocketSessionManager {

    private static final Logger log = LoggerFactory.getLogger(WebSocketSessionManager.class);
    private static final int MAX_PENDING_MESSAGES = 2000;

    /**
     * One connected client. All asynchronous sends go through a single per-session queue, so
     * message order equals enqueue order and a slow client never blocks other clients.
     */
    public static final class ClientSession {
        private final String matchId;
        private final WebSocketSession session;
        private final ExecutorService sender = Executors.newSingleThreadExecutor(
                Thread.ofVirtual().name("ws-send-", 0).factory());
        private final AtomicInteger pending = new AtomicInteger();
        private volatile boolean failed;
        private volatile long lastSeq;

        private ClientSession(String matchId, WebSocketSession session) {
            this.matchId = matchId;
            this.session = session;
        }

        public String id() {
            return session.getId();
        }

        public String matchId() {
            return matchId;
        }

        public long lastSeq() {
            return lastSeq;
        }

        public void setLastSeq(long lastSeq) {
            this.lastSeq = lastSeq;
        }

        /** Synchronous send; only used before the session is registered for live broadcasts. */
        public void sendNow(TextMessage message) throws IOException {
            session.sendMessage(message);
        }

        /** Non-blocking ordered send. Returns false if the client is failed, closed or too slow. */
        public boolean enqueue(TextMessage message) {
            if (failed || !session.isOpen()) {
                return false;
            }
            if (pending.incrementAndGet() > MAX_PENDING_MESSAGES) {
                pending.decrementAndGet();
                return false;
            }
            try {
                sender.execute(() -> {
                    try {
                        if (session.isOpen()) {
                            session.sendMessage(message);
                        }
                    } catch (Exception ex) {
                        failed = true;
                        log.debug("Send failed for session {}: {}", session.getId(), ex.getMessage());
                        closeQuietly(CloseStatus.SESSION_NOT_RELIABLE);
                    } finally {
                        pending.decrementAndGet();
                    }
                });
                return true;
            } catch (RejectedExecutionException ex) {
                pending.decrementAndGet();
                return false;
            }
        }

        public void shutdown(CloseStatus status) {
            sender.shutdownNow();
            closeQuietly(status);
        }

        private void closeQuietly(CloseStatus status) {
            try {
                if (session.isOpen()) {
                    session.close(status);
                }
            } catch (Exception ignored) {
                // already closing
            }
        }
    }

    private final ConcurrentHashMap<String, Set<ClientSession>> sessionsByMatch = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ClientSession> sessionsById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ReentrantLock> matchLocks = new ConcurrentHashMap<>();

    /** Per-match lock: guards the replay-to-live handover and the order of broadcasts. */
    public ReentrantLock lockFor(String matchId) {
        return matchLocks.computeIfAbsent(matchId, id -> new ReentrantLock());
    }

    public ClientSession create(String matchId, WebSocketSession session) {
        return new ClientSession(matchId, session);
    }

    public void register(ClientSession client) {
        sessionsById.put(client.id(), client);
        sessionsByMatch.compute(client.matchId(), (id, set) -> {
            Set<ClientSession> target = set == null ? new CopyOnWriteArraySet<>() : set;
            target.add(client);
            return target;
        });
    }

    public ClientSession remove(String sessionId) {
        ClientSession client = sessionsById.remove(sessionId);
        if (client != null) {
            sessionsByMatch.computeIfPresent(client.matchId(), (id, set) -> {
                set.remove(client);
                return set.isEmpty() ? null : set;
            });
        }
        return client;
    }

    public Collection<ClientSession> sessionsOf(String matchId) {
        return sessionsByMatch.getOrDefault(matchId, Set.of());
    }

    public int connectionCount(String matchId) {
        return sessionsOf(matchId).size();
    }
}