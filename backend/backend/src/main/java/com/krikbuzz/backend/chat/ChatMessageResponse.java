package com.krikbuzz.backend.chat;

import java.time.LocalDateTime;

/** Used for both the REST response and the WebSocket payload. */
public record ChatMessageResponse(
        String type,
        Long id,
        String username,
        String text,
        LocalDateTime timestamp,
        String matchCycleId
) {

    public static ChatMessageResponse from(ChatMessage message) {
        return new ChatMessageResponse(
                "chat",
                message.getId(),
                message.getUser().getName(),
                message.getText(),
                message.getCreatedAt(),
                message.getMatchCycleId());
    }
}