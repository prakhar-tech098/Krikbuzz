package com.krikbuzz.backend.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * The Jackson 2 ObjectMapper used for WebSocket frames, AI prompts and stored JSON snapshots.
 * Registers java.time support and writes dates as ISO-8601 strings (e.g. "2026-12-25T07:30:01").
 * Being @Primary, it is the mapper every existing broadcaster and service receives.
 */
@Configuration
public class WebSocketJsonConfig {

    @Bean
    @Primary
    public ObjectMapper krikbuzzObjectMapper() {
        return JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
    }
}