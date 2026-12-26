package com.krikbuzz.backend.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import jakarta.annotation.PreDestroy;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.HttpResponse;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.security.Security;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
public class WicketPushService {

    private static final Logger log = LoggerFactory.getLogger(WicketPushService.class);

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    private final PushSubscriptionRepository subscriptionRepository;
    private final ObjectMapper objectMapper;
    private final PushService pushService;
    private final boolean enabled;

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            2, 4, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(500),
            r -> {
                Thread t = new Thread(r, "wicket-push");
                t.setDaemon(true);
                return t;
            });

    public WicketPushService(PushSubscriptionRepository subscriptionRepository,
                             ObjectMapper objectMapper,
                             WebPushProperties properties) {
        this.subscriptionRepository = subscriptionRepository;
        this.objectMapper = objectMapper;
        this.enabled = properties.enabled();
        this.pushService = initPushService(properties);
    }

    private PushService initPushService(WebPushProperties props) {
        if (!props.enabled() || props.vapid() == null
                || props.vapid().publicKey().isBlank()
                || props.vapid().privateKey().isBlank()) {
            return null;
        }
        try {
            return new PushService(
                    props.vapid().publicKey(),
                    props.vapid().privateKey(),
                    props.vapid().subject()
            );
        } catch (Exception ex) {
            log.error("Failed to initialize Web PushService; disabling push notifications", ex);
            return null;
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onBallRecorded(BallRecordedEvent event) {
        Ball ball = event.ball();
        if (!enabled || pushService == null || !Boolean.TRUE.equals(ball.getWicket())) {
            return;
        }
        try {
            executor.execute(() -> dispatchWicketAlert(ball));
        } catch (RejectedExecutionException ex) {
            log.warn("Wicket push queue full; skipping alert for match {} seq {}", ball.getMatchId(), ball.getSeq());
        }
    }

    private void dispatchWicketAlert(Ball ball) {
        List<PushSubscription> subscribers = subscriptionRepository.findByMatchId(ball.getMatchId());
        if (subscribers.isEmpty()) {
            return;
        }

        String payload;
        try {
            payload = buildPayload(ball);
        } catch (Exception ex) {
            log.error("Failed to serialize wicket push payload for seq {}", ball.getSeq(), ex);
            return;
        }

        for (PushSubscription sub : subscribers) {
            sendSingle(sub, payload);
        }
    }

    private void sendSingle(PushSubscription sub, String payload) {
        try {
            Notification notification = new Notification(
                    sub.getEndpoint(),
                    sub.getP256dh(),
                    sub.getAuth(),
                    payload
            );
            HttpResponse response = pushService.send(notification);
            int status = response.getStatusLine().getStatusCode();

            if (status == 404 || status == 410) {
                log.info("Removing expired push subscription id={}", sub.getId());
                subscriptionRepository.deleteById(sub.getId());
            } else if (status >= 400) {
                log.warn("Push gateway returned HTTP {} for subscription id={}", status, sub.getId());
            }
        } catch (Exception ex) {
            log.warn("Failed sending wicket push to subscription id={}: {}", sub.getId(), ex.getMessage());
        }
    }

    private String buildPayload(Ball ball) throws Exception {
        String dismissal = ball.getWicketType() == null
                ? "OUT"
                : ball.getWicketType().toLowerCase(Locale.ROOT).replace('_', ' ');

        String title = "WICKET! " + ball.getBatsman() + " is out";
        String body = ball.getBatsman() + " (" + dismissal + ") by " + ball.getBowler()
                + " • Over " + ball.getOverNumber() + "." + ball.getBallNumber();

        return objectMapper.writeValueAsString(Map.of(
                "title", title,
                "body", body,
                "matchId", ball.getMatchId(),
                "seq", ball.getSeq(),
                "url", "/match/" + ball.getMatchId()
        ));
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}