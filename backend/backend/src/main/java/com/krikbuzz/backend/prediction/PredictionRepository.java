package com.krikbuzz.backend.prediction;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PredictionRepository extends JpaRepository<Prediction, Long> {

    interface LeaderboardRow {
        Long getUserId();

        String getName();

        Number getPoints();

        Number getCorrect();
    }

    boolean existsByUser_IdAndMatchIdAndInningsAndOverNumber(Long userId, String matchId,
                                                             Integer innings, Integer overNumber);

    List<Prediction> findByUser_IdAndMatchIdOrderByInningsAscOverNumberAsc(Long userId, String matchId);

    /** Row-locks matching predictions so concurrent scorers cannot score the same row twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select p from Prediction p
            where p.matchId = :matchId and p.innings = :innings
              and p.overNumber <= :over and p.status = :status
            """)
    List<Prediction> findForScoring(@Param("matchId") String matchId,
                                    @Param("innings") Integer innings,
                                    @Param("over") Integer over,
                                    @Param("status") Prediction.Status status);

    /** One aggregate query; no per-user lookups. */
    @Query("""
            select u.id as userId,
                   u.name as name,
                   coalesce(sum(p.points), 0L) as points,
                   coalesce(sum(case when p.points = 10 then 1L else 0L end), 0L) as correct
            from Prediction p join p.user u
            where p.matchId = :matchId
            group by u.id, u.name
            """)
    List<LeaderboardRow> leaderboardRows(@Param("matchId") String matchId);
}