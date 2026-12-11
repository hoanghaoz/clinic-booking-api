package com.se100.clinic.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.config.RabbitMQConfig;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/** The scheduled run is off in the test profile; each test runs the worker itself. */
@TestPropertySource(properties = "spring.rabbitmq.listener.simple.auto-startup=false")
class OutboxWorkerIntegrationTest extends AbstractIntegrationTest {

  /** No queue is bound to this key, so the broker returns the message. */
  private static final String UNROUTABLE_KEY = "outbox.test.nowhere";

  @ServiceConnection
  static final RabbitMQContainer RABBITMQ =
      new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.4.0-management-alpine"));

  static {
    RABBITMQ.start();
  }

  @Autowired private OutboxWorker worker;
  @Autowired private OutboxService outboxService;
  @Autowired private OutboxProperties properties;
  @Autowired private MeterRegistry registry;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transaction;

  @BeforeEach
  void clearOutbox() {
    jdbc.update("update outbox_messages set status = 'SENT' where status = 'PENDING'");
  }

  @Test
  void oneRun_shouldSendTheWholeBacklog_whenItIsLargerThanOneBatch() {
    List<Long> ids = enqueueMany(120, RabbitMQConfig.APPOINTMENT_CONFIRMED_ROUTING_KEY);

    worker.processOutboxMessages();

    assertThat(ids).allSatisfy(id -> assertThat(row(id)).containsEntry("status", "SENT"));
  }

  @Test
  void oneRun_shouldStopAfterOneBatch_whenNothingGetsThrough() {
    List<Long> ids = enqueueMany(120, UNROUTABLE_KEY);
    double failuresBefore = outboxFailures();

    worker.processOutboxMessages();

    assertThat(outboxFailures() - failuresBefore).isEqualTo(50);

    assertThat(ids).filteredOn(id -> row(id).get("attempt_count").equals(1)).hasSize(50);
    assertThat(ids).filteredOn(id -> row(id).get("attempt_count").equals(0)).hasSize(70);
  }

  @Test
  void deliveredMessage_shouldBeSent_countingOneAttempt() {
    long id = enqueue(RabbitMQConfig.APPOINTMENT_CONFIRMED_ROUTING_KEY);

    worker.processOutboxMessages();

    assertThat(row(id)).containsEntry("status", "SENT").containsEntry("attempt_count", 1);
    assertThat(row(id).get("sent_at")).isNotNull();
  }

  @Test
  void returnedMessage_shouldFail_onlyAfterTheFirstTryAndEveryRetry() {
    long id = enqueue(UNROUTABLE_KEY);

    for (int attempt = 1; attempt <= properties.maxRetries(); attempt++) {
      worker.processOutboxMessages();
      assertThat(row(id))
          .containsEntry("status", "PENDING")
          .containsEntry("attempt_count", attempt);
      makeDue(id);
    }
    worker.processOutboxMessages();

    assertThat(row(id))
        .containsEntry("status", "FAILED")
        .containsEntry("last_error", "Returned")
        .containsEntry("attempt_count", properties.maxRetries() + 1);
  }

  private double outboxFailures() {
    return registry.counter("job_failed", "task", "outbox_worker").count();
  }

  private List<Long> enqueueMany(int count, String routingKey) {
    return IntStream.range(0, count).mapToObj(_ -> enqueue(routingKey)).toList();
  }

  private long enqueue(String routingKey) {
    String ref = "outbox-test-" + UUID.randomUUID();
    transaction.executeWithoutResult(
        _ ->
            outboxService.createOutboxMessage(
                Map.of("ref", ref), RabbitMQConfig.EXCHANGE, routingKey));
    long id =
        jdbc.queryForObject(
            "select id from outbox_messages where payload ->> 'ref' = ?", Long.class, ref);
    makeDue(id);
    return id;
  }

  /** Long overdue, so the row is in the next batch whatever other tests left behind. */
  private void makeDue(long id) {
    jdbc.update(
        "update outbox_messages set next_attempt_at = now() - interval '1 year' where id = ?", id);
  }

  private Map<String, Object> row(long id) {
    return jdbc.queryForMap(
        "select status, attempt_count, last_error, sent_at from outbox_messages where id = ?", id);
  }
}
