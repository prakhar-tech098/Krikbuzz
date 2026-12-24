package com.krikbuzz.backend.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AskRequest(
        @NotBlank(message = "Question is required")
        @Size(max = 300, message = "Question must be at most 300 characters")
        String question
) {
}