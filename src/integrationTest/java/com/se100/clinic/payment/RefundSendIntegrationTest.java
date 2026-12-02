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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Sending refund requests. A request that may have reached VNPAY is never sent again: only the
 * outcome is asked for later.
 */
class RefundSendIntegrationTest extends AbstractVnpayGatewayIntegrationTest {

  @Autowired private RefundJob job;

  /** The database is shared, so refunds left by other tests are taken off the schedule. */
  @BeforeEach
  void onlyTheTestsOwnRefundsAreDue() {
    jdbc.update("update refunds set next_attempt_at = null");
  }

  @Test
  void queuedRefund_shouldBeDueAtOnce() {
    Instant before = Instant.now().minusSeconds(1);

    Attempt attempt = refundable();

    assertThat(((Timestamp) refund(attempt).get("next_attempt_at")).toInstant())
        .isBetween(before, Instant.now().plusSeconds(1));
  }

  @Test
  void refund_shouldBeSentAsVnpayDocuments() {
    Attempt attempt = refundable();

    job.sendPendingRefunds();

    var sent = refundRequests();
    assertThat(sent).hasSize(1);
    assertThat(sent.getFirst().method()).isEqualTo("POST");
    assertThat(sent.getFirst().contentType()).isEqualTo("application/json");
    Map<String, String> fields = sent.getFirst().fields();
    assertThat(fields.keySet())
        .containsExactlyInAnyOrder(
            "vnp_RequestId",
            "vnp_Version",
            "vnp_Command",
            "vnp_TmnCode",
            "vnp_TransactionType",
            "vnp_TxnRef",
            "vnp_Amount",
            "vnp_TransactionNo",
            "vnp_TransactionDate",
            "vnp_CreateBy",
            "vnp_CreateDate",
            "vnp_IpAddr",
            "vnp_OrderInfo",
            "vnp_SecureHash");
    assertThat(fields)
        .containsEntry("vnp_Version", "2.1.0")
        .containsEntry("vnp_Command", "refund")
        .containsEntry("vnp_TmnCode", "TESTTMN1")
        // The whole amount of the payment.
        .containsEntry("vnp_TransactionType", "02")
        .containsEntry("vnp_TxnRef", attempt.reference())
        // In hundredths of a dong, as in the payment request.
        .containsEntry("vnp_Amount", "3000000")
        .containsEntry("vnp_TransactionNo", "14226112")
        .containsEntry("vnp_TransactionDate", (String) payment(attempt).get("vnp_create_date"))
        .containsEntry("vnp_CreateBy", "system")
        .containsEntry("vnp_IpAddr", "127.0.0.1")
        .containsEntry("vnp_OrderInfo", "Hoan tien " + attempt.reference())
        .containsEntry("vnp_SecureHash", FakeVnpay.hash(FakeVnpay.REFUND_REQUEST_FIELDS, fields));
    assertThat(VnpayTime.parse(fields.get("vnp_CreateDate")))
        .isBetween(Instant.now().minusSeconds(60), Instant.now());
    // VNPAY refuses an id it has seen the same day, and the refund keeps the one that was sent.
    assertThat(fields.get("vnp_RequestId")).matches("[0-9a-f]{32}");
    assertThat(refund(attempt)).containsEntry("provider_reference", fields.get("vnp_RequestId"));
  }

  @Test
  void partOfThePayment_shouldBeSentAsAPartialRefund() {
    Attempt attempt = refundable();
    jdbc.update(
        "update refunds set amount = 12345 where payment_id = ?", payment(attempt).get("id"));

    job.sendPendingRefunds();

    assertThat(refundRequests().getFirst().fields())
        .containsEntry("vnp_TransactionType", "03")
        .containsEntry("vnp_Amount", "1234500");
  }

  /** What VNPAY accepted is not yet refunded: only asking about it later can say so. */
  @Test
  void acceptedRequest_shouldKeepTheClaim_andWaitForTheOutcome() {
    for (String[] answer : new String[][] {{"00", "05"}, {"00", "06"}, {"94", "05"}}) {
      VNPAY.requests.clear();
      VNPAY.answers(refundAnswer(answer[0], answer[1]));
      Attempt attempt = refundable();

      job.sendPendingRefunds();
      job.sendPendingRefunds();

      assertThat(refundRequests()).hasSize(1);
      Map<String, Object> refund = refund(attempt);
      assertThat(refund)
          .containsEntry("status", "PENDING")
          .containsEntry("request_attempts", 1)
          .containsEntry("failure_note", null)
          .containsEntry("refunded_at", null);
      Instant requested = ((Timestamp) refund.get("requested_at")).toInstant();
      assertThat(((Timestamp) refund.get("next_query_at")).toInstant())
          .isEqualTo(requested.plus(6, ChronoUnit.MINUTES));
      assertThat(refundSeenByThePatient(attempt)).containsEntry("status", "PENDING");
    }
  }

