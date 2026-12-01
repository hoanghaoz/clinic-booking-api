package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.payment.FakeVnpay.Answer;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** The scheduled run is off in the test profile; each test runs the job itself. */
@TestPropertySource(properties = "app.payment.vnpay.read-timeout=2s")
class PaymentQueryIntegrationTest extends AbstractVnpayIntegrationTest {
  private static final FakeVnpay VNPAY = FakeVnpay.start();

  @Autowired private PaymentQueryJob job;
  @Autowired private VnpayClient client;

  @DynamicPropertySource
  static void fakeGateway(DynamicPropertyRegistry registry) {
    registry.add("app.payment.vnpay.api-url", VNPAY::url);
  }

  /** The database is shared, so payments left by other tests are taken off the schedule. */
  @BeforeEach
  void onlyTheTestsOwnPaymentsAreDue() {
    jdbc.update("update payments set next_query_at = null");
    VNPAY.reset();
  }

  @Test
  void newPayment_shouldBeDueFiveMinutesAfterItWasSent() {
    Attempt attempt = attempt(book(100000));

    assertThat(nextQuery(attempt)).isEqualTo(sentAt(attempt).plus(5, ChronoUnit.MINUTES));
  }

  @Test
  void paymentNotYetDue_shouldNotBeAskedAbout() {
    Attempt attempt = attempt(book(100000));
    schedule(attempt, Instant.now().plusSeconds(60));

    job.queryPendingPayments();

    assertThat(VNPAY.requests).isEmpty();
    assertThat(payment(attempt)).containsEntry("query_attempts", 0);
  }

  @Test
  void query_shouldSendTheSignedRequestVnpayDocuments() {
    Attempt attempt = attempt(book(100000));

    ask(attempt);
    ask(attempt);

    var first = VNPAY.requests.getFirst();
    assertThat(first.method()).isEqualTo("POST");
    assertThat(first.contentType()).isEqualTo("application/json");
    Map<String, String> fields = first.fields();
    assertThat(fields.keySet())
        .containsExactlyInAnyOrder(
            "vnp_RequestId",
            "vnp_Version",
            "vnp_Command",
            "vnp_TmnCode",
            "vnp_TxnRef",
            "vnp_OrderInfo",
            "vnp_TransactionDate",
            "vnp_CreateDate",
            "vnp_IpAddr",
            "vnp_SecureHash");
    assertThat(fields)
        .containsEntry("vnp_Version", "2.1.0")
        .containsEntry("vnp_Command", "querydr")
        .containsEntry("vnp_TmnCode", "TESTTMN1")
        .containsEntry("vnp_TxnRef", attempt.reference())
        .containsEntry("vnp_OrderInfo", "Truy van giao dich " + attempt.reference())
        .containsEntry("vnp_TransactionDate", (String) payment(attempt).get("vnp_create_date"))
        .containsEntry("vnp_IpAddr", "127.0.0.1")
        .containsEntry("vnp_SecureHash", FakeVnpay.hash(FakeVnpay.QUERY_REQUEST_FIELDS, fields));
    assertThat(VnpayTime.parse(fields.get("vnp_CreateDate")))
        .isBetween(Instant.now().minusSeconds(60), Instant.now());
    // VNPAY refuses a request id it has seen the same day.
    assertThat(fields.get("vnp_RequestId")).matches("[0-9a-f]{32}");
    assertThat(VNPAY.requests.get(1).fields().get("vnp_RequestId"))
        .isNotEqualTo(fields.get("vnp_RequestId"));
  }

  @Test
  void paidTransaction_shouldBeRecorded_andConfirmTheAppointment() {
    Attempt attempt = attempt(book(100000));
    VNPAY.answers(signedRecord("00"));

    ask(attempt);

    assertThat(payment(attempt))
        .containsEntry("status", "SUCCEEDED")
        .containsEntry("provider_transaction_no", "14226112")
        .containsEntry("paid_at", Timestamp.from(Instant.parse("2026-12-01T03:00:05Z")))
        .containsEntry("query_attempts", 1);
    assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
    assertThat(confirmations(attempt.booked())).isEqualTo(1);
    assertThat(refunds(attempt)).isEmpty();
  }

