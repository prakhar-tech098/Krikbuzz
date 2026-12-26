package com.krikbuzz.backend.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.chat.ChatMessageResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class WebSocketJsonConfigTest {

    private final ObjectMapper mapper = new WebSocketJsonConfig().krikbuzzObjectMapper();

    @Test
    void chatFramesSerialiseTheTimestampAsAnIsoString() throws Exception {
        ChatMessageResponse message = new ChatMessageResponse("chat", 16L, "Test User", "What a shot!",
                LocalDateTime.of(2026, 12, 25, 7, 30, 1), "cycle-1");

        String json = mapper.writeValueAsString(message);

        assertThat(json).contains("\"type\":\"chat\"");
        assertThat(json).contains("\"timestamp\":\"2026-12-25T07:30:01\"");
        assertThat(json).contains("\"matchCycleId\":\"cycle-1\"");
    }
}