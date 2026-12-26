package com.krikbuzz.backend.match;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface MatchCycleRepository extends JpaRepository<MatchCycle, String> {

    Optional<MatchCycle> findByMatchIdAndActiveTrue(String matchId);

    List<MatchCycle> findByMatchIdOrderByCycleNumberDesc(String matchId, Pageable pageable);

    @Query("select coalesce(max(c.cycleNumber), 0L) from MatchCycle c where c.matchId = :matchId")
    Long maxCycleNumber(@Param("matchId") String matchId);
}