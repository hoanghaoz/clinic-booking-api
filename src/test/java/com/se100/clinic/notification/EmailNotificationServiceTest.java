package com.se100.clinic.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.notification.enums.NotificationStatus;
import com.se100.clinic.patient.PatientService;
import com.se100.clinic.shared.mail.Mail;
import com.se100.clinic.shared.mail.MailService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;

@ExtendWith(MockitoExtension.class)
class EmailNotificationServiceTest {
  private static final String KEY = "EMAIL:CARD_EXPIRING:7:2026-01-01";
  private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

  @Mock private NotificationRepository notificationRepository;
  @Mock private PatientService patientService;
  @Mock private MailService mailService;

  private EmailNotificationService service;
  private Notification row;

  @BeforeEach
  void setUp() {
    service =
        new EmailNotificationService(
            notificationRepository, patientService, mailService, Clock.fixed(NOW, ZoneOffset.UTC));
    row = new Notification();
    row.setRecipientEmail("patient@example.com");
    row.setTitle("Thẻ bệnh nhân sắp hết hạn");
    row.setContent("Thẻ của bạn sắp hết hạn.");
    when(notificationRepository.claimForSending(eq(KEY), any(), any(), any(), any())).thenReturn(1);
    when(notificationRepository.findByDeduplicationKey(KEY)).thenReturn(Optional.of(row));
  }

  @Test
  void retry_shouldMailTheStoredTitleAndContent_inTheSharedLayout() {
    assertThat(service.retryByDedupKey(KEY)).isTrue();

    verify(mailService)
        .send(
            Mail.message(
                "patient@example.com", "Thẻ bệnh nhân sắp hết hạn", "Thẻ của bạn sắp hết hạn."));
    assertThat(row.getStatus()).isEqualTo(NotificationStatus.SENT);
    assertThat(row.getSentAt()).isEqualTo(NOW);
  }

  @Test
  void retry_shouldMarkFailedAndRethrow_whenSendingFails() {
    doThrow(new MailSendException("smtp down")).when(mailService).send(any(Mail.class));

    assertThatThrownBy(() -> service.retryByDedupKey(KEY)).isInstanceOf(MailSendException.class);

    assertThat(row.getStatus()).isEqualTo(NotificationStatus.FAILED);
    assertThat(row.getLastError()).isEqualTo("MailSendException");
  }
}