  @Test
  void paidTransactionOfAClosedAppointment_shouldQueueARefund() {
    Attempt attempt = attempt(book(100000));
    jdbc.update(
        "update appointments set status = 'CANCELLED', hold_expires_at = null where id = ?",
        attempt.booked().id());
    VNPAY.answers(signedRecord("00"));

    ask(attempt);

    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertThat(refunds(attempt))
        .singleElement()
        .satisfies(refund -> assertThat(refund).containsEntry("status", "PENDING"));
  }

  @Test
  void failedTransaction_shouldBeRecorded_andLeaveTheAppointmentPayable() {
    Attempt attempt = attempt(book(100000));
    VNPAY.answers(signedRecord("02"));

    ask(attempt);

    assertThat(payment(attempt)).containsEntry("status", "FAILED").containsEntry("paid_at", null);
    assertThat(appointment(attempt.booked())).containsEntry("status", "HELD");
  }

  @Test
  void noPaymentYet_shouldBeAskedAgainLater() {
    for (Function<Map<String, String>, Answer> nothing : List.of(signedRecord("01"), notFound())) {
      Attempt attempt = attempt(book(100000));
      VNPAY.answers(nothing);
      askedBefore(attempt, 0);

      ask(attempt);

      assertThat(payment(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("query_attempts", 1);
      assertThat(nextQuery(attempt)).isEqualTo(sentAt(attempt).plus(11, ChronoUnit.MINUTES));
    }
  }

  @Test
  void noPaymentAtTheLastQuery_shouldCancelThePayment() {
    for (Function<Map<String, String>, Answer> nothing : List.of(signedRecord("01"), notFound())) {
      Attempt attempt = attempt(book(100000));
      VNPAY.answers(nothing);
      askedBefore(attempt, 4);

      ask(attempt);
      assertThat(payment(attempt)).containsEntry("status", "PENDING");

      ask(attempt);
      assertThat(payment(attempt))
          .containsEntry("status", "CANCELLED")
          .containsEntry("query_attempts", 6)
          .containsEntry("next_query_at", null);
    }
  }

  /** A query reports no response code of the payment, so the one from the notification stays. */
  @Test
  void decidingAPayment_shouldKeepWhatTheNotificationRecorded() {
    for (String[] expected : new String[][] {{"01", "CANCELLED"}, {"02", "FAILED"}}) {
      Attempt attempt = attempt(book(100000));
      send(result(attempt, "07", "07"));
      VNPAY.answers(altered(expected[0], fields -> fields.remove("vnp_TransactionNo")));
      askedBefore(attempt, 5);

      ask(attempt);

      assertThat(payment(attempt))
          .containsEntry("status", expected[1])
          .containsEntry("provider_response_code", "07")
          .containsEntry("provider_transaction_no", "14226112");
    }
  }

  @Test
  void cancellation_shouldNotUndoASuccessThatArrivedMeanwhile() {
    Attempt attempt = attempt(book(100000));
    VNPAY.answers(
        request -> {
          send(success(attempt));
          return signedRecord("01").apply(request);
        });
    askedBefore(attempt, 5);

    ask(attempt);

    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
  }

  /** The customer may have been charged: only a person can settle it once the queries run out. */
  @Test
  void doubtfulTransaction_shouldStayPending_evenAtTheLastQuery() {
    for (String status : List.of("04", "07", "05")) {
      Attempt attempt = attempt(book(100000));
      VNPAY.answers(signedRecord(status));
      askedBefore(attempt, 5);

      ask(attempt);

      assertThat(payment(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("next_query_at", null);
    }
  }

  /** Each is the last query, so an answer that was believed would have decided the payment. */
  @Test
  void answerThatCannotBeTrusted_shouldChangeNothing() {
    List<Function<Map<String, String>, Answer>> answers = new ArrayList<>();
    // No signature, and a signature over something else.
    answers.add(request -> Answer.of(FakeVnpay.record(request, "00")));
    answers.add(
        request -> {
          var tampered = FakeVnpay.signed(FakeVnpay.record(request, "02"));
          tampered.put("vnp_TransactionStatus", "00");
          return Answer.of(tampered);
        });
    // Signed, but about another payment or terminal.
    answers.add(altered("00", fields -> fields.put("vnp_TxnRef", "0".repeat(32))));
    answers.add(altered("00", fields -> fields.put("vnp_TmnCode", "OTHERTMN")));
    // Signed, but the query was not carried out.
    answers.add(altered("00", fields -> fields.put("vnp_ResponseCode", "99")));
    answers.add(altered("01", fields -> fields.put("vnp_ResponseCode", "94")));
    // A refund record is not the payment.
    answers.add(altered("00", fields -> fields.put("vnp_TransactionType", "02")));
    // The amount in dong, without the factor of 100, and no amount at all.
    answers.add(altered("00", fields -> fields.put("vnp_Amount", "30000")));
    answers.add(altered("00", fields -> fields.remove("vnp_Amount")));
    // "Not found" that nobody signed.
    answers.add(request -> Answer.of(Map.of("vnp_ResponseCode", "91")));
    answers.add(request -> Answer.of(Map.of()));

    for (var answer : answers) {
      Attempt attempt = attempt(book(100000));
      VNPAY.answers(answer);
      askedBefore(attempt, 5);

      ask(attempt);

      assertThat(payment(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("query_attempts", 6);
      assertThat(appointment(attempt.booked())).containsEntry("status", "HELD");
    }
  }

  @Test
  void errorOrUnreadableAnswer_shouldNotStopTheOtherQueries() {
    for (Answer broken :
        List.of(new Answer(500, "boom"), new Answer(200, "<html>"), new Answer(200, "null"))) {
      Attempt first = attempt(book(100000));
      Attempt second = attempt(book(100000));
      schedule(first, Instant.now().minusSeconds(20));
      schedule(second, Instant.now().minusSeconds(10));
      VNPAY.answers(
          request ->
              request.get("vnp_TxnRef").equals(first.reference())
                  ? broken
                  : signedRecord("00").apply(request));

      job.queryPendingPayments();

      assertThat(payment(first)).containsEntry("status", "PENDING");
      assertThat(payment(second)).containsEntry("status", "SUCCEEDED");
    }
  }

  /** The others would most likely wait out the same timeout, so they keep their queries. */
  @Test
  void noAnswerInTime_shouldEndTheRun() throws Exception {
    Attempt first = attempt(book(100000));
    Attempt second = attempt(book(100000));
    schedule(first, Instant.now().minusSeconds(20));
    schedule(second, Instant.now().minusSeconds(10));
    var release = new CountDownLatch(1);
    VNPAY.answers(
        request -> {
          await(release);
          return signedRecord("00").apply(request);
        });

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<?> run = executor.submit(job::queryPendingPayments);
      try {
        run.get(8, TimeUnit.SECONDS);
      } finally {
        release.countDown();
      }
    }

    assertThat(VNPAY.requests).hasSize(1);
    assertThat(payment(first)).containsEntry("status", "PENDING");
    assertThat(payment(second)).containsEntry("query_attempts", 0);
  }

  @Test
  void oneRun_shouldAskAboutAtMostTwentyPayments() {
    Attempt attempt = attempt(book(100000));
    schedule(attempt, Instant.now().minusSeconds(10));
    for (int i = 0; i < 20; i++) {
      String reference = UUID.randomUUID().toString().replace("-", "");
      jdbc.update(
          """
          insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, status,
            provider, provider_reference, idempotency_key, vnp_create_date, next_query_at)
          select ?, ?, invoice_id, kind, method, amount, 'PENDING', provider, ?, ?,
            vnp_create_date, next_query_at
          from payments where provider_reference = ?
          """,
          UUID.randomUUID(),
          "PT-" + reference,
          reference,
          reference,
          attempt.reference());
    }

    job.queryPendingPayments();

    assertThat(VNPAY.requests).hasSize(20);
    assertThat(VNPAY.requests.stream().map(r -> r.fields().get("vnp_TxnRef")).distinct())
        .hasSize(20);
  }

  @Test
  void secondRun_shouldNotAskAgainSoon() {
    Attempt attempt = attempt(book(100000));
    schedule(attempt, Instant.now().minusSeconds(10));

    job.queryPendingPayments();
    job.queryPendingPayments();

    assertThat(VNPAY.requests).hasSize(1);
  }

  @Test
  void decidedPayment_shouldNotBeAskedAbout() {
    for (String status : List.of("SUCCEEDED", "FAILED", "CANCELLED")) {
      Attempt attempt = attempt(book(100000));
      jdbc.update(
          "update payments set status = ? where provider_reference = ?",
          status,
          attempt.reference());

      ask(attempt);
    }

    assertThat(VNPAY.requests).isEmpty();
  }

  /** Another connection sees the claim and can lock the row while VNPAY has not answered. */
  @Test
  void claim_shouldBeCommitted_beforeVnpayIsCalled() {
    Attempt attempt = attempt(book(100000));
    var seen = new AtomicReference<Map<String, Object>>();
    VNPAY.answers(
        request -> {
          seen.set(
              jdbc.queryForMap(
                  "select query_attempts, next_query_at > now() as moved from payments"
                      + " where provider_reference = ? for update nowait",
                  attempt.reference()));
          return signedRecord("01").apply(request);
        });

    ask(attempt);

    assertThat(seen.get()).containsEntry("query_attempts", 1).containsEntry("moved", true);
  }

  @Test
  void paymentHeldByAnotherTransaction_shouldBeSkippedWithoutWaiting() throws Exception {
    Attempt attempt = attempt(book(100000));
    schedule(attempt, Instant.now().minusSeconds(10));

    try (var executor = Executors.newSingleThreadExecutor()) {
      transaction.executeWithoutResult(
          tx -> {
            jdbc.queryForObject(
                "select id from payments where provider_reference = ? for no key update",
                Long.class,
                attempt.reference());
            Future<?> run = executor.submit(job::queryPendingPayments);
            try {
              run.get(10, TimeUnit.SECONDS);
            } catch (Exception error) {
              throw new AssertionError("the run waited for the locked payment", error);
            }
          });
    }

    assertThat(VNPAY.requests).isEmpty();
  }

  @Test
  void client_shouldRefuseToCallVnpay_insideATransaction() {
    assertThatThrownBy(
            () -> transaction.execute(tx -> client.query("0".repeat(32), "20261201100000")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("transaction");
    assertThat(VNPAY.requests).isEmpty();
  }

  @Test
  void failureFromTheQuery_shouldNotUndoASuccessThatArrivedMeanwhile() {
    Attempt attempt = attempt(book(100000));
    VNPAY.answers(
        request -> {
          send(success(attempt));
          return signedRecord("02").apply(request);
        });

    ask(attempt);

    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
  }

  @Test
  void successFromBoth_shouldBeAppliedOnce() {
    Attempt attempt = attempt(book(100000));
    VNPAY.answers(
        request -> {
          send(success(attempt));
          return signedRecord("00").apply(request);
        });

    ask(attempt);

    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertThat(confirmations(attempt.booked())).isEqualTo(1);
    assertThat(refunds(attempt)).isEmpty();
  }

  @Test
  void successFromTheQuery_shouldStandOverAFailureThatArrivedMeanwhile() {
    Attempt attempt = attempt(book(100000));
    VNPAY.answers(
        request -> {
          send(result(attempt, "24", "02"));
          return signedRecord("00").apply(request);
        });

    ask(attempt);

    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
  }

  /** Makes the payment due and runs the job once. */
  private void ask(Attempt attempt) {
    schedule(attempt, Instant.now().minusSeconds(1));
    job.queryPendingPayments();
  }

  private void schedule(Attempt attempt, Instant at) {
    jdbc.update(
        "update payments set next_query_at = ? where provider_reference = ?",
        Timestamp.from(at),
        attempt.reference());
  }

  private void askedBefore(Attempt attempt, int times) {
    jdbc.update(
        "update payments set query_attempts = ? where provider_reference = ?",
        times,
        attempt.reference());
  }

  private Instant nextQuery(Attempt attempt) {
    Timestamp next = (Timestamp) payment(attempt).get("next_query_at");
    return next == null ? null : next.toInstant();
  }

  private Instant sentAt(Attempt attempt) {
    return VnpayTime.parse((String) payment(attempt).get("vnp_create_date"));
  }

  private static Function<Map<String, String>, Answer> signedRecord(String transactionStatus) {
    return altered(transactionStatus, fields -> {});
  }

  /** A record changed before it is signed, so only the change can make it unacceptable. */
  private static Function<Map<String, String>, Answer> altered(
      String transactionStatus, Consumer<Map<String, String>> change) {
    return request -> {
      Map<String, String> fields = FakeVnpay.record(request, transactionStatus);
      change.accept(fields);
      return Answer.of(FakeVnpay.signed(fields));
    };
  }

  private static Function<Map<String, String>, Answer> notFound() {
    return altered("", fields -> fields.put("vnp_ResponseCode", "91"));
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await(20, TimeUnit.SECONDS);
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
    }
  }
}
