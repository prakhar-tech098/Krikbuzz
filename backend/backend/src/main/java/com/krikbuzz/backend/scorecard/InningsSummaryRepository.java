package com.krikbuzz.backend.scorecard;

import com.krikbuzz.backend.ball.Ball;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface InningsSummaryRepository extends Repository<Ball, Long> {

    interface Row {
        Integer getInnings();

        Number getRuns();

        Number getWickets();

        Number getLegalBalls();
    }

    /** One grouped query for the innings tabs: score, wickets and legal balls per innings after {@code after}. */
    @Query("""
            select b.innings as innings,
                   coalesce(sum(b.runs + b.extras), 0L) as runs,
                   coalesce(sum(case when b.wicket = true then 1L else 0L end), 0L) as wickets,
                   coalesce(sum(case when b.legalDelivery = true then 1L else 0L end), 0L) as legalBalls
            from Ball b
            where b.matchId = :matchId and b.innings > :after
            group by b.innings
            order by b.innings asc
            """)
    List<Row> summaries(@Param("matchId") String matchId, @Param("after") Integer after);
}