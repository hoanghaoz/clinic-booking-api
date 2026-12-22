package com.se100.clinic.notification;

import com.se100.clinic.notification.dtos.WaitlistOfferMessage;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationStatus;
import com.se100.clinic.notification.enums.NotificationType;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public entry point for sending and retrying waitlist priority offer notifications (NOTI-02) over
 * the shared IN_APP and EMAIL notification infrastructure.
 */
@Service
@RequiredArgsConstructor
public class WaitlistNotificationService {

  private static final Logger log = LoggerFactory.getLogger(WaitlistNotificationService.class);
  private static final int RETRY_BATCH_SIZE = 50;
  private static final List<NotificationStatus> RETRYABLE =
      List.of(NotificationStatus.PENDING, NotificationStatus.FAILED);

  private final WaitlistOfferNotificationFactory factory;
  private final NotificationDispatcher dispatcher;
  private final NotificationRepository notifications;
  private final EmailNotificationService emailNotificationService;
  private final Clock clock;

  /**
   * Sends the waitlist offer notification on all channels. Does not propagate delivery failures so
   * a temporary SMTP outage never rolls back the slot hold; failed emails stay FAILED in DB and are
   * retried by {@link #retryFailedOffers()} without duplicating delivered channels.
   *
   * @return true when all channels succeeded immediately, false when at least one channel failed
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public boolean notifyOffer(WaitlistOfferMessage message) {
    try {
      dispatcher.dispatch(factory.create(message));
      return true;
    } catch (RuntimeException error) {
      log.warn(
          "Waitlist offer notification had a delivery failure for waitlist {} (appointment {}): {}",
          message.waitlistId(),
          message.appointmentId(),
          error.getClass().getSimpleName());
      return false;
    }
  }

  /**
   * Dispatches and rethrows on failure — used by RabbitMQ listeners so broker retry and DLQ apply.
   */
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void dispatchOffer(WaitlistOfferMessage message) {
    dispatcher.dispatch(factory.create(message));
  }

  /**
   * Retries pending or failed WAITLIST_OFFER email notifications whose backoff has elapsed. Already
   * delivered notifications are skipped atomically by deduplication key.
   *
   * @return number of emails successfully delivered in this pass
   */
  public int retryFailedOffers() {
    List<String> keys =
        notifications.findRetryableKeys(
            NotificationChannel.EMAIL,
            NotificationType.WAITLIST_OFFER,
            RETRYABLE,
            clock.instant(),
            PageRequest.of(0, RETRY_BATCH_SIZE));
    int delivered = 0;
    for (String key : keys) {
      try {
        if (emailNotificationService.retryByDedupKey(key)) {
          delivered++;
        }
      } catch (RuntimeException error) {
        log.warn(
            "Waitlist offer email retry failed for key {}: {}",
            key,
            error.getClass().getSimpleName());
      }
    }
    return delivered;
  }
}
