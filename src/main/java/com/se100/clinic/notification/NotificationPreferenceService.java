package com.se100.clinic.notification;

import com.se100.clinic.notification.NotificationDtos.PreferenceItem;
import com.se100.clinic.notification.NotificationDtos.PreferenceResponse;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import com.se100.clinic.shared.error.BusinessException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which channels a user wants each notification type on. Only types the user may mute (see {@link
 * NotificationType#isUserMutable()}) are configurable. A channel with no stored choice is on, so a
 * user who never opened the settings still receives everything.
 */
@Service
public class NotificationPreferenceService {

  private final NotificationPreferenceRepository repository;

  NotificationPreferenceService(NotificationPreferenceRepository repository) {
    this.repository = repository;
  }

  /** Every configurable (type, channel) pair of the user with its current state. */
  @Transactional(readOnly = true)
  public List<PreferenceResponse> list(Long userId) {
    Map<Key, Boolean> stored = new HashMap<>();
    for (NotificationPreference preference : repository.findByUserId(userId)) {
      stored.put(new Key(preference.getType(), preference.getChannel()), preference.isEnabled());
    }
    List<PreferenceResponse> result = new ArrayList<>();
    for (NotificationType type : NotificationType.values()) {
      if (!type.isUserMutable()) {
        continue;
      }
      for (NotificationChannel channel : NotificationChannel.values()) {
        result.add(
            new PreferenceResponse(
                type, channel, stored.getOrDefault(new Key(type, channel), true)));
      }
    }
    return result;
  }

  /**
   * Saves the given choices (the last one wins when a pair repeats) and returns the full state. A
   * type the user may not mute rejects the whole request, so nothing is half-applied.
   */
  @Transactional
  public List<PreferenceResponse> update(Long userId, List<PreferenceItem> items) {
    Map<Key, Boolean> wanted = new LinkedHashMap<>();
    for (PreferenceItem item : items) {
      if (!item.type().isUserMutable()) {
        throw new BusinessException(
            NotificationErrorCode.NOTIFICATION_TYPE_NOT_MUTABLE,
            "Không thể tắt loại thông báo " + item.type());
      }
      wanted.put(new Key(item.type(), item.channel()), item.enabled());
    }

    wanted.forEach(
        (key, enabled) ->
            repository
                .findByUserIdAndTypeAndChannel(userId, key.type(), key.channel())
                .ifPresentOrElse(
                    preference -> preference.setEnabled(enabled),
                    () ->
                        repository.save(
                            new NotificationPreference(
                                userId, key.type(), key.channel(), enabled))));
    return list(userId);
  }

  /**
   * The channels the user accepts for this type. Without any stored choice that is every channel; a
   * type the user cannot mute always gets every channel.
   */
  @Transactional(readOnly = true)
  public Set<NotificationChannel> allowedChannels(Long userId, NotificationType type) {
    Set<NotificationChannel> allowed = EnumSet.allOf(NotificationChannel.class);
    if (type.isUserMutable()) {
      repository.findDisabledChannels(userId, type).forEach(allowed::remove);
    }
    return allowed;
  }

  private record Key(NotificationType type, NotificationChannel channel) {}
}
