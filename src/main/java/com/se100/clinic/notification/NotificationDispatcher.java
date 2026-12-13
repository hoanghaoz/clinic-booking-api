package com.se100.clinic.notification;

import com.se100.clinic.notification.dtos.NotificationRequest;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.patient.PatientDtos.PatientContact;
import com.se100.clinic.patient.PatientService;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Sends a {@link NotificationRequest} through the channels it asks for (or all channels when it
 * does not say), minus the channels the recipient switched off for that type. Strategies are found
 * by the channel they declare, so a new channel only needs a new {@link NotificationStrategy} bean.
 */
@Service
public class NotificationDispatcher {

  private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

  private final Map<NotificationChannel, NotificationStrategy> strategyByChannel =
      new EnumMap<>(NotificationChannel.class);

  private final PatientService patientService;
  private final NotificationPreferenceService preferences;

  /** Spring passes in every NotificationStrategy bean (email, in-app, ...). */
  public NotificationDispatcher(
      List<NotificationStrategy> strategies,
      PatientService patientService,
      NotificationPreferenceService preferences) {
    this.patientService = patientService;
    this.preferences = preferences;
    for (NotificationStrategy strategy : strategies) {
      NotificationStrategy previous = strategyByChannel.put(strategy.channel(), strategy);
      if (previous != null) {
        throw new IllegalStateException("Two strategies handle channel " + strategy.channel());
      }
    }
  }

  /**
   * Sends the request on each wanted channel. A failing channel does not stop the others; after all
   * channels were tried, the first failure is rethrown so the message is retried. Channels that
   * already delivered skip the retry through their dedup key.
   */
  public void dispatch(NotificationRequest request) {
    RuntimeException firstFailure = null;

    List<NotificationStrategy> strategies = applyPreferences(request, strategiesFor(request));
    if (strategies.isEmpty()) {
      log.info("Skip notification {}: recipient turned off every channel", request.type());
      return;
    }

    for (NotificationStrategy strategy : strategies) {
      try {
        strategy.sendNotification(request);
      } catch (RuntimeException e) {
        log.warn("Notification {} failed on channel {}", request.type(), strategy.channel(), e);
        if (firstFailure == null) {
          firstFailure = e;
        } else {
          firstFailure.addSuppressed(e);
        }
      }
    }

    if (firstFailure != null) {
      throw firstFailure;
    }
  }

  /** The strategies the request wants: all of them, or only the channels it names. */
  private List<NotificationStrategy> strategiesFor(NotificationRequest request) {
    if (request.isForAllChannels()) {
      return List.copyOf(strategyByChannel.values());
    }
    return request.channels().stream().map(this::strategyFor).toList();
  }

  /**
   * Drops the channels the recipient switched off. Types the user cannot mute, and recipients
   * without an account (nowhere to store a choice), keep every channel.
   */
  private List<NotificationStrategy> applyPreferences(
      NotificationRequest request, List<NotificationStrategy> wanted) {
    if (!request.type().isUserMutable()) {
      return wanted;
    }
    Long userId =
        patientService.findContact(request.patientId()).map(PatientContact::userId).orElse(null);
    if (userId == null) {
      return wanted;
    }
    Set<NotificationChannel> allowed = preferences.allowedChannels(userId, request.type());
    return wanted.stream().filter(strategy -> allowed.contains(strategy.channel())).toList();
  }

  private NotificationStrategy strategyFor(NotificationChannel channel) {
    NotificationStrategy strategy = strategyByChannel.get(channel);
    if (strategy == null) {
      // Fail loudly: silently skipping would make the notification disappear.
      throw new IllegalArgumentException("No strategy for channel " + channel);
    }
    return strategy;
  }
}
