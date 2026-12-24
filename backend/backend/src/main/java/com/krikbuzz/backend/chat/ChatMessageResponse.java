package com.krikbuzz.backend.chat;

/** Used for both the REST response and the WebSocket payload. */
public record ChatMessageResponse(
        String type,
        Long id,
        String username,
        String text,
        String timestamp
) {

    public static ChatMessageResponse from(ChatMessage message) {
        return new ChatMessageResponse(
                "chat",
                message.getId(),
                message.getUser().getName(),
                message.getText(),
                message.getCreatedAt() == null ? null : message.getCreatedAt().toString());
    }
}
