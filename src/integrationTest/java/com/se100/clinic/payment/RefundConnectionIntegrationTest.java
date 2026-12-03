package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Nothing listens where VNPAY should be: the request certainly never left, so it may be retried.
 */
class RefundConnectionIntegrationTest extends AbstractVnpayIntegrationTest {

  private static final List<Duration> WAITS =
      List.of(
          Duration.ofMinutes(1),
          Duration.ofMinutes(5),
          Duration.ofMinutes(30),
          Duration.ofMinutes(30));

  @Autowired private RefundJob job;

  @DynamicPropertySource
  static void nothingListens(DynamicPropertyRegistry registry) throws IOException {
    int port;
    try (var socket = new ServerSocket(0)) {
      port = socket.getLocalPort();
    }
    registry.add("app.payment.vnpay.api-url", () -> "http://127.0.0.1:" + port + "/transaction");
  }

  @BeforeEach
  void onlyTheTestsOwnRefundsAreDue() {
    jdbc.update("update refunds set next_attempt_at = null");
  }

  @Test
  void refusedConnection_shouldReleaseTheRefund_andRetryLater() {
    Attempt attempt = refundable();

    for (int tried = 1; tried <= 5; tried++) {
      jdbc.update(
          "update refunds set next_attempt_at = now() - interval '1 second' where payment_id = ?",
          payment(attempt).get("id"));
      Instant before = Instant.now();

      job.sendPendingRefunds();

      Instant after = Instant.now();
      Map<String, Object> refund = refunds(attempt).getFirst();
      assertThat(refund)
          .containsEntry("status", "PENDING")
          .containsEntry("request_attempts", tried)
          .containsEntry("requested_at", null)
          .containsEntry("provider_reference", null)
          .containsEntry("next_query_at", null);
      if (tried < 5) {
        Duration wait = WAITS.get(tried - 1);
        assertThat(((Timestamp) refund.get("next_attempt_at")).toInstant())
            .isBetween(before.plus(wait), after.plus(wait));
        assertThat(refund.get("failure_note")).isEqualTo("No connection to VNPAY, will retry");
      } else {
        assertThat(refund.get("next_attempt_at")).isNull();
        assertThat(refund.get("failure_note"))
            .isEqualTo("No connection to VNPAY after 5 attempts, needs a person");
      }
    }

    job.sendPendingRefunds();
    assertThat(refunds(attempt).getFirst()).containsEntry("request_attempts", 5);
  }

  @Test
  void refusedConnection_shouldEndTheRun() {
    Attempt first = refundable();
    Attempt second = refundable();
    jdbc.update(
        "update refunds set next_attempt_at = now() - interval '1 minute' where payment_id = ?",
        payment(first).get("id"));

    job.sendPendingRefunds();

    assertThat(refunds(first).getFirst()).containsEntry("request_attempts", 1);
    assertThat(refunds(second).getFirst()).containsEntry("request_attempts", 0);
  }

  private Attempt refundable() {
    Attempt attempt = attempt(book(100000));
    jdbc.update(
        "update appointments set status = 'CANCELLED', hold_expires_at = null where id = ?",
        attempt.booked().id());
    assertThat(send(success(attempt))).containsEntry("RspCode", "00");
    return attempt;
  }
}
