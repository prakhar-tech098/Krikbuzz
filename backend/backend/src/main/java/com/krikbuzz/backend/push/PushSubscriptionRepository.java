package com.krikbuzz.backend.push;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, Long> {
    List<PushSubscription> findByMatchId(String matchId);
    Optional<PushSubscription> findByEndpointAndMatchId(String endpoint, String matchId);
    void deleteByEndpoint(String endpoint);
    void deleteByEndpointAndMatchId(String endpoint, String matchId);
}