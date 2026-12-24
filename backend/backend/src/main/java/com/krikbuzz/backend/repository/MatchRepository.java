package com.krikbuzz.backend.repository;

import com.krikbuzz.backend.entity.Match;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface MatchRepository extends JpaRepository<Match, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from com.krikbuzz.backend.entity.Match m where m.id = :id")
    Optional<Match> findByIdForUpdate(@Param("id") String id);
}