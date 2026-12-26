package com.krikbuzz.backend.match;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** One row per innings that actually exists in a match cycle. Totals are maintained with each ball. */
@Entity
@Table(
        name = "innings",
        uniqueConstraints = @UniqueConstraint(name = "uk_innings_cycle_number",
                columnNames = {"match_cycle_id", "innings_number"})
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Innings {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    @Column(name = "match_cycle_id", length = 64)
    private String matchCycleId;

    @Column(name = "innings_number", nullable = false)
    private Integer inningsNumber;

    @Column(nullable = false)
    private String battingTeam;

    @Column(nullable = false)
    private String bowlingTeam;

    @Builder.Default
    @Column(nullable = false)
    private Integer totalRuns = 0;

    @Builder.Default
    @Column(nullable = false)
    private Integer wickets = 0;

    @Builder.Default
    @Column(nullable = false)
    private Integer legalBalls = 0;

    @Builder.Default
    @Column(nullable = false)
    private Integer extras = 0;

    /** Runs needed to win; only set for the chasing innings. */
    private Integer target;

    @Builder.Default
    @Column(nullable = false)
    private Boolean declared = false;

    @Builder.Default
    @Column(nullable = false)
    private Boolean completed = false;

    @Column(length = 16)
    private String endReason;

    @Column(nullable = false)
    private LocalDateTime startedAt;

    private LocalDateTime completedAt;
}