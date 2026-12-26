package com.krikbuzz.backend.push;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/push")
@RequiredArgsConstructor
public class PushSubscriptionController {

    private final PushSubscriptionRepository repository;
    private final WebPushProperties properties;

    @GetMapping("/vapid-public-key")
    public Map<String, Object> getPublicKey() {
        return Map.of(
                "enabled", properties.enabled(),
                "publicKey", properties.vapid() != null ? properties.vapid().publicKey() : ""
        );
    }

    @PostMapping("/subscribe")
    @Transactional
    public ResponseEntity<Void> subscribe(@Valid @RequestBody PushSubscriptionRequest req) {
        PushSubscription sub = repository
                .findByEndpointAndMatchId(req.endpoint(), req.matchId())
                .orElseGet(PushSubscription::new);

        sub.setMatchId(req.matchId());
        sub.setEndpoint(req.endpoint());
        sub.setP256dh(req.keys().p256dh());
        sub.setAuth(req.keys().auth());

        repository.save(sub);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/subscribe")
    @Transactional
    public ResponseEntity<Void> unsubscribe(@RequestParam String endpoint,
                                            @RequestParam(required = false) String matchId) {
        if (matchId != null && !matchId.isBlank()) {
            repository.deleteByEndpointAndMatchId(endpoint, matchId);
        } else {
            repository.deleteByEndpoint(endpoint);
        }
        return ResponseEntity.noContent().build();
    }
}