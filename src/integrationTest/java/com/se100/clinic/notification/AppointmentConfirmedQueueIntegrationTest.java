package com.se100.clinic.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.rabbitmq.client.GetResponse;
import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.notification.dtos.AppointmentConfirmedMessage;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Checks the broker side of the confirmation queue: a published message arrives in it, and a
 * rejected one moves to its own dead letter queue. Listeners are off so that none takes the message
 * before the test does.
 */
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class AppointmentConfirmedQueueIntegrationTest extends AbstractIntegrationTest {

  @ServiceConnection
  static final RabbitMQContainer RABBITMQ =
      new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.4.0-management-alpine"));

  static {
    RABBITMQ.start();
  }

  @Autowired private RabbitTemplate rabbitTemplate;

  @Test
  void rejectedConfirmation_shouldMoveToItsOwnDeadLetterQueue() {
    var message =
        new AppointmentConfirmedMessage(
            7L,
            "AP-123",
            Instant.parse("2026-12-20T18:30:00Z"),
            "BS. Nguyễn Văn A",
            "Cơ sở Thủ Đức",
            null);

    rabbitTemplate.convertAndSend(
        RabbitMQConfig.EXCHANGE, RabbitMQConfig.APPOINTMENT_CONFIRMED_ROUTING_KEY, message);

    Boolean rejected =
        rabbitTemplate.execute(
            channel -> {
              GetResponse delivery = null;
              // Routing is asynchronous, so poll briefly.
              for (int attempt = 0; attempt < 50 && delivery == null; attempt++) {
                delivery = channel.basicGet(RabbitMQConfig.APPOINTMENT_CONFIRMED_QUEUE, false);
                if (delivery == null) {
                  Thread.sleep(100);
                }
              }
              if (delivery == null) {
                return false;
              }
              channel.basicReject(delivery.getEnvelope().getDeliveryTag(), false);
              return true;
            });
    assertThat(rejected).as("message arrived in the confirmation queue").isTrue();

    AppointmentConfirmedMessage deadLettered =
        rabbitTemplate.receiveAndConvert(
            RabbitMQConfig.APPOINTMENT_CONFIRMED_DLQ,
            10_000,
            new ParameterizedTypeReference<AppointmentConfirmedMessage>() {});
    assertThat(deadLettered).isEqualTo(message);
  }
}
