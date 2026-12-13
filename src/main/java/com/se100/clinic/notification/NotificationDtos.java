package com.se100.clinic.notification;

import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request/response records of the in-app notification API. */
public final class NotificationDtos {

  private NotificationDtos() {}

  @Schema(requiredProperties = {"publicId", "type", "title", "content", "createdAt"})
  public record NotificationResponse(
      UUID publicId,
      NotificationType type,
      String title,
      String content,
      Instant createdAt,
      @Schema(description = "Thời điểm đã đọc; null nghĩa là chưa đọc") Instant readAt) {

    static NotificationResponse from(Notification notification) {
      return new NotificationResponse(
          notification.getPublicId(),
          notification.getType(),
          notification.getTitle(),
          notification.getContent(),
          notification.getCreatedAt(),
          notification.getReadAt());
    }
  }

  @Schema(requiredProperties = {"unreadCount"})
  public record UnreadCountResponse(long unreadCount) {}

  @Schema(requiredProperties = {"updated"})
  public record MarkAllReadResponse(
      @Schema(description = "Số thông báo vừa được đánh dấu đã đọc") int updated) {}

  @Schema(requiredProperties = {"type", "channel", "enabled"})
  public record PreferenceResponse(
      NotificationType type,
      NotificationChannel channel,
      @Schema(description = "true: nhận thông báo loại này qua kênh này") boolean enabled) {}

  public record PreferenceItem(
      @NotNull(message = "Loại thông báo không được để trống") NotificationType type,
      @NotNull(message = "Kênh không được để trống") NotificationChannel channel,
      @NotNull(message = "Trạng thái bật/tắt không được để trống") Boolean enabled) {}

  public record PreferenceUpdateRequest(
      @NotEmpty(message = "Danh sách tùy chọn không được để trống")
          List<@Valid @NotNull PreferenceItem> preferences) {}
}
