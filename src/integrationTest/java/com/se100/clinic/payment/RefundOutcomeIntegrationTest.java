package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.payment.FakeVnpay.Answer;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Asking VNPAY what became of a refund that was sent. Only this tells whether the money went back;
 * a refund is never sent a second time, whatever the answer.
 */
class RefundOutcomeIntegrationTest extends AbstractVnpayGatewayIntegrationTest {

  @Autowired private RefundQueryJob job;

  /** The database is shared, so refunds left by other tests are taken off the schedule. */
  @BeforeEach
  void onlyTheTestsOwnRefundsAreDue() {
    jdbc.update("update refunds set next_query_at = null");
  }

  @Test
  void query_shouldAskAboutThePaymentTheRefundWasMadeFrom() {
    Attempt attempt = sentRefund();

    ask(attempt);

    assertThat(VNPAY.requests).hasSize(1);
    Map<String, String> fields = VNPAY.requests.getFirst().fields();
    assertThat(fields)
        .containsEntry("vnp_Command", "querydr")
        .containsEntry("vnp_TxnRef", attempt.reference())
        .containsEntry("vnp_TransactionDate", (String) payment(attempt).get("vnp_create_date"))
        .containsEntry("vnp_SecureHash", FakeVnpay.hash(FakeVnpay.QUERY_REQUEST_FIELDS, fields));
    assertThat(refund(attempt)).containsEntry("query_attempts", 1);
  }

  @Test
  void refundedTransaction_shouldMakeTheRefundSucceed() {
    Attempt attempt = sentRefund();
    VNPAY.answers(outcome("02", "00", fields -> {}));

    ask(attempt);

    assertThat(refund(attempt))
        .containsEntry("status", "SUCCEEDED")
        .containsEntry("refunded_at", Timestamp.from(Instant.parse("2026-12-01T04:00:00Z")))
        .containsEntry("next_query_at", null)
        .containsEntry("failure_note", null);
    assertThat(refundSeenByThePatient(attempt)).containsEntry("status", "SUCCEEDED");
    // The refund is only asked about, never sent again.
    assertThat(sentRefundRequests()).isEmpty();
  }

  @Test
  void partOfThePayment_shouldMakeAPartialRefundSucceed() {
    Attempt attempt = sentRefund();
    jdbc.update(
        "update refunds set amount = 12345 where payment_id = ?", payment(attempt).get("id"));
    VNPAY.answers(outcome("03", "00", fields -> fields.put("vnp_Amount", "1234500")));

    ask(attempt);

    assertThat(refund(attempt)).containsEntry("status", "SUCCEEDED");
  }

  @Test
  void rejectedRefund_shouldFail_andNeedAPerson() {
    Attempt attempt = sentRefund();
    VNPAY.answers(outcome("02", "09", fields -> {}));

    ask(attempt);

    assertThat(refund(attempt))
        .containsEntry("status", "FAILED")
        .containsEntry("refunded_at", null)
        .containsEntry("next_query_at", null)
        .containsEntry("failure_note", "VNPAY rejected the refund, needs a person");
    assertThat(refundSeenByThePatient(attempt)).containsEntry("status", "FAILED");
    assertThat(sentRefundRequests()).isEmpty();
  }

