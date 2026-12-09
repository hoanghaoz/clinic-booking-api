package com.se100.clinic.notification;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class WaitlistOfferRetryJob {

  private static final Logger log = LoggerFactory.getLogger(WaitlistOfferRetryJob.class);
  private final WaitlistNotificationService notifications;

  @Scheduled(cron = "${app.notification.waitlist-retry-cron:*/30 * * * * *}")
  void retryFailedWaitlistOffers() {
    int delivered = notifications.retryFailedOffers();
    if (delivered > 0) {
      log.info("Delivered {} retried waitlist offer email notification(s)", delivered);
    }
  }
}
