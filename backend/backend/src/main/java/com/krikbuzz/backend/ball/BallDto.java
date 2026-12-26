package com.krikbuzz.backend.ball;

import java.time.ZoneId;

public record BallDto(
        String type,
        String matchCycleId,
        long seq,
        int innings,
        int over,
        int ball,
        int runs,
        int extras,
        String extraType,
        boolean wicket,
        String wicketType,
        String fielder,
        String batsman,
        String bowler,
        boolean legalDelivery,
        String commentary,
        String aiCommentary,
        long createdAtMs
) {

    public static BallDto from(Ball b) {
        long createdAtMs = b.getCreatedAt() == null
                ? 0L
                : b.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        return new BallDto(
                "ball",
                b.getMatchCycleId(),
                b.getSeq(),
                b.getInnings(),
                b.getOverNumber(),
                b.getBallNumber(),
                b.getRuns(),
                b.getExtras(),
                b.getExtraType(),
                Boolean.TRUE.equals(b.getWicket()),
                b.getWicketType(),
                b.getFielder(),
                b.getBatsman(),
                b.getBowler(),
                Boolean.TRUE.equals(b.getLegalDelivery()),
                b.getCommentary(),
                b.getAiCommentary(),
                createdAtMs);
    }
}