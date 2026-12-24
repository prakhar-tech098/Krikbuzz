package com.krikbuzz.backend.match;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface InningsRepository extends JpaRepository<Innings, Long> {

    List<Innings> findByMatchIdOrderByInningsNumberAsc(String matchId);

    Optional<Innings> findByMatchIdAndInningsNumber(String matchId, Integer inningsNumber);

    long countByMatchId(String matchId);
}