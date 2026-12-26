package com.krikbuzz.backend.repository;

import com.krikbuzz.backend.entity.Match;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface MatchRepository extends JpaRepository<Match, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from com.krikbuzz.backend.entity.Match m where m.id = :id")
    Optional<Match> findByIdForUpdate(@Param("id") String id);

    /**
     * Takes (or renews) the simulator lease. Returns 1 if this owner now holds it, 0 if another live
     * instance does. Guarantees a single active simulator per match, also across instances.
     */
    @Modifying
    @Transactional
    @Query("""
            update com.krikbuzz.backend.entity.Match m
               set m.simulatorOwner = :owner, m.simulatorLeaseUntil = :until
             where m.id = :id
               and (m.simulatorOwner is null or m.simulatorOwner = :owner or m.simulatorLeaseUntil < :now)
            """)
    int acquireSimulatorLease(@Param("id") String id,
                              @Param("owner") String owner,
                              @Param("now") LocalDateTime now,
                              @Param("until") LocalDateTime until);

    @Modifying
    @Transactional
    @Query("""
            update com.krikbuzz.backend.entity.Match m
               set m.simulatorOwner = null, m.simulatorLeaseUntil = null
             where m.id = :id and m.simulatorOwner = :owner
            """)
    int releaseSimulatorLease(@Param("id") String id, @Param("owner") String owner);
}