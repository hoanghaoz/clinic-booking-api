package com.se100.clinic.notification;

import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.dtos.WaitlistOfferMessage;
import com.se100.clinic.notification.enums.NotificationType;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Builds the channel-independent notification for a priority waitlist slot offer (NOTI-02). */
@Component
@RequiredArgsConstructor
public class WaitlistOfferNotificationFactory {

  private static final DateTimeFormatter DATE_TIME =
      DateTimeFormatter.ofPattern("HH:mm 'ngày' dd/MM/yyyy");
  private static final DateTimeFormatter TIME_ONLY = DateTimeFormatter.ofPattern("HH:mm");

  private final Clock clock;

  public NotificationRequest create(WaitlistOfferMessage message) {
    var zone = clock.getZone();
    String visitStart = DATE_TIME.format(message.startAt().atZone(zone));
    String visitEnd = TIME_ONLY.format(message.endAt().atZone(zone));
    String deadline = DATE_TIME.format(message.offerExpiresAt().atZone(zone));

    String title = "Có chỗ trống ưu tiên từ danh sách chờ";
    String content =
        "Hệ thống đã tạm giữ chỗ cho bạn lúc "
            + visitStart
            + "–"
            + visitEnd
            + " với bác sĩ "
            + message.doctorName()
            + " tại "
            + message.clinicName()
            + " (mã giữ chỗ "
            + message.appointmentCode()
            + "). Vui lòng xác nhận trước "
            + deadline
            + " để hoàn tất đặt lịch.";

    // Unique per waitlist entry + offered appointment so retries never send duplicates.
    String dedupKey = "waitlist:" + message.waitlistId() + ":offer:" + message.appointmentId();

    return NotificationRequest.forAllChannels(
        NotificationType.WAITLIST_OFFER,
        message.patientId(),
        title,
        content,
        dedupKey,
        message.appointmentId(),
        message.waitlistId());
  }
}
