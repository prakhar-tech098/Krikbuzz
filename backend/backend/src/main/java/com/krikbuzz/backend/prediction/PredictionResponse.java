package com.krikbuzz.backend.prediction;

import java.time.LocalDateTime;

public record PredictionResponse(
        Long id,
        String matchId,
        int innings,
        int over,
        String bucket,
        int points,
        Prediction.Status status,
        LocalDateTime createdAt
) {

    public static PredictionResponse from(Prediction p) {
        return new PredictionResponse(
                p.getId(),
                p.getMatchId(),
                p.getInnings(),
                p.getOverNumber(),
                p.getBucket(),
                p.getPoints(),
                p.getStatus(),
                p.getCreatedAt());
    }
}