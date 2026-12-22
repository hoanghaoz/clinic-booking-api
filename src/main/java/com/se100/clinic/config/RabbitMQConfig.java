package com.se100.clinic.config;

import com.se100.clinic.shared.error.BusinessException;
import java.util.List;
import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.amqp.autoconfigure.RabbitListenerRetrySettingsCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitMQConfig {
  public static final String EXCHANGE = "notification.exchange";
  public static final String QUEUE = "notification.card-expiry.queue";
  public static final String ROUTING_KEY = "card.expiring";
  public static final String WAITLIST_OFFER_QUEUE = "notification.waitlist-offer.queue";
  public static final String WAITLIST_OFFER_ROUTING_KEY = "waitlist.offered";
  public static final String DLX = "notification.dlx";
  public static final String DLQ = "notification.card-expiry.dlq";
  public static final String WAITLIST_OFFER_DLQ = "notification.waitlist-offer.dlq";
  public static final String APPOINTMENT_CONFIRMED_QUEUE =
      "notification.appointment-confirmed.queue";
  public static final String APPOINTMENT_CONFIRMED_ROUTING_KEY = "appointment.confirmed";
  public static final String APPOINTMENT_CONFIRMED_DLQ = "notification.appointment-confirmed.dlq";

  public static final String APPOINTMENT_NOTICE_QUEUE = "notification.appointment-notice.queue";
  public static final String APPOINTMENT_NOTICE_ROUTING_KEY = "appointment.notice";
  public static final String APPOINTMENT_NOTICE_DLQ = "notification.appointment-notice.dlq";

  @Bean
  Queue appointmentNoticeQueue() {
    return QueueBuilder.durable(APPOINTMENT_NOTICE_QUEUE)
        .quorum()
        .deadLetterExchange(DLX)
        .deadLetterRoutingKey(APPOINTMENT_NOTICE_ROUTING_KEY)
        .build();
  }

  @Bean
  Queue appointmentNoticeDeadLetterQueue() {
    return QueueBuilder.durable(APPOINTMENT_NOTICE_DLQ).quorum().build();
  }

  @Bean
  Binding appointmentNoticeBinding() {
    return BindingBuilder.bind(appointmentNoticeQueue())
        .to(notificationExchange())
        .with(APPOINTMENT_NOTICE_ROUTING_KEY);
  }

  @Bean
  Binding appointmentNoticeDeadLetterBinding() {
    return BindingBuilder.bind(appointmentNoticeDeadLetterQueue())
        .to(deadLetterExchange())
        .with(APPOINTMENT_NOTICE_ROUTING_KEY);
  }

  @Bean
  DirectExchange notificationExchange() {
    return new DirectExchange(EXCHANGE);
  }

  @Bean
  DirectExchange deadLetterExchange() {
    return new DirectExchange(DLX);
  }

  // define a queue that receive message from the exchange, and if the message is rejected, it will
  // be sent to the dead letter exchange
  @Bean
  Queue cardExpiryQueue() {
    return QueueBuilder.durable(QUEUE)
        .quorum()
        .deadLetterExchange(DLX)
        .deadLetterRoutingKey(ROUTING_KEY)
        .build();
  }

  @Bean
  Queue deadLetterQueue() {
    return QueueBuilder.durable(DLQ).quorum().build();
  }

  @Bean
  Binding cardExpiryBinding() {
    return BindingBuilder.bind(cardExpiryQueue()).to(notificationExchange()).with(ROUTING_KEY);
  }

  @Bean
  Binding deadLetterBinding() {
    return BindingBuilder.bind(deadLetterQueue()).to(deadLetterExchange()).with(ROUTING_KEY);
  }

  @Bean
  Queue waitlistOfferQueue() {
    return QueueBuilder.durable(WAITLIST_OFFER_QUEUE)
        .quorum()
        .deadLetterExchange(DLX)
        .deadLetterRoutingKey(WAITLIST_OFFER_ROUTING_KEY)
        .build();
  }

  @Bean
  Queue appointmentConfirmedQueue() {
    return QueueBuilder.durable(APPOINTMENT_CONFIRMED_QUEUE)
        .quorum()
        .deadLetterExchange(DLX)
        .deadLetterRoutingKey(APPOINTMENT_CONFIRMED_ROUTING_KEY)
        .build();
  }

  @Bean
  Queue waitlistOfferDeadLetterQueue() {
    return QueueBuilder.durable(WAITLIST_OFFER_DLQ).quorum().build();
  }

  @Bean
  Binding waitlistOfferBinding() {
    return BindingBuilder.bind(waitlistOfferQueue())
        .to(notificationExchange())
        .with(WAITLIST_OFFER_ROUTING_KEY);
  }

  @Bean
  Binding waitlistOfferDeadLetterBinding() {
    return BindingBuilder.bind(waitlistOfferDeadLetterQueue())
        .to(deadLetterExchange())
        .with(WAITLIST_OFFER_ROUTING_KEY);
  }

  @Bean
  Queue appointmentConfirmedDeadLetterQueue() {
    return QueueBuilder.durable(APPOINTMENT_CONFIRMED_DLQ).quorum().build();
  }

  @Bean
  Binding appointmentConfirmedBinding() {
    return BindingBuilder.bind(appointmentConfirmedQueue())
        .to(notificationExchange())
        .with(APPOINTMENT_CONFIRMED_ROUTING_KEY);
  }

  @Bean
  Binding appointmentConfirmedDeadLetterBinding() {
    return BindingBuilder.bind(appointmentConfirmedDeadLetterQueue())
        .to(deadLetterExchange())
        .with(APPOINTMENT_CONFIRMED_ROUTING_KEY);
  }

  // Send/receive message bodies as JSON instead of Java serialization.
  @Bean
  MessageConverter jsonMessageConverter() {
    return new JacksonJsonMessageConverter();
  }

  // Business failures (for example "patient not found") never succeed on a retry, so they skip the
  // retries and go straight to the dead letter queue. Other errors (SMTP, database) are retried.
  @Bean
  RabbitListenerRetrySettingsCustomizer retrySettingsCustomizer() {
    return retrySettings -> retrySettings.setExceptionExcludes(List.of(BusinessException.class));
  }
}
