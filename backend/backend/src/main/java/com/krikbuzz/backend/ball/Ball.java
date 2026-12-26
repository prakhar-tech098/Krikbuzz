package com.krikbuzz.backend.ball;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "balls",
        uniqueConstraints = @UniqueConstraint(name = "uk_balls_match_seq", columnNames = {"match_id", "seq"}),
        indexes = {
                @Index(name = "idx_balls_match_innings", columnList = "match_id, innings"),
                @Index(name = "idx_balls_cycle_innings", columnList = "match_cycle_id, innings")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Ball {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    /** The match cycle this delivery belongs to. seq keeps increasing across cycles of the same match. */
    @Column(name = "match_cycle_id", length = 64)
    private String matchCycleId;

    @Column(name = "seq", nullable = false)
    private Long seq;

    @Column(nullable = false)
    private Integer innings;

    // Position the delivery was bowled in: over index (0-based) and ball slot (1-based) within that over.
    @Column(nullable = false)
    private Integer overNumber;

    @Column(nullable = false)
    private Integer ballNumber;

    // Runs scored off the bat
    @Column(nullable = false)
    private Integer runs;

    // Extra runs (wide, no-ball, bye, leg-bye)
    @Column(nullable = false)
    private Integer extras;

    @Column(length = 16)
    private String extraType;

    @Column(nullable = false)
    private Boolean wicket;

    @Column(length = 16)
    private String wicketType;

    // Catcher, wicketkeeper (stumping) or run-out fielder; null for bowled/lbw and for older rows
    @Column(length = 64)
    private String fielder;

    @Column(nullable = false)
    private String batsman;

    @Column(nullable = false)
    private String bowler;

    @Column(nullable = false, length = 500)
    private String commentary;

    // Written once, asynchronously, by AiCommentaryService (Gemini or deterministic fallback)
    @Column(length = 500)
    private String aiCommentary;

    @Column(nullable = false)
    private Boolean legalDelivery;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}