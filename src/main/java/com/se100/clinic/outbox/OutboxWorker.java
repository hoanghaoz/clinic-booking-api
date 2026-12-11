package com.se100.clinic.outbox;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxWorker {
  private static final int BATCH_SIZE = 50;
  private final OutboxRepository outboxRepository;
  private final RabbitTemplate rabbitTemplate;
  private final Clock clock;
  private final OutboxProperties outboxProperties;
  private final TransactionTemplate transactionTemplate;
  private final Metrics metrics;

  @Scheduled(cron = "${app.outbox.cron:0 * * * * *}")
  void processOutboxMessages() {
    if (!outboxProperties.isEnabled()) return;
    List<OutboxMessage> batch;
    int delivered;
    // Keeps going while there is a backlog. A batch with nothing delivered means the broker is
    // probably down, so the rest waits for the next run instead of using up its retries.
    do {
      batch = claimBatch();
      delivered = relay(batch);
    } while (batch.size() == BATCH_SIZE && delivered > 0);
  }

  /** Publishes a claimed batch and returns how many of its messages the broker accepted. */
  private int relay(List<OutboxMessage> batch) {
    int delivered = 0;
    Map<OutboxMessage, CorrelationData> sent = new LinkedHashMap<>();
    for (OutboxMessage message : batch) {
      try {
        CorrelationData correlation = new CorrelationData(String.valueOf(message.getId()));
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setContentEncoding(StandardCharsets.UTF_8.name());
        Message body =
            new Message(message.getPayload().getBytes(StandardCharsets.UTF_8), properties);
        rabbitTemplate.send(message.getExchange(), message.getRoutingKey(), body, correlation);
        sent.put(message, correlation);
      } catch (AmqpException e) {
        log.error(
            "Failed to send outbox message {} to exchange {} with routing key {}. Will retry later. Error: {}",
            message.getId(),
            message.getExchange(),
            message.getRoutingKey(),
            e.getMessage());
        transactionTemplate.executeWithoutResult(
            _ -> scheduleRetry(message, e.getClass().getSimpleName()));
      }
    }

    for (Map.Entry<OutboxMessage, CorrelationData> entry : sent.entrySet()) {
      OutboxMessage message = entry.getKey();
      CorrelationData correlation = entry.getValue();
      try {
        CorrelationData.Confirm confirm = correlation.getFuture().get(5, TimeUnit.SECONDS);
        if (confirm.ack() && correlation.getReturned() == null) {
          transactionTemplate.executeWithoutResult(_ -> markSent(message));
          delivered++;
        } else {
          String reason = correlation.getReturned() != null ? "Returned" : "Nack";
          transactionTemplate.executeWithoutResult(_ -> scheduleRetry(message, reason));
        }
      } catch (Exception e) {
        log.error(
            "Failed to get confirmation for outbox message {}. Will retry later. Error: {}",
            message.getId(),
            e.getMessage());
        transactionTemplate.executeWithoutResult(
            _ -> scheduleRetry(message, e.getClass().getSimpleName()));
      }
    }
    return delivered;
  }

  private List<OutboxMessage> claimBatch() {
    List<OutboxMessage> claims =
        transactionTemplate.execute(
            tx -> {
              Instant now = clock.instant();
              List<OutboxMessage> messages =
                  outboxRepository.findOutboxMessageToProcess(now, BATCH_SIZE);
              if (!messages.isEmpty()) {
                List<Long> ids = messages.stream().map(OutboxMessage::getId).toList();
                Instant nextAttempt = now.plus(outboxProperties.retryDelay());
                var updated = outboxRepository.markNextAttemptAt(nextAttempt, ids);
              }
              return messages;
            });
    return claims == null ? List.of() : claims;
  }

  private void markSent(OutboxMessage message) {
    Instant now = clock.instant();
    var updated = outboxRepository.markSent(message.getId(), now);
    if (updated == 1) {
      log.info("Outbox message {} has been sent successfully.", message.getId());
    } else {
      log.warn(
          "Outbox message {} could not be marked as SENT. It may have been processed by another worker.",
          message.getId());
    }
  }

  private void scheduleRetry(OutboxMessage message, String error) {
    metrics.jobFailed(MetricsJob.OUTBOX_WORKER);
    var attempts = message.getAttemptCount();
    if (attempts + 1 > outboxProperties.maxRetries()) {
      var updated = outboxRepository.markFailed(message.getId(), error);
      if (updated == 1) {
        log.warn(
            "Outbox message {} has failed after {} attempts. Marked as FAILED.",
            message.getId(),
            attempts + 1);
      } else {
        log.warn(
            "Outbox message {} has failed after {} attempts, but could not mark as FAILED. It may have been processed by another worker.",
            message.getId(),
            attempts + 1);
      }
    } else {
      Instant nextAttempt = clock.instant().plus(outboxProperties.retryDelay());
      var updated = outboxRepository.reschedule(message.getId(), nextAttempt);
      if (updated == 1) {
        log.info(
            "Outbox message {} will be retried at {}. Attempt {}/{}",
            message.getId(),
            nextAttempt,
            attempts + 1,
            outboxProperties.maxRetries());
      } else {
        log.warn(
            "Outbox message {} could not be scheduled for retry. It may have been processed by another worker.",
            message.getId());
      }
    }
  }
}
