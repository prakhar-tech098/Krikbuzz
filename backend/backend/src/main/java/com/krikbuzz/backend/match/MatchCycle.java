package com.krikbuzz.backend.match;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** One row per played (or playing) match of a public match id. The row is kept forever as history. */
@Entity
@Table(
        name = "match_cycles",
        indexes = @Index(name = "idx_match_cycles_match", columnList = "match_id, cycle_number")
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MatchCycle {

    /** The matchCycleId. */
    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(name = "cycle_number", nullable = false)
    private Long cycleNumber;

    /** True for exactly one cycle per match (enforced by a partial unique index). */
    @Column(nullable = false)
    private Boolean active;

    @Enumerated(EnumType.STRING)
    @Column(length = 8)
    private MatchFormat format;

    @Column(nullable = false)
    private String teamA;

    @Column(nullable = false)
    private String teamB;

    @Column(nullable = false, length = 16)
    private String status;

    private String tossWinner;

    @Column(length = 8)
    private String tossDecision;

    private Integer target;

    private String winner;

    @Column(length = 200)
    private String result;

    private String playerOfTheMatch;

    /** JSON array with the scorecard of every innings, written when the cycle ends. */
    @Column(columnDefinition = "text")
    private String finalScorecard;

    private LocalDateTime startedAt;

    private LocalDateTime completedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}