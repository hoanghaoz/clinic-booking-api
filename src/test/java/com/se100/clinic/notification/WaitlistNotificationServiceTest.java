package com.se100.clinic.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.dtos.WaitlistOfferMessage;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;

@ExtendWith(MockitoExtension.class)
class WaitlistNotificationServiceTest {

  private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final Instant NOW = Instant.parse("2026-12-10T01:00:00Z");

  @Mock private NotificationDispatcher dispatcher;
  @Mock private NotificationRepository notifications;
  @Mock private EmailNotificationService emailService;

  private WaitlistOfferNotificationFactory factory;
  private WaitlistNotificationService service;

  @BeforeEach
  void setUp() {
    Clock clock = Clock.fixed(NOW, VN);
    factory = new WaitlistOfferNotificationFactory(clock);
    service =
        new WaitlistNotificationService(factory, dispatcher, notifications, emailService, clock);
  }

  @Test
  void factory_shouldBuildWaitlistOfferRequestWithDeterministicDedupKey() {
    WaitlistOfferMessage msg = sampleMessage();

    NotificationRequest req = factory.create(msg);

    assertThat(req.type()).isEqualTo(NotificationType.WAITLIST_OFFER);
    assertThat(req.patientId()).isEqualTo(10L);
    assertThat(req.waitlistId()).isEqualTo(7L);
    assertThat(req.appointmentId()).isEqualTo(99L);
    assertThat(req.dedupKey()).isEqualTo("waitlist:7:offer:99");
    assertThat(req.isForAllChannels()).isTrue();
    assertThat(req.content()).contains("Cơ sở Q1").contains("BS. An").contains("AP-WAIT01");
  }

  @Test
  void notifyOffer_shouldReturnFalseInsteadOfThrowing_whenDeliveryFails() {
    doThrow(new MailSendException("SMTP down")).when(dispatcher).dispatch(any());

    boolean ok = service.notifyOffer(sampleMessage());

    assertThat(ok).isFalse();
    verify(dispatcher).dispatch(any());
  }

  @Test
  void retryFailedOffers_shouldRetryEachKeyAndContinueAfterFailure() {
    when(notifications.findRetryableKeys(
            eq(NotificationChannel.EMAIL),
            eq(NotificationType.WAITLIST_OFFER),
            any(),
            eq(NOW),
            any()))
        .thenReturn(List.of("EMAIL:WAITLIST_OFFER:k1", "EMAIL:WAITLIST_OFFER:k2"));
    when(emailService.retryByDedupKey("EMAIL:WAITLIST_OFFER:k1"))
        .thenThrow(new MailSendException("still down"));
    when(emailService.retryByDedupKey("EMAIL:WAITLIST_OFFER:k2")).thenReturn(true);

    int delivered = service.retryFailedOffers();

    assertThat(delivered).isEqualTo(1);
    verify(emailService).retryByDedupKey("EMAIL:WAITLIST_OFFER:k1");
    verify(emailService).retryByDedupKey("EMAIL:WAITLIST_OFFER:k2");
  }

  private static WaitlistOfferMessage sampleMessage() {
    return new WaitlistOfferMessage(
        7L,
        UUID.randomUUID(),
        99L,
        UUID.randomUUID(),
        "AP-WAIT01",
        10L,
        "Cơ sở Q1",
        "BS. An",
        Instant.parse("2026-12-15T01:00:00Z"),
        Instant.parse("2026-12-15T01:20:00Z"),
        Instant.parse("2026-12-10T01:15:00Z"));
  }
}
