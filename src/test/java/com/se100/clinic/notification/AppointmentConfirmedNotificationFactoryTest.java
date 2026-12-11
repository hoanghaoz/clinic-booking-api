package com.se100.clinic.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.notification.dtos.AppointmentConfirmedMessage;
import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.enums.NotificationType;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class AppointmentConfirmedNotificationFactoryTest {

  private final AppointmentConfirmedNotificationFactory factory =
      new AppointmentConfirmedNotificationFactory(
          Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneId.of("Asia/Ho_Chi_Minh")));

  // 18:30 UTC on the 20th is 01:30 on the 21st in Vietnam.
  private static AppointmentConfirmedMessage message(String preparation) {
    return new AppointmentConfirmedMessage(
        7L,
        "AP-123",
        Instant.parse("2026-12-20T18:30:00Z"),
        "BS. Nguyễn Văn A",
        "Cơ sở Thủ Đức",
        preparation);
  }

  @Test
  void create_shouldSendOnAllChannels_withOneKeyPerAppointment() {
    NotificationRequest request = factory.create(message(null));

    assertThat(request.type()).isEqualTo(NotificationType.APPOINTMENT_CONFIRMED);
    assertThat(request.patientId()).isEqualTo(7L);
    assertThat(request.isForAllChannels()).isTrue();
    assertThat(request.dedupKey()).isEqualTo("AP-123");
    assertThat(request.title()).isEqualTo("Xác nhận lịch khám");
  }

  @Test
  void create_shouldShowVisitTimeInAppZone_withClinicDoctorAndCode() {
    NotificationRequest request = factory.create(message(null));

    assertThat(request.content())
        .contains("01:30 ngày 21/12/2026")
        .contains("Cơ sở Thủ Đức")
        .contains("BS. Nguyễn Văn A")
        .contains("AP-123");
  }

  @Test
  void create_shouldIncludePreparation_whenThereIsOne() {
    NotificationRequest request = factory.create(message("Nhịn ăn 8 tiếng trước khi khám."));

    assertThat(request.content()).contains("Hướng dẫn chuẩn bị:\nNhịn ăn 8 tiếng trước khi khám.");
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = "   ")
  void create_shouldLeaveOutPreparation_whenThereIsNone(String preparation) {
    NotificationRequest request = factory.create(message(preparation));

    assertThat(request.content()).doesNotContain("Hướng dẫn chuẩn bị").doesNotContain("null");
  }
}
