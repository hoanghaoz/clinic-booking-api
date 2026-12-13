package com.se100.clinic.notification;

import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface NotificationPreferenceRepository extends JpaRepository<NotificationPreference, Long> {

  List<NotificationPreference> findByUserId(Long userId);

  Optional<NotificationPreference> findByUserIdAndTypeAndChannel(
      Long userId, NotificationType type, NotificationChannel channel);

  /** The channels the user switched off for one type. */
  @Query(
      """
      SELECT p.channel FROM NotificationPreference p
      WHERE p.userId = :userId AND p.type = :type AND p.enabled = false
      """)
  List<NotificationChannel> findDisabledChannels(Long userId, NotificationType type);
}
