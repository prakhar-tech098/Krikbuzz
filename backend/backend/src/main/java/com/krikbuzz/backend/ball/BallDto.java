package com.krikbuzz.backend.ball;

public record BallDto(
        String type,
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
        String aiCommentary
) {

    public static BallDto from(Ball b) {
        return new BallDto(
                "ball",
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
                b.getAiCommentary());
    }
}