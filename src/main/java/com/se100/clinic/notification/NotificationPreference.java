package com.se100.clinic.notification;

import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import com.se100.clinic.shared.BaseAuditEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A user's explicit choice to receive (or not) one notification type on one channel. */
@Entity
@Table(
    name = "notification_preferences",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uq_notification_preferences_user_type_channel",
            columnNames = {"user_id", "type", "channel"}))
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class NotificationPreference extends BaseAuditEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "user_id", nullable = false)
  private Long userId;

  @Enumerated(EnumType.STRING)
  @Column(name = "type", nullable = false)
  private NotificationType type;

  @Enumerated(EnumType.STRING)
  @Column(name = "channel", nullable = false)
  private NotificationChannel channel;

  @Column(name = "enabled", nullable = false)
  private boolean enabled;

  NotificationPreference(
      Long userId, NotificationType type, NotificationChannel channel, boolean enabled) {
    this.userId = userId;
    this.type = type;
    this.channel = channel;
    this.enabled = enabled;
  }
}
