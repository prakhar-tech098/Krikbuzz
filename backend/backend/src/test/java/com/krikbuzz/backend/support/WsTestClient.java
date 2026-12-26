package com.krikbuzz.backend.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/** Minimal WebSocket client (JDK only) that records every JSON frame with its arrival time. */
public final class WsTestClient implements AutoCloseable {

    public record Frame(JsonNode json, long receivedNanos) {
        public String type() {
            return json.path("type").asText();
        }

        public long seq() {
            return json.path("seq").asLong(-1);
        }
    }

    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<Frame> frames = new CopyOnWriteArrayList<>();
    private final StringBuilder partial = new StringBuilder();
    private volatile WebSocket socket;

    public static WsTestClient connect(int port, String matchId, long since) throws Exception {
        WsTestClient client = new WsTestClient();
        URI uri = URI.create("ws://localhost:" + port + "/ws?matchId=" + matchId + "&since=" + since);
        client.socket = CLIENT.newWebSocketBuilder().buildAsync(uri, client.new Listener()).get(5, TimeUnit.SECONDS);
        return client;
    }

    private final class Listener implements WebSocket.Listener {
        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                try {
                    frames.add(new Frame(MAPPER.readTree(partial.toString()), System.nanoTime()));
                } catch (Exception ignored) {
                    // not JSON: ignore
                }
                partial.setLength(0);
            }
            webSocket.request(1);
            return null;
        }
    }

    public List<Frame> frames() {
        return List.copyOf(frames);
    }

    public List<Frame> ofType(String type) {
        return frames.stream().filter(f -> f.type().equals(type)).toList();
    }

    /** Waits until a frame matching the predicate arrives; returns it, or null on timeout. */
    public Frame awaitFrame(Predicate<Frame> predicate, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            for (Frame frame : frames) {
                if (predicate.test(frame)) {
                    return frame;
                }
            }
            Thread.sleep(10);
        }
        return null;
    }

    public boolean awaitCount(String type, int count, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (ofType(type).size() >= count) {
                return true;
            }
            Thread.sleep(10);
        }
        return false;
    }

    @Override
    public void close() {
        try {
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(2, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            socket.abort();
        }
    }
}