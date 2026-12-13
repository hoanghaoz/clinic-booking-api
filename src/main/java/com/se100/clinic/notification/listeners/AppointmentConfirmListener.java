package com.se100.clinic.notification.listeners;

import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.notification.AppointmentConfirmedNotificationFactory;
import com.se100.clinic.notification.NotificationDispatcher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class AppointmentConfirmListener {

  private final AppointmentConfirmedNotificationFactory factory;
  private final NotificationDispatcher dispatcher;

  @RabbitListener(queues = RabbitMQConfig.APPOINTMENT_CONFIRMED_QUEUE)
  public void handleAppointmentConfirmedNotification(
      com.se100.clinic.notification.dtos.AppointmentConfirmedMessage message) {
    // Log only the id, not the message body.
    log.info("Received appointment confirmed notification for patient {}", message.patientId());
    dispatcher.dispatch(factory.create(message));
  }
}
