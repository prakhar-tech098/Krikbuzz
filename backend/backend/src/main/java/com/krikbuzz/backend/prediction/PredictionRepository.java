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

    boolean existsByUser_IdAndMatchCycleIdAndInningsAndOverNumber(Long userId, String matchCycleId,
                                                                  Integer innings, Integer overNumber);

    List<Prediction> findByUser_IdAndMatchCycleIdOrderByInningsAscOverNumberAsc(Long userId, String matchCycleId);

    /** Row-locks matching predictions so concurrent scorers cannot score the same row twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select p from Prediction p
            where p.matchCycleId = :cycleId and p.innings = :innings
              and p.overNumber <= :over and p.status = :status
            """)
    List<Prediction> findForScoring(@Param("cycleId") String cycleId,
                                    @Param("innings") Integer innings,
                                    @Param("over") Integer over,
                                    @Param("status") Prediction.Status status);

    /** One aggregate query for one cycle; no per-user lookups. */
    @Query("""
            select u.id as userId,
                   u.name as name,
                   coalesce(sum(p.points), 0L) as points,
                   coalesce(sum(case when p.points = 10 then 1L else 0L end), 0L) as correct
            from Prediction p join p.user u
            where p.matchCycleId = :cycleId
            group by u.id, u.name
            """)
    List<LeaderboardRow> leaderboardRows(@Param("cycleId") String cycleId);
}