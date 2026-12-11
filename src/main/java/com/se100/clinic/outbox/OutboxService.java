package com.se100.clinic.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OutboxService {
  private final OutboxRepository outboxRepository;
  private final Clock clock;
  // The JSON converter from RabbitMQConfig, so the stored text is what goes on the wire.
  private final MessageConverter messageConverter;

  /** Joins the caller's transaction: the message is stored if and only if the caller commits. */
  @Transactional(propagation = Propagation.MANDATORY)
  public void createOutboxMessage(Object payload, String exchange, String routingKey) {
    Message wire = messageConverter.toMessage(payload, new MessageProperties());

    OutboxMessage message = new OutboxMessage();
    message.setPayload(new String(wire.getBody(), StandardCharsets.UTF_8));
    message.setExchange(exchange);
    message.setRoutingKey(routingKey);
    message.setNextAttemptAt(clock.instant());
    outboxRepository.save(message);
  }
}