  @Test
  void answerThatIsNoAcceptance_shouldKeepTheClaim_andNoteWhatWasSaid() {
    for (String code : List.of("99", "95", "91", "03")) {
      VNPAY.requests.clear();
      VNPAY.answers(refundAnswer(code, "09"));
      Attempt attempt = refundable();

      job.sendPendingRefunds();
      job.sendPendingRefunds();

      assertThat(refundRequests()).hasSize(1);
      assertThat(refund(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("failure_note", "VNPAY answered response code " + code);
      assertThat(refund(attempt).get("requested_at")).isNotNull();
    }
  }

  @Test
  void answerThatCannotBeVerified_shouldKeepTheClaim_andSaySo() {
    List<Function<Map<String, String>, Answer>> answers =
        List.of(
            // No signature, and a signature over something else.
            request -> Answer.of(FakeVnpay.refundRecord(request, "05")),
            request -> {
              var tampered = FakeVnpay.signedRefund(FakeVnpay.refundRecord(request, "05"));
              tampered.put("vnp_TransactionStatus", "06");
              return Answer.of(tampered);
            },
            // Signed, but about another payment.
            request -> {
              var other = FakeVnpay.refundRecord(request, "05");
              other.put("vnp_TxnRef", "0".repeat(32));
              return Answer.of(FakeVnpay.signedRefund(other));
            });
    for (var answer : answers) {
      Attempt attempt = refundable();
      VNPAY.answers(answer);

      job.sendPendingRefunds();

      assertThat(refund(attempt))
          .containsEntry("failure_note", "VNPAY answer could not be verified")
          .satisfies(row -> assertThat(row.get("requested_at")).isNotNull());
    }
  }

  /** Whether the request arrived is not known, and a second one could refund twice. */
  @Test
  void requestThatMayHaveArrived_shouldKeepTheClaim_andNeverBeSentAgain() {
    List<Answer> unclear =
        List.of(
            new Answer(500, "boom"),
            new Answer(200, "<html>"),
            new Answer(200, "null"),
            Answer.DROP);
    for (Answer answer : unclear) {
      VNPAY.requests.clear();
      VNPAY.answers(request -> answer);
      Attempt attempt = refundable();

      job.sendPendingRefunds();
      job.sendPendingRefunds();

      assertThat(refundRequests()).hasSize(1);
      assertThat(refund(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("request_attempts", 1)
          .satisfies(
              row -> {
                assertThat(row.get("requested_at")).isNotNull();
                assertThat(row.get("failure_note")).isNotNull();
              });
    }
  }

  @Test
  void noAnswerInTime_shouldKeepTheClaim_andEndTheRun() throws Exception {
    Attempt first = refundable();
    Attempt second = refundable();
    jdbc.update(
        "update refunds set next_attempt_at = now() - interval '1 minute' where payment_id = ?",
        payment(first).get("id"));
    var release = new CountDownLatch(1);
    VNPAY.answers(
        request -> {
          await(release);
          return refundAnswer("00", "05").apply(request);
        });

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<?> run = executor.submit(job::sendPendingRefunds);
      try {
        run.get(8, TimeUnit.SECONDS);
      } finally {
        release.countDown();
      }
    }

    assertThat(refundRequests()).hasSize(1);
    assertThat(refund(first).get("requested_at")).isNotNull();
    assertThat(refund(first).get("failure_note")).isNotNull();
    assertThat(refund(second))
        .containsEntry("requested_at", null)
        .containsEntry("request_attempts", 0);
  }

  @Test
  void badAnswerToOne_shouldNotStopTheOthers() {
    Attempt first = refundable();
    Attempt second = refundable();
    jdbc.update(
        "update refunds set next_attempt_at = now() - interval '1 minute' where payment_id = ?",
        payment(first).get("id"));
    VNPAY.answers(
        request ->
            request.get("vnp_TxnRef").equals(first.reference())
                ? new Answer(500, "boom")
                : refundAnswer("00", "05").apply(request));

    job.sendPendingRefunds();

    assertThat(refundRequests()).hasSize(2);
    assertThat(refund(second)).containsEntry("failure_note", null);
  }

  @Test
  void refundThatIsNotToBeSent_shouldNotBeSent() {
    Attempt later = refundable();
    jdbc.update(
        "update refunds set next_attempt_at = now() + interval '1 minute' where payment_id = ?",
        payment(later).get("id"));
    Attempt otherProvider = refundable();
    jdbc.update(
        "update refunds set provider = 'CASH' where payment_id = ?",
        payment(otherProvider).get("id"));
    Attempt unpaid = refundable();
    jdbc.update("update payments set status = 'FAILED' where id = ?", payment(unpaid).get("id"));
    Attempt done = refundable();
    jdbc.update(
        "update refunds set status = 'SUCCEEDED' where payment_id = ?", payment(done).get("id"));
    Attempt claimed = refundable();
    jdbc.update(
        "update refunds set requested_at = now() where payment_id = ?", payment(claimed).get("id"));

    job.sendPendingRefunds();

    assertThat(refundRequests()).isEmpty();
  }

  /** Another connection sees the claim, and can lock the row, while VNPAY has not answered. */
  @Test
  void claim_shouldBeCommitted_beforeVnpayIsCalled() {
    Attempt attempt = refundable();
    var seen = new AtomicReference<Map<String, Object>>();
    VNPAY.answers(
        request -> {
          seen.set(
              jdbc.queryForMap(
                  "select request_attempts, provider_reference from refunds"
                      + " where payment_id = ? for update nowait",
                  payment(attempt).get("id")));
          return refundAnswer("00", "05").apply(request);
        });

    job.sendPendingRefunds();

    assertThat(seen.get())
        .containsEntry("request_attempts", 1)
        .containsEntry(
            "provider_reference", refundRequests().getFirst().fields().get("vnp_RequestId"));
  }

  @Test
  void secondRun_shouldNotSendWhatTheFirstIsSending() throws Exception {
    refundable();
    var arrived = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    VNPAY.answers(
        request -> {
          arrived.countDown();
          await(release);
          return refundAnswer("00", "05").apply(request);
        });

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<?> first = executor.submit(job::sendPendingRefunds);
      try {
        assertThat(arrived.await(10, TimeUnit.SECONDS)).isTrue();
        job.sendPendingRefunds();
      } finally {
        release.countDown();
      }
      first.get(10, TimeUnit.SECONDS);
    }

    assertThat(refundRequests()).hasSize(1);
  }

  @Test
  void refundHeldByAnotherTransaction_shouldBeSkippedWithoutWaiting() throws Exception {
    Attempt attempt = refundable();

    try (var executor = Executors.newSingleThreadExecutor()) {
      transaction.executeWithoutResult(
          tx -> {
            jdbc.queryForObject(
                "select id from refunds where payment_id = ? for no key update",
                Long.class,
                payment(attempt).get("id"));
            Future<?> run = executor.submit(job::sendPendingRefunds);
            try {
              run.get(10, TimeUnit.SECONDS);
            } catch (Exception error) {
              throw new AssertionError("the run waited for the locked refund", error);
            }
          });
    }

    assertThat(refundRequests()).isEmpty();
  }

  @Test
  void oneRun_shouldSendAtMostTwentyRefunds() {
    Attempt attempt = refundable();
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
            idempotency_key, next_attempt_at)
          select ?, ?, id, 'OTHER', 30000, 'PENDING', 'VNPAY', ?, now() - interval '1 minute'
          from payments where provider_reference = ?
          """,
          UUID.randomUUID(),
          "RF-" + reference,
          reference,
          reference);
    }
    VNPAY.answers(refundAnswer("00", "05"));

    job.sendPendingRefunds();

    assertThat(refundRequests()).hasSize(20);
    assertThat(refundRequests().stream().map(r -> r.fields().get("vnp_TxnRef")).distinct())
        .hasSize(20);
  }

  /** A paid deposit for an appointment that closed before the money arrived: a refund is queued. */
  private Attempt refundable() {
    Attempt attempt = attempt(book(100000));
    jdbc.update(
        "update appointments set status = 'CANCELLED', hold_expires_at = null where id = ?",
        attempt.booked().id());
    assertThat(send(success(attempt))).containsEntry("RspCode", "00");
    assertThat(refunds(attempt)).hasSize(1);
    return attempt;
  }

  private Map<String, Object> refund(Attempt attempt) {
    return refunds(attempt).getFirst();
  }

  private static List<FakeVnpay.Received> refundRequests() {
    return VNPAY.requests.stream()
        .filter(request -> "refund".equals(request.fields().get("vnp_Command")))
        .toList();
  }

  private static Function<Map<String, String>, Answer> refundAnswer(
      String responseCode, String transactionStatus) {
    return request -> {
      Map<String, String> fields = FakeVnpay.refundRecord(request, transactionStatus);
      fields.put("vnp_ResponseCode", responseCode);
      return Answer.of(FakeVnpay.signedRefund(fields));
    };
  }
}
