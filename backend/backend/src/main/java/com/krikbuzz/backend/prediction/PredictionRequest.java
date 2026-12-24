package com.krikbuzz.backend.prediction;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record PredictionRequest(
        @NotNull(message = "innings is required")
        @Min(value = 1, message = "innings must be at least 1")
        Integer innings,

        @NotNull(message = "over is required")
        @Min(value = 0, message = "over must be between 0 and 19")
        @Max(value = 19, message = "over must be between 0 and 19")
        Integer over,

        @NotBlank(message = "bucket is required")
        @Pattern(regexp = "0-5|6-10|11\\+", message = "bucket must be one of 0-5, 6-10, 11+")
        String bucket
) {
}