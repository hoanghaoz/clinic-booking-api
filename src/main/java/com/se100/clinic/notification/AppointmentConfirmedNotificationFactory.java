package com.se100.clinic.notification;

import com.se100.clinic.notification.dtos.AppointmentConfirmedMessage;
import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.enums.NotificationType;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Builds the channel-independent notification for a confirmed appointment. */
@Component
@RequiredArgsConstructor
public class AppointmentConfirmedNotificationFactory {

  private static final DateTimeFormatter DISPLAY_TIME =
      DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM/yyyy");

  private final Clock clock;

  public NotificationRequest create(AppointmentConfirmedMessage message) {
    StringBuilder content =
        new StringBuilder("Lịch khám của bạn đã được xác nhận.")
            .append("\nThời gian: ")
            .append(DISPLAY_TIME.format(message.startAt().atZone(clock.getZone())))
            .append("\nCơ sở: ")
            .append(message.clinicName())
            .append("\nBác sĩ: ")
            .append(message.doctorName())
            .append("\nMã lịch hẹn: ")
            .append(message.appointmentCode());

    String preparation = message.preparationInstruction();
    if (preparation != null && !preparation.isBlank()) {
      content.append("\n\nHướng dẫn chuẩn bị:\n").append(preparation);
    }

    return NotificationRequest.forAllChannels(
        NotificationType.APPOINTMENT_CONFIRMED,
        message.patientId(),
        "Xác nhận lịch khám",
        content.toString(),
        message.appointmentCode());
  }
}
