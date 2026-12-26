package com.krikbuzz.backend.ball;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

@Repository
public interface BallRepository extends JpaRepository<Ball, Long> {

    interface InningsTotals {
        Number getBatRuns();

        Number getExtras();

        Number getWickets();

        Number getLegalBalls();
    }

    interface OverRuns {
        Integer getOverNumber();

        Number getTotalRuns();
    }

    interface BatterRow {
        String getBatsman();

        Number getRuns();

        Number getBalls();
    }

    // ---- everything below is scoped to ONE match cycle ----

    List<Ball> findByMatchCycleIdAndSeqGreaterThanOrderBySeqAsc(String matchCycleId, Long seq);

    List<Ball> findByMatchCycleIdAndSeqGreaterThanOrderBySeqAsc(String matchCycleId, Long seq, Pageable pageable);

    List<Ball> findByMatchCycleIdAndInningsOrderBySeqAsc(String matchCycleId, Integer innings);

    /** Newest first; callers pass a PageRequest to cap the size. */
    List<Ball> findByMatchCycleIdOrderBySeqDesc(String matchCycleId, Pageable pageable);

    List<Ball> findByMatchCycleIdAndInningsAndWicketTrueOrderBySeqAsc(String matchCycleId, Integer innings);

    List<Ball> findByMatchCycleIdAndInningsAndOverNumberOrderBySeqAsc(String matchCycleId, Integer innings,
                                                                      Integer overNumber);

    /** True once any delivery of the given over (or a later over) exists in that innings of the cycle. */
    boolean existsByMatchCycleIdAndInningsAndOverNumberGreaterThanEqual(String matchCycleId, Integer innings,
                                                                        Integer overNumber);

    @Query("select max(b.innings) from Ball b where b.matchCycleId = :cycleId")
    Integer findMaxInnings(@Param("cycleId") String cycleId);

    @Query("""
            select coalesce(sum(b.runs), 0L) as batRuns,
                   coalesce(sum(b.extras), 0L) as extras,
                   coalesce(sum(case when b.wicket = true then 1L else 0L end), 0L) as wickets,
                   coalesce(sum(case when b.legalDelivery = true then 1L else 0L end), 0L) as legalBalls
            from Ball b
            where b.matchCycleId = :cycleId and b.innings = :innings
            """)
    InningsTotals totals(@Param("cycleId") String cycleId, @Param("innings") Integer innings);

    /** Total runs (bat + all extras, including wides and no-balls) per over, in one query. */
    @Query("""
            select b.overNumber as overNumber,
                   coalesce(sum(b.runs + b.extras), 0L) as totalRuns
            from Ball b
            where b.matchCycleId = :cycleId and b.innings = :innings and b.overNumber in :overs
            group by b.overNumber
            """)
    List<OverRuns> runsByOver(@Param("cycleId") String cycleId,
                              @Param("innings") Integer innings,
                              @Param("overs") Collection<Integer> overs);

    /** Runs off the bat and balls faced (wides excluded) per batsman, best first. */
    @Query("""
            select b.batsman as batsman,
                   coalesce(sum(b.runs), 0L) as runs,
                   coalesce(sum(case when b.extraType = 'WIDE' then 0L else 1L end), 0L) as balls
            from Ball b
            where b.matchCycleId = :cycleId and b.innings = :innings
            group by b.batsman
            order by sum(b.runs) desc, b.batsman asc
            """)
    List<BatterRow> batterStats(@Param("cycleId") String cycleId,
                                @Param("innings") Integer innings,
                                Pageable pageable);

    // ---- match-level (sequence numbers are monotonic across all cycles of a match) ----

    @Query("select coalesce(max(b.seq), 0L) from Ball b where b.matchId = :matchId")
    Long findMaxSeq(@Param("matchId") String matchId);

    /** Compare-and-set: only the first writer wins, which prevents duplicate commentary. */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query("update Ball b set b.aiCommentary = :text where b.id = :id and b.aiCommentary is null")
    int setAiCommentaryIfAbsent(@Param("id") Long id, @Param("text") String text);
}