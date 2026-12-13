package com.se100.clinic.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.AssertionsForClassTypes.assertThatThrownBy;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.outbox.enums.OutboxStatus;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

public class OutboxServiceIntegrationTest extends AbstractIntegrationTest {

  @Autowired private OutboxRepository outboxRepository;
  @Autowired private MessageConverter messageConverter;
  @Autowired private OutboxService outboxService;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private TransactionTemplate transactionTemplate;

  @Test
  void createOutbox_shouldStoreMessagePendingRow_whenCallerCommits() {
    String ref = "outbox-test" + UUID.randomUUID();

    transactionTemplate.executeWithoutResult(
        _ ->
            outboxService.createOutboxMessage(
                Map.of("ref", ref), RabbitMQConfig.EXCHANGE, RabbitMQConfig.ROUTING_KEY));

    Map<String, Object> outboxRow =
        jdbcTemplate.queryForMap("SELECT * FROM outbox_messages WHERE payload ->> 'ref' = ?", ref);
    assertThat(outboxRow).containsEntry("exchange", RabbitMQConfig.EXCHANGE);
    assertThat(outboxRow).containsEntry("routing_key", RabbitMQConfig.ROUTING_KEY);
    assertThat(outboxRow).containsEntry("status", OutboxStatus.PENDING.name());
    assertThat(outboxRow).containsEntry("attempt_count", 0);
  }

  @Test
  void createOutbox_shouldNotStoreMessage_whenCallerRollsBack() {
    String ref = "outbox-test" + UUID.randomUUID();

    transactionTemplate.executeWithoutResult(
        status -> {
          outboxService.createOutboxMessage(
              Map.of("ref", ref), RabbitMQConfig.EXCHANGE, RabbitMQConfig.ROUTING_KEY);
          status.setRollbackOnly();
        });

    Integer count =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) " + "FROM outbox_messages WHERE payload ->> 'ref' = ?",
            Integer.class,
            ref);
    assertThat(count).isEqualTo(0);
  }

  @Test
  void createOutbox_shouldThrowException_whenNoTransaction() {
    assertThatThrownBy(
            () ->
                outboxService.createOutboxMessage(
                    Map.of("ref", "outbox-test"),
                    RabbitMQConfig.EXCHANGE,
                    RabbitMQConfig.ROUTING_KEY))
        .isInstanceOf(IllegalTransactionStateException.class);
  }
}
