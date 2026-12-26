package com.krikbuzz.backend.prediction;

import com.krikbuzz.backend.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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
        name = "predictions",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_predictions_user_cycle_innings_over",
                columnNames = {"user_id", "match_cycle_id", "innings", "over_number"}),
        indexes = {
                @Index(name = "idx_predictions_match_innings_status", columnList = "match_id, innings, status"),
                @Index(name = "idx_predictions_cycle_innings_status", columnList = "match_cycle_id, innings, status")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Prediction {

    public enum Status {
        PENDING, SCORED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "match_id", nullable = false, length = 64)
    private String matchId;

    /** Predictions, scoring and the leaderboard are all isolated per match cycle. */
    @Column(name = "match_cycle_id", length = 64)
    private String matchCycleId;

    @Column(name = "innings", nullable = false)
    private Integer innings;

    @Column(name = "over_number", nullable = false)
    private Integer overNumber;

    @Column(nullable = false, length = 8)
    private String bucket;

    @Builder.Default
    @Column(nullable = false)
    private Integer points = 0;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.PENDING;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}