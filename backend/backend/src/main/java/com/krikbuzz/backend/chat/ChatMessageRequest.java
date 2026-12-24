package com.krikbuzz.backend.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChatMessageRequest(
        @NotBlank(message = "Message text is required")
        @Size(max = 500, message = "Message must be at most 500 characters")
        String text
) {
}