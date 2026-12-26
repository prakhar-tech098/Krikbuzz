package com.krikbuzz.backend.match;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface InningsRepository extends JpaRepository<Innings, Long> {

    List<Innings> findByMatchCycleIdOrderByInningsNumberAsc(String matchCycleId);

    Optional<Innings> findByMatchCycleIdAndInningsNumber(String matchCycleId, Integer inningsNumber);

    long countByMatchCycleId(String matchCycleId);
}