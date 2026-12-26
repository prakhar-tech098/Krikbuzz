package com.krikbuzz.backend.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.krikbuzz.backend.match.MatchFormat;
import com.krikbuzz.backend.match.MatchStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "matches")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Match {

    @Id
    private String id;

    @Column(nullable = false)
    private String teamA;

    @Column(nullable = false)
    private String teamB;

    /** One of MatchStatus: UPCOMING, LIVE, INNINGS_BREAK, COMPLETED, ABANDONED, NO_RESULT. */
    @Column(nullable = false)
    private String status;

    @Enumerated(EnumType.STRING)
    @Column(length = 8)
    private MatchFormat format;

    /** Null for Test cricket. */
    private Integer oversPerInnings;

    /** Maximum number of innings: 2 (T20/ODI) or 4 (Test). */
    private Integer inningsLimit;

    /** 0 before the toss, then the innings being played (or just finished). */
    private Integer currentInnings;

    private String tossWinner;

    @Column(length = 8)
    private String tossDecision;

    /** Runs needed by the chasing side (set at the innings break and during the chase). */
    private Integer target;

    /** Null until completed, and null for ties and draws. */
    private String winner;

    @Column(length = 200)
    private String result;

    private String playerOfTheMatch;

    /** True when the built-in simulator drives this match. */
    private Boolean simulated;

    /** Highest ball sequence ever issued for this match; never reset, so seq stays monotonic across cycles. */
    private Long seqCounter;

    /** The matchCycleId of the match currently being played (the public id stays "demo"). */
    @Column(length = 64)
    private String activeCycleId;

    /** Ordinal of the active cycle (1, 2, 3, ...). */
    private Long cycleNumber;

    /** Simulator lease: only the instance that holds it generates deliveries. */
    @JsonIgnore
    @Column(length = 64)
    private String simulatorOwner;

    @JsonIgnore
    private LocalDateTime simulatorLeaseUntil;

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

    /** Returns this match to a pristine, not-yet-started state in the given format (cycle fields untouched). */
    public void resetToUpcoming(MatchFormat newFormat) {
        this.format = newFormat;
        this.oversPerInnings = newFormat.oversPerInnings();
        this.inningsLimit = newFormat.maxInnings();
        this.status = MatchStatus.UPCOMING.name();
        this.currentInnings = 0;
        this.tossWinner = null;
        this.tossDecision = null;
        this.target = null;
        this.winner = null;
        this.result = null;
        this.playerOfTheMatch = null;
        this.simulated = true;
        this.startedAt = null;
        this.completedAt = null;
    }
}