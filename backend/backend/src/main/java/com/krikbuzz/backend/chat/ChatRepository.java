package com.krikbuzz.backend.chat;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ChatRepository extends JpaRepository<ChatMessage, Long> {

    /** Newest first, limited to one match cycle; the user is fetched in the same query (no N+1). */
    @Query("select m from ChatMessage m join fetch m.user where m.matchCycleId = :cycleId order by m.id desc")
    List<ChatMessage> findRecent(@Param("cycleId") String cycleId, Pageable pageable);
}