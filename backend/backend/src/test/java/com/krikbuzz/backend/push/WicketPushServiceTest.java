package com.krikbuzz.backend.push;
import org.apache.http.HttpVersion;
import org.apache.http.message.BasicHttpResponse;
import org.apache.http.message.BasicStatusLine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.backend.ball.Ball;
import com.krikbuzz.backend.ball.BallRecordedEvent;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.HttpResponse;
import org.apache.http.StatusLine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WicketPushServiceTest {

    // Valid P-256 public key and 16-byte auth secret required by Notification's constructor
    private static final String VALID_P256DH =
            "BNcRdreALRFXTkOOUHK1EtK2wtaz5Ry4YfYCA_0QTpQtUbVlUls0VJXg7A8u-Ts1XbjhazAkj7I99e8QcYP7DkM=";
    private static final String VALID_AUTH = "tBHItJI5svbpez7KI4CCXg==";

    @Mock
    PushSubscriptionRepository subscriptionRepository;

    @Mock
    PushService pushService;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WicketPushService service;

    @BeforeEach
    void setUp() {
        WebPushProperties props = new WebPushProperties(true, new WebPushProperties.Vapid("", "", ""));
        service = new WicketPushService(subscriptionRepository, objectMapper, props);
        ReflectionTestUtils.setField(service, "pushService", pushService);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
    }

    private Ball ball(boolean wicket) {
        return Ball.builder()
                .matchId("demo")
                .seq(42L)
                .overNumber(4)
                .ballNumber(2)
                .batsman("R. Verma")
                .bowler("T. Hall")
                .wicket(wicket)
                .wicketType(wicket ? "BOWLED" : null)
                .build();
    }

    private PushSubscription subscriber(Long id, String endpoint) {
        return PushSubscription.builder()
                .id(id)
                .matchId("demo")
                .endpoint(endpoint)
                .p256dh(VALID_P256DH)
                .auth(VALID_AUTH)
                .build();
    }

    private HttpResponse responseWithStatus(int code) {
        return new BasicHttpResponse(new BasicStatusLine(HttpVersion.HTTP_1_1, code, ""));
    }

    @Test
    void ignoresNonWicketDeliveries() {
        service.onBallRecorded(new BallRecordedEvent(ball(false)));

        verifyNoInteractions(subscriptionRepository, pushService);
    }

    @Test
    void doesNothingWhenPushIsDisabled() {
        WebPushProperties disabledProps = new WebPushProperties(false, new WebPushProperties.Vapid("", "", ""));
        WicketPushService disabledService = new WicketPushService(subscriptionRepository, objectMapper, disabledProps);
        try {
            disabledService.onBallRecorded(new BallRecordedEvent(ball(true)));
            verifyNoInteractions(subscriptionRepository);
        } finally {
            disabledService.shutdown();
        }
    }

    @Test
    void sendsEncryptedWicketPayloadToSubscribers() throws Exception {
        PushSubscription sub = subscriber(1L, "https://fcm.googleapis.com/fcm/send/sub-1");
        when(subscriptionRepository.findByMatchId("demo")).thenReturn(List.of(sub));
        when(pushService.send(any(Notification.class))).thenReturn(responseWithStatus(201));

        service.onBallRecorded(new BallRecordedEvent(ball(true)));

        ArgumentCaptor<Notification> captor = ArgumentCaptor.forClass(Notification.class);
        verify(pushService, timeout(2000)).send(captor.capture());
        verify(subscriptionRepository, never()).deleteById(any());

        String json = new String(captor.getValue().getPayload(), StandardCharsets.UTF_8);
        JsonNode payload = objectMapper.readTree(json);
        assertThat(payload.get("title").asText()).isEqualTo("WICKET! R. Verma is out");
        assertThat(payload.get("body").asText()).contains("R. Verma", "bowled", "T. Hall", "4.2");
        assertThat(payload.get("matchId").asText()).isEqualTo("demo");
        assertThat(payload.get("seq").asLong()).isEqualTo(42L);
        assertThat(payload.get("url").asText()).isEqualTo("/match/demo");
    }

    @Test
    void deletesExpiredSubscriptionOn410Gone() throws Exception {
        PushSubscription sub = subscriber(10L, "https://fcm.googleapis.com/fcm/send/expired");
        when(subscriptionRepository.findByMatchId("demo")).thenReturn(List.of(sub));
        when(pushService.send(any(Notification.class))).thenReturn(responseWithStatus(410));

        service.onBallRecorded(new BallRecordedEvent(ball(true)));

        verify(subscriptionRepository, timeout(2000)).deleteById(10L);
    }

    @Test
    void deletesExpiredSubscriptionOn404NotFound() throws Exception {
        PushSubscription sub = subscriber(11L, "https://fcm.googleapis.com/fcm/send/missing");
        when(subscriptionRepository.findByMatchId("demo")).thenReturn(List.of(sub));
        when(pushService.send(any(Notification.class))).thenReturn(responseWithStatus(404));

        service.onBallRecorded(new BallRecordedEvent(ball(true)));

        verify(subscriptionRepository, timeout(2000)).deleteById(11L);
    }

    @Test
    void continuesDeliveringToRemainingSubscribersWhenOneFails() throws Exception {
        PushSubscription failing = subscriber(1L, "https://fcm.googleapis.com/fcm/send/bad");
        PushSubscription healthy = subscriber(2L, "https://fcm.googleapis.com/fcm/send/good");
        when(subscriptionRepository.findByMatchId("demo")).thenReturn(List.of(failing, healthy));
        when(pushService.send(any(Notification.class)))
                .thenThrow(new RuntimeException("network error"))
                .thenReturn(responseWithStatus(201));

        service.onBallRecorded(new BallRecordedEvent(ball(true)));

        verify(pushService, timeout(2000).times(2)).send(any(Notification.class));
        verify(subscriptionRepository, never()).deleteById(any());
    }
}