  /** The bank is still at it: ask again later, and say nothing has been decided. */
  @Test
  void refundBeingProcessed_shouldStayPending_andBeAskedAgainLater() {
    for (String status : List.of("05", "06")) {
      Attempt attempt = sentRefund();
      VNPAY.answers(outcome("02", status, fields -> {}));

      ask(attempt);

      assertThat(refund(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("refunded_at", null)
          .containsEntry("failure_note", null);
      assertThat(nextQuery(attempt)).isEqualTo(requestedAt(attempt).plus(15, ChronoUnit.MINUTES));
    }
  }

  @Test
  void laterQueries_shouldFollowTheSchedule() {
    Attempt attempt = sentRefund();
    VNPAY.answers(outcome("02", "05", fields -> {}));

    ask(attempt);
    ask(attempt);
    ask(attempt);

    assertThat(refund(attempt)).containsEntry("query_attempts", 3);
    assertThat(nextQuery(attempt)).isEqualTo(requestedAt(attempt).plus(2, ChronoUnit.HOURS));
  }

  /** What cannot be believed or does not settle the matter changes nothing. */
  @Test
  void answerThatSettlesNothing_shouldLeaveTheRefundPending() {
    List<Function<Map<String, String>, Answer>> answers =
        List.of(
            // No refund recorded yet: the payment alone is still there.
            outcome("01", "00", fields -> {}),
            outcome("", "", fields -> fields.put("vnp_ResponseCode", "91")),
            outcome("02", "00", fields -> fields.put("vnp_ResponseCode", "99")),
            // A refund that did not go through cleanly, or whose state is unknown.
            outcome("02", "01", fields -> {}),
            outcome("02", "02", fields -> {}),
            outcome("02", "04", fields -> {}),
            outcome("02", "07", fields -> {}),
            outcome("02", "XX", fields -> {}),
            // Another amount than the one that was asked for.
            outcome("02", "00", fields -> fields.put("vnp_Amount", "2999900")),
            outcome("02", "00", fields -> fields.put("vnp_Amount", "x")),
            outcome("02", "09", fields -> fields.put("vnp_Amount", "2999900")),
            // Signed, but about another payment or terminal.
            outcome("02", "00", fields -> fields.put("vnp_TxnRef", "0".repeat(32))),
            outcome("02", "00", fields -> fields.put("vnp_TmnCode", "OTHERTMN")),
            // Not signed, or signed over something else.
            request -> Answer.of(FakeVnpay.record(request, "00")),
            request -> {
              var tampered = FakeVnpay.signed(refundOutcomeFields(request, "02", "09"));
              tampered.put("vnp_TransactionStatus", "00");
              return Answer.of(tampered);
            },
            request -> new Answer(500, "boom"),
            request -> new Answer(200, "<html>"),
            request -> Answer.DROP);
    for (var answer : answers) {
      Attempt attempt = sentRefund();
      VNPAY.answers(answer);

      ask(attempt);

      assertThat(refund(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("refunded_at", null)
          .containsEntry("query_attempts", 1)
          // Not the last query, so someone is still going to ask again.
          .containsEntry("failure_note", null)
          .satisfies(row -> assertThat(row.get("next_query_at")).isNotNull());
    }
    assertThat(sentRefundRequests()).isEmpty();
  }

  /** After the last query nobody else will look, so the refund is left for a person. */
  @Test
  void lastQueryThatSettlesNothing_shouldLeaveTheRefundToAPerson() {
    List<Function<Map<String, String>, Answer>> answers =
        List.of(
            outcome("01", "00", fields -> {}),
            outcome("02", "05", fields -> {}),
            request -> Answer.of(FakeVnpay.record(request, "00")),
            request -> new Answer(500, "boom"),
            request -> Answer.DROP);
    for (var answer : answers) {
      Attempt attempt = sentRefund();
      jdbc.update(
          "update refunds set query_attempts = 9, failure_note = 'VNPAY answered response code 95'"
              + " where payment_id = ?",
          payment(attempt).get("id"));
      VNPAY.answers(answer);

      ask(attempt);

      assertThat(refund(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("query_attempts", 10)
          .containsEntry("next_query_at", null)
          .satisfies(
              row ->
                  assertThat((String) row.get("failure_note"))
                      .startsWith("No result from VNPAY after 10 queries, needs a person")
                      .contains("VNPAY answered response code 95")
                      .hasSizeLessThanOrEqualTo(255));
    }
  }

  @Test
  void lastQueryThatSettles_shouldNotLeaveANote() {
    Attempt attempt = sentRefund();
    jdbc.update(
        "update refunds set query_attempts = 9 where payment_id = ?", payment(attempt).get("id"));
    VNPAY.answers(outcome("02", "00", fields -> {}));

    ask(attempt);

    assertThat(refund(attempt))
        .containsEntry("status", "SUCCEEDED")
        .containsEntry("failure_note", null);
  }

  @Test
  void refundThatIsNotToBeAskedAbout_shouldNotBeAskedAbout() {
    Attempt later = sentRefund();
    schedule(later, Instant.now().plusSeconds(60));
    Attempt unsent = sentRefund();
    jdbc.update(
        "update refunds set requested_at = null where payment_id = ?", payment(unsent).get("id"));
    Attempt otherProvider = sentRefund();
    jdbc.update(
        "update refunds set provider = 'CASH' where payment_id = ?",
        payment(otherProvider).get("id"));
    Attempt done = sentRefund();
    jdbc.update(
        "update refunds set status = 'SUCCEEDED' where payment_id = ?", payment(done).get("id"));
    Attempt failed = sentRefund();
    jdbc.update(
        "update refunds set status = 'FAILED' where payment_id = ?", payment(failed).get("id"));

    job.queryRefundOutcomes();

    assertThat(VNPAY.requests).isEmpty();
  }

  /** What was decided while VNPAY was being asked is not overwritten by the answer. */
  @Test
  void refundThatChangedMeanwhile_shouldKeepWhatItBecame() {
    Attempt attempt = sentRefund();
    schedule(attempt, Instant.now().minusSeconds(1));
    VNPAY.answers(
        request -> {
          jdbc.update(
              "update refunds set status = 'FAILED' where payment_id = ?",
              payment(attempt).get("id"));
          return outcome("02", "00", fields -> {}).apply(request);
        });

    job.queryRefundOutcomes();

    assertThat(refund(attempt))
        .containsEntry("status", "FAILED")
        .containsEntry("refunded_at", null);
  }

  @Test
  void noAnswerInTime_shouldEndTheRun_withoutLosingTheOthersQuery() throws Exception {
    Attempt first = sentRefund();
    Attempt second = sentRefund();
    schedule(first, Instant.now().minusSeconds(60));
    schedule(second, Instant.now().minusSeconds(1));
    var release = new CountDownLatch(1);
    VNPAY.answers(
        request -> {
          await(release);
          return outcome("02", "00", fields -> {}).apply(request);
        });

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<?> run = executor.submit(job::queryRefundOutcomes);
      try {
        run.get(8, TimeUnit.SECONDS);
      } finally {
        release.countDown();
      }
    }

    assertThat(VNPAY.requests).hasSize(1);
    assertThat(refund(first)).containsEntry("query_attempts", 1).containsEntry("status", "PENDING");
    assertThat(refund(second)).containsEntry("query_attempts", 0);
  }

  @Test
  void badAnswerToOne_shouldNotStopTheOthers() {
    Attempt first = sentRefund();
    Attempt second = sentRefund();
    schedule(first, Instant.now().minusSeconds(60));
    schedule(second, Instant.now().minusSeconds(1));
    VNPAY.answers(
        request ->
            request.get("vnp_TxnRef").equals(first.reference())
                ? new Answer(500, "boom")
                : outcome("02", "00", fields -> {}).apply(request));

    job.queryRefundOutcomes();

    assertThat(VNPAY.requests).hasSize(2);
    assertThat(refund(second)).containsEntry("status", "SUCCEEDED");
  }

  /** The query is counted and committed before VNPAY is called, so no other run repeats it. */
  @Test
  void query_shouldBeCountedAndCommitted_beforeVnpayIsCalled() {
    Attempt attempt = sentRefund();
    schedule(attempt, Instant.now().minusSeconds(1));
    var seen = new java.util.concurrent.atomic.AtomicReference<Map<String, Object>>();
    VNPAY.answers(
        request -> {
          seen.set(
              jdbc.queryForMap(
                  "select query_attempts, next_query_at from refunds"
                      + " where payment_id = ? for update nowait",
                  payment(attempt).get("id")));
          return outcome("02", "05", fields -> {}).apply(request);
        });

    job.queryRefundOutcomes();

    assertThat(seen.get()).containsEntry("query_attempts", 1);
    assertThat(((Timestamp) seen.get().get("next_query_at")).toInstant())
        .isAfter(Instant.now().plus(5, ChronoUnit.MINUTES));
  }

  @Test
  void secondRun_shouldNotAskWhatTheFirstIsAsking() throws Exception {
    Attempt attempt = sentRefund();
    schedule(attempt, Instant.now().minusSeconds(1));
    var arrived = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    VNPAY.answers(
        request -> {
          arrived.countDown();
          await(release);
          return outcome("02", "00", fields -> {}).apply(request);
        });

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<?> first = executor.submit(job::queryRefundOutcomes);
      try {
        assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
        job.queryRefundOutcomes();
      } finally {
        release.countDown();
      }
      first.get(10, TimeUnit.SECONDS);
    }

    assertThat(VNPAY.requests).hasSize(1);
    assertThat(refund(attempt)).containsEntry("status", "SUCCEEDED");
  }

  @Test
  void refundHeldByAnotherTransaction_shouldBeSkippedWithoutWaiting() throws Exception {
    Attempt attempt = sentRefund();
    schedule(attempt, Instant.now().minusSeconds(1));

    try (var executor = Executors.newSingleThreadExecutor()) {
      transaction.executeWithoutResult(
          tx -> {
            jdbc.queryForObject(
                "select id from refunds where payment_id = ? for no key update",
                Long.class,
                payment(attempt).get("id"));
            Future<?> run = executor.submit(job::queryRefundOutcomes);
            try {
              run.get(10, TimeUnit.SECONDS);
            } catch (Exception error) {
              throw new AssertionError("the run waited for the locked refund", error);
            }
          });
    }

    assertThat(VNPAY.requests).isEmpty();
  }

  @Test
  void oneRun_shouldAskAboutAtMostTwentyRefunds() {
    Attempt attempt = sentRefund();
    for (int i = 0; i < 20; i++) {
      String reference = UUID.randomUUID().toString().replace("-", "");
      jdbc.update(
          """
          insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, status,
            provider, provider_reference, idempotency_key, vnp_create_date,
            provider_transaction_no)
          select ?, ?, invoice_id, kind, method, amount, status, provider, ?, ?, vnp_create_date,
            provider_transaction_no
          from payments where provider_reference = ?
          """,
          UUID.randomUUID(),
          "PT-" + reference,
          reference,
          reference,
          attempt.reference());
      jdbc.update(
          """
          insert into refunds (public_id, code, payment_id, reason, amount, status, provider,
            idempotency_key, requested_at, request_attempts, next_query_at)
          select ?, ?, id, 'OTHER', 30000, 'PENDING', 'VNPAY', ?, now() - interval '7 minutes', 1,
            now() - interval '1 minute'
          from payments where provider_reference = ?
          """,
          UUID.randomUUID(),
          "RF-" + reference,
          reference,
          reference);
    }
    VNPAY.answers(outcome("02", "05", fields -> {}));

    job.queryRefundOutcomes();

    assertThat(VNPAY.requests).hasSize(20);
    assertThat(VNPAY.requests.stream().map(r -> r.fields().get("vnp_TxnRef")).distinct())
        .hasSize(20);
  }

  /** A paid deposit whose refund has been sent, the way the refund job leaves it. */
  private Attempt sentRefund() {
    Attempt attempt = attempt(book(100000));
    jdbc.update(
        "update appointments set status = 'CANCELLED', hold_expires_at = null where id = ?",
        attempt.booked().id());
    assertThat(send(success(attempt))).containsEntry("RspCode", "00");
    jdbc.update(
        """
        update refunds set requested_at = now() - interval '7 minutes', request_attempts = 1,
          provider_reference = ?, next_attempt_at = null, next_query_at = now() - interval '1 second'
        where payment_id = ?
        """,
        UUID.randomUUID().toString().replace("-", ""),
        payment(attempt).get("id"));
    assertThat(refunds(attempt)).hasSize(1);
    return attempt;
  }

  private void ask(Attempt attempt) {
    schedule(attempt, Instant.now().minusSeconds(1));
    job.queryRefundOutcomes();
  }

  private void schedule(Attempt attempt, Instant at) {
    jdbc.update(
        "update refunds set next_query_at = ? where payment_id = ?",
        Timestamp.from(at),
        payment(attempt).get("id"));
  }

  private Map<String, Object> refund(Attempt attempt) {
    return refunds(attempt).getFirst();
  }

  private Instant nextQuery(Attempt attempt) {
    return ((Timestamp) refund(attempt).get("next_query_at")).toInstant();
  }

  private Instant requestedAt(Attempt attempt) {
    return ((Timestamp) refund(attempt).get("requested_at")).toInstant();
  }

  private static List<FakeVnpay.Received> sentRefundRequests() {
    return VNPAY.requests.stream()
        .filter(request -> "refund".equals(request.fields().get("vnp_Command")))
        .toList();
  }

  /** What querydr answers about a payment that has been refunded, signed as VNPAY would. */
  private static Function<Map<String, String>, Answer> outcome(
      String transactionType, String transactionStatus, Consumer<Map<String, String>> change) {
    return request -> {
      Map<String, String> fields = refundOutcomeFields(request, transactionType, transactionStatus);
      change.accept(fields);
      return Answer.of(FakeVnpay.signed(fields));
    };
  }

  private static Map<String, String> refundOutcomeFields(
      Map<String, String> request, String transactionType, String transactionStatus) {
    Map<String, String> fields = FakeVnpay.record(request, transactionStatus);
    fields.put("vnp_TransactionType", transactionType);
    fields.put("vnp_PayDate", "20261201110000");
    return fields;
  }
}
