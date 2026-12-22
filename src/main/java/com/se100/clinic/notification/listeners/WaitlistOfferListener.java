package com.se100.clinic.notification.listeners;

import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.notification.WaitlistNotificationService;
import com.se100.clinic.notification.dtos.WaitlistOfferMessage;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class WaitlistOfferListener {

  private static final Logger log = LoggerFactory.getLogger(WaitlistOfferListener.class);

  private final WaitlistNotificationService notifications;

  @RabbitListener(queues = RabbitMQConfig.WAITLIST_OFFER_QUEUE)
  public void handleWaitlistOffer(WaitlistOfferMessage message) {
    log.info(
        "Received waitlist offer notification for waitlist {} (patient {})",
        message.waitlistId(),
        message.patientId());
    notifications.dispatchOffer(message);
  }
}
