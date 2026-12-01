package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;

/**
 * The calls VNPAY makes to the server. They are signed here with the test secret; the signing
 * itself is checked against independent vectors in {@code VnpaySignerTest}.
 */
class VnpayIpnIntegrationTest extends AbstractPaymentIntegrationTest {
  private static final String IPN = PAYMENTS + "/vnpay/ipn";

  @Autowired private VnpaySigner signer;

  /** A payment the patient has opened on VNPAY. */
  private record Attempt(Booked booked, String reference, String amountSent) {}

  @Test
  void successfulPayment_shouldBeRecorded_andConfirmTheAppointment() {
    Attempt attempt = attempt(book(100000));

    var response = send(success(attempt));

    assertThat(response).isEqualTo(Map.of("RspCode", "00", "Message", "Confirm Success"));
    assertThat(payment(attempt))
        .containsEntry("status", "SUCCEEDED")
        .containsEntry("provider_transaction_no", "14226112")
        .containsEntry("provider_response_code", "00")
        .containsEntry("paid_at", Timestamp.from(Instant.parse("2026-12-01T03:00:05Z")));
    assertThat(appointment(attempt.booked()))
        .containsEntry("status", "CONFIRMED")
        .containsEntry("hold_expires_at", null);
    assertThat(
            jdbc.queryForList(
                "select actor, old_status, new_status from appointment_histories"
                    + " where appointment_id = ? and action = 'CONFIRMED'",
                attempt.booked().id()))
        .containsExactly(
            Map.of("actor", "SYSTEM", "old_status", "HELD", "new_status", "CONFIRMED"));
    assertThat(
            jdbc.queryForObject(
                "select count(*) from appointment_slots"
                    + " where appointment_id = ? and released_at is null",
                Integer.class,
                attempt.booked().id()))
        .isEqualTo(2);
    assertThat(refunds(attempt)).isEmpty();
  }

  @Test
  void repeatedCall_shouldAnswerAlreadyConfirmed_andChangeNothing() {
    Attempt attempt = attempt(book(100000));
    send(success(attempt));

    var repeated = send(success(attempt));

    assertThat(repeated).isEqualTo(Map.of("RspCode", "02", "Message", "Order already confirmed"));
    assertThat(confirmations(attempt.booked())).isEqualTo(1);
  }

  /**
   * Eight copies of one call, all made to wait until every one of them has read the payment as
   * pending. Only the conditional update can tell them apart.
   */
  @Test
  void simultaneousCalls_shouldApplyThePaymentOnce() throws Exception {
    Attempt attempt = attempt(book(100000));
    Map<String, String> call = success(attempt);
    List<String> answers = new ArrayList<>();

    try (var executor = Executors.newFixedThreadPool(8)) {
      List<Future<Map<String, String>>> calls =
          transaction.execute(
              tx -> {
                lockAppointment(attempt.booked());
                var started = new ArrayList<Future<Map<String, String>>>();
                for (int i = 0; i < 8; i++) {
                  started.add(executor.submit(() -> send(call)));
                }
                awaitBlockedSessions(8);
                return started;
              });
      for (var future : calls) {
        answers.add(future.get(20, TimeUnit.SECONDS).get("RspCode"));
      }
    }

    assertThat(answers).containsExactlyInAnyOrder("00", "02", "02", "02", "02", "02", "02", "02");
    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertThat(confirmations(attempt.booked())).isEqualTo(1);
  }

  @Test
  void wrongSignature_shouldBeRefused_beforeAnythingIsRead() {
    Attempt attempt = attempt(book(100000));
    String signed = query(success(attempt));

    assertThat(sendQuery(signed.replace("vnp_BankCode=NCB", "vnp_BankCode=XYZ")))
        .isEqualTo(Map.of("RspCode", "97", "Message", "Invalid signature"));
    assertThat(sendQuery(signed.substring(0, signed.indexOf("&vnp_SecureHash"))))
        .containsEntry("RspCode", "97");
    assertThat(sendQuery("vnp_TxnRef=unknown")).containsEntry("RspCode", "97");
    assertUntouched(attempt);
  }

  @Test
  void unknownPayment_shouldAnswerOrderNotFound() {
    Attempt attempt = attempt(book(100000));

    assertThat(send(with(success(attempt), "vnp_TxnRef", "0".repeat(32))))
        .isEqualTo(Map.of("RspCode", "01", "Message", "Order not found"));
    assertThat(send(without(success(attempt), "vnp_TxnRef"))).containsEntry("RspCode", "01");
    // Another merchant's terminal.
    assertThat(send(with(success(attempt), "vnp_TmnCode", "OTHERTMN")))
        .containsEntry("RspCode", "01");
    assertUntouched(attempt);
  }

  @Test
  void wrongAmount_shouldBeRefused() {
    Attempt attempt = attempt(book(100000));
    assertThat(attempt.amountSent()).isEqualTo("3000000");

    // The amount in dong, without the factor of 100.
    for (String amount : List.of("30000", "2999999", "300000000", "abc")) {
      assertThat(send(with(success(attempt), "vnp_Amount", amount)))
          .isEqualTo(Map.of("RspCode", "04", "Message", "invalid amount"));
    }
    assertThat(send(without(success(attempt), "vnp_Amount"))).containsEntry("RspCode", "04");
    assertUntouched(attempt);
  }

  @Test
  void failedPayment_shouldBeRecorded_andLeaveTheAppointmentPayable() {
    Attempt attempt = attempt(book(100000));

    assertThat(send(result(attempt, "24", "02"))).containsEntry("RspCode", "00");

    assertThat(payment(attempt))
        .containsEntry("status", "FAILED")
        .containsEntry("provider_response_code", "24")
        .containsEntry("paid_at", null);
    assertThat(appointment(attempt.booked())).containsEntry("status", "HELD");
    assertThat(send(result(attempt, "24", "02"))).containsEntry("RspCode", "02");
    assertThat(pay(attempt.booked().token(), attempt.booked().publicId()).getStatusCode().value())
        .isEqualTo(201);
  }

  @Test
  void success_shouldNeedBothTheResponseCodeAndTheTransactionStatus() {
    for (String[] codes : new String[][] {{"00", "02"}, {"24", "00"}}) {
      Attempt attempt = attempt(book(100000));

      send(result(attempt, codes[0], codes[1]));

      assertThat(payment(attempt)).containsEntry("status", "FAILED");
      assertThat(appointment(attempt.booked())).containsEntry("status", "HELD");
    }
  }

  /** The customer may have been charged, so the payment is neither paid nor failed yet. */
  @Test
  void doubtfulResult_shouldStayPending_withItsCodeRecorded() {
    for (String[] codes : new String[][] {{"07", "07"}, {"00", "07"}, {"99", "04"}}) {
      Attempt attempt = attempt(book(100000));

      assertThat(send(result(attempt, codes[0], codes[1]))).containsEntry("RspCode", "00");

      assertThat(payment(attempt))
          .containsEntry("status", "PENDING")
          .containsEntry("provider_response_code", codes[0]);
      assertThat(appointment(attempt.booked())).containsEntry("status", "HELD");
    }
  }

  @Test
  void lateSuccess_shouldStillBeApplied_toAFailedOrCancelledPayment() {
    for (String earlier : List.of("FAILED", "CANCELLED")) {
      Attempt attempt = attempt(book(100000));
      jdbc.update(
          "update payments set status = ? where provider_reference = ?",
          earlier,
          attempt.reference());

      assertThat(send(success(attempt))).containsEntry("RspCode", "00");

      assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
      assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
    }
  }

  @Test
  void failureAfterSuccess_shouldChangeNothing() {
    Attempt attempt = attempt(book(100000));
    send(success(attempt));

    assertThat(send(result(attempt, "24", "02"))).containsEntry("RspCode", "02");

    assertThat(payment(attempt))
        .containsEntry("status", "SUCCEEDED")
        .containsEntry("provider_response_code", "00");
  }

  @Test
  void depositForAnAlreadyConfirmedAppointment_shouldBeAccepted() {
    Booked booked = book(100000);
    jdbc.update(
        "update appointments set status = 'CONFIRMED', hold_expires_at = null where id = ?",
        booked.id());
    Attempt attempt = attempt(booked);

    assertThat(send(success(attempt))).containsEntry("RspCode", "00");

    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertThat(confirmations(booked)).isZero();
    assertThat(refunds(attempt)).isEmpty();
  }

  /** The hold ran out but its slots are still held, so the money is still good for them. */
  @Test
  void paymentArrivingAfterTheHoldRanOut_shouldConfirm_whileTheSlotsAreStillHeld() {
    Attempt attempt = attempt(book(100000));
    expireHold(attempt.booked());

    assertThat(send(success(attempt))).containsEntry("RspCode", "00");

    assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
  }

  @Test
  void moneyForAClosedAppointment_shouldBeRecorded_andWaitForARefund() {
    for (String status : List.of("CANCELLED", "EXPIRED")) {
      Attempt attempt = attempt(book(100000));
      jdbc.update(
          "update appointments set status = ?, hold_expires_at = null where id = ?",
          status,
          attempt.booked().id());

      assertThat(send(success(attempt))).containsEntry("RspCode", "00");
      assertThat(send(success(attempt))).containsEntry("RspCode", "02");

      assertThat(payment(attempt))
          .containsEntry("status", "SUCCEEDED")
          .containsEntry("paid_at", Timestamp.from(Instant.parse("2026-12-01T03:00:05Z")));
      assertThat(appointment(attempt.booked())).containsEntry("status", status);
      assertOnePendingRefund(attempt, "OTHER");
    }
  }

  /** The page stays open after the patient cancels, so the money can still arrive. */
  @Test
  void paymentAfterThePatientCancelled_shouldBeRefunded() {
    Attempt attempt = attempt(book(100000));
    var cancelled =
        request(
            HttpMethod.PATCH,
            "/api/v1/appointments/me/" + attempt.booked().publicId(),
            attempt.booked().token(),
            Map.of("action", "CANCEL", "reason", "Đổi kế hoạch"));
    assertThat(cancelled.getStatusCode().value()).isEqualTo(200);

    assertThat(send(success(attempt))).containsEntry("RspCode", "00");

    assertThat(appointment(attempt.booked())).containsEntry("status", "CANCELLED");
    assertOnePendingRefund(attempt, "OTHER");
    assertThat(refundSeenByThePatient(attempt))
        .containsEntry("status", "PENDING")
        .containsEntry("refundedAt", null);
  }

  @Test
  void secondPaymentOfTheSameDeposit_shouldBeRefundedAsAnOverpayment() {
    Booked booked = book(100000);
    Attempt first = attempt(booked);
    Attempt second = attempt(booked);
    send(success(first));

    assertThat(send(success(second))).containsEntry("RspCode", "00");

    assertThat(payment(first)).containsEntry("status", "SUCCEEDED");
    assertThat(payment(second)).containsEntry("status", "SUCCEEDED");
    assertThat(refunds(first)).isEmpty();
    assertOnePendingRefund(second, "OVERPAYMENT");
    assertThat(appointment(booked)).containsEntry("status", "CONFIRMED");
    assertThat(confirmations(booked)).isEqualTo(1);
    // The money waiting to go back does not leave the deposit unpaid.
    assertThat(pay(booked.token(), booked.publicId()).getBody())
        .containsEntry("code", "DEPOSIT_ALREADY_PAID");
  }

  /**
   * Both calls are held at the patient lock until each has marked its own payment as paid, so
   * neither saw the other's money before taking the lock.
   */
  @Test
  void simultaneousPaymentsOfTheSameDeposit_shouldRefundExactlyOne() throws Exception {
    Booked booked = book(100000);
    Attempt first = attempt(booked);
    Attempt second = attempt(booked);

    try (var executor = Executors.newFixedThreadPool(2)) {
      List<Future<Map<String, String>>> calls =
          transaction.execute(
              tx -> {
                lockPatient(booked);
                var started =
                    List.of(
                        executor.submit(() -> send(success(first))),
                        executor.submit(() -> send(success(second))));
                awaitBlockedSessions(2);
                return started;
              });
      for (var call : calls) {
        assertThat(call.get(15, TimeUnit.SECONDS)).containsEntry("RspCode", "00");
      }
    }

    var all = new ArrayList<>(refunds(first));
    all.addAll(refunds(second));
    assertThat(all)
        .singleElement()
        .satisfies(r -> assertThat(r).containsEntry("reason", "OVERPAYMENT"));
    assertThat(appointment(booked)).containsEntry("status", "CONFIRMED");
    assertThat(confirmations(booked)).isEqualTo(1);
  }

  /** Money that is waiting to go back no longer pays for the appointment. */
  @Test
  void moneyReturnedEarlier_shouldNotCountTowardTheDeposit() {
    Attempt attempt = attempt(book(100000));
    long returned = paidDeposit(attempt.booked().id(), "30000");
    jdbc.update(
        """
        insert into refunds (public_id, code, payment_id, reason, amount, status, idempotency_key)
        values (?, ?, ?, 'OTHER', 30000, 'PENDING', ?)
        """,
        UUID.randomUUID(),
        "RF-" + attempt.reference(),
        returned,
        "earlier-" + attempt.reference());

    assertThat(send(success(attempt))).containsEntry("RspCode", "00");

    assertThat(refunds(attempt)).isEmpty();
    assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
  }

  /**
   * A refund already waiting for this payment makes the new one impossible to insert. The payment
   * must then stay as it was, so that VNPAY's next call can record both.
   */
  @Test
  void refundThatCannotBeRecorded_shouldRollBackThePayment_andAnswerError() {
    Attempt attempt = attempt(book(100000));
    jdbc.update(
        "update appointments set status = 'CANCELLED', hold_expires_at = null where id = ?",
        attempt.booked().id());
    jdbc.update(
        """
        insert into refunds (public_id, code, payment_id, reason, amount, status, idempotency_key)
        select ?, ?, id, 'OTHER', amount, 'PENDING', ? from payments where provider_reference = ?
        """,
        UUID.randomUUID(),
        "RF-" + attempt.reference(),
        "blocking-" + attempt.reference(),
        attempt.reference());

    assertThat(send(success(attempt)))
        .isEqualTo(Map.of("RspCode", "99", "Message", "Unknow error"));
    assertThat(payment(attempt)).containsEntry("status", "PENDING").containsEntry("paid_at", null);

    jdbc.update("delete from refunds where idempotency_key = ?", "blocking-" + attempt.reference());
    assertThat(send(success(attempt))).containsEntry("RspCode", "00");
    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertOnePendingRefund(attempt, "OTHER");
  }

  /**
   * An expired hold no longer counts against the patient's other bookings. The patient row is
   * locked here, as a booking does, while another visit at the same time is added.
   */
  @Test
  void expiredHold_shouldNotBeConfirmed_overAVisitBookedAtTheSameTime() throws Exception {
    Attempt attempt = attempt(book(100000));
    expireHold(attempt.booked());

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<Map<String, String>> call =
          transaction.execute(
              tx -> {
                lockPatient(attempt.booked());
                var started = executor.submit(() -> send(success(attempt)));
                awaitBlockedSessions(1);
                jdbc.update(
                    """
                    insert into appointments (public_id, code, patient_id, schedule_id, start_at,
                      end_at, status, price_snapshot, cancellation_policy_snapshot)
                    select ?, ?, patient_id, schedule_id, start_at, end_at, 'CONFIRMED', 100000, '{}'
                    from appointments where id = ?
                    """,
                    UUID.randomUUID(),
                    "AP_" + UUID.randomUUID().toString().substring(0, 20),
                    attempt.booked().id());
                return started;
              });
      assertThat(call.get(15, TimeUnit.SECONDS)).containsEntry("RspCode", "00");
    }

    assertThat(appointment(attempt.booked())).containsEntry("status", "HELD");
    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertOnePendingRefund(attempt, "OTHER");
  }

  /**
   * The appointment row is locked here, as the expiry job does, while the hold is expired. The call
   * has to wait for that lock and then decide on the new status, not on the one before it.
   */
  @Test
  void callRacingTheExpiryOfTheHold_shouldSeeTheExpiry() throws Exception {
    Attempt attempt = attempt(book(100000));

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<Map<String, String>> call =
          transaction.execute(
              tx -> {
                lockAppointment(attempt.booked());
                var started = executor.submit(() -> send(success(attempt)));
                awaitBlockedSessions(1);
                jdbc.update(
                    "update appointments set status = 'EXPIRED', hold_expires_at = null"
                        + " where id = ?",
                    attempt.booked().id());
                return started;
              });
      assertThat(call.get(15, TimeUnit.SECONDS)).containsEntry("RspCode", "00");
    }

    assertThat(appointment(attempt.booked())).containsEntry("status", "EXPIRED");
    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
    assertOnePendingRefund(attempt, "OTHER");
  }

  private Attempt attempt(Booked booked) {
    String url = (String) data(pay(booked.token(), booked.publicId())).get("paymentUrl");
    Map<String, String> sent = new HashMap<>();
    for (String pair : URI.create(url).getRawQuery().split("&")) {
      String[] parts = pair.split("=", 2);
      sent.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return new Attempt(booked, sent.get("vnp_TxnRef"), sent.get("vnp_Amount"));
  }

  private static Map<String, String> success(Attempt attempt) {
    return result(attempt, "00", "00");
  }

  private static Map<String, String> result(
      Attempt attempt, String responseCode, String transactionStatus) {
    Map<String, String> params = new HashMap<>();
    params.put("vnp_TmnCode", "TESTTMN1");
    params.put("vnp_Amount", attempt.amountSent());
    params.put("vnp_BankCode", "NCB");
    params.put("vnp_OrderInfo", "Dat coc " + attempt.reference());
    params.put("vnp_PayDate", "20261201100005");
    params.put("vnp_ResponseCode", responseCode);
    params.put("vnp_TransactionNo", "14226112");
    params.put("vnp_TransactionStatus", transactionStatus);
    params.put("vnp_TxnRef", attempt.reference());
    return params;
  }

  private static Map<String, String> with(Map<String, String> params, String name, String value) {
    params.put(name, value);
    return params;
  }

  private static Map<String, String> without(Map<String, String> params, String name) {
    params.remove(name);
    return params;
  }

  /** The query string VNPAY would send, signature included. */
  private String query(Map<String, String> params) {
    return URI.create(signer.paymentUrl(params)).getRawQuery();
  }

  private Map<String, String> send(Map<String, String> params) {
    return sendQuery(query(params));
  }

  /** No token: VNPAY has none. */
  private Map<String, String> sendQuery(String query) {
    var response =
        restTemplate.exchange(
            URI.create(IPN + "?" + query),
            HttpMethod.GET,
            null,
            new ParameterizedTypeReference<Map<String, String>>() {});
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    return response.getBody();
  }

  private Map<String, Object> payment(Attempt attempt) {
    return jdbc.queryForMap(
        "select * from payments where provider_reference = ?", (Object) attempt.reference());
  }

  private Map<String, Object> appointment(Booked booked) {
    return jdbc.queryForMap(
        "select status, hold_expires_at from appointments where id = ?", booked.id());
  }

  private List<Map<String, Object>> refunds(Attempt attempt) {
    return jdbc.queryForList(
        "select r.* from refunds r join payments p on p.id = r.payment_id"
            + " where p.provider_reference = ?",
        attempt.reference());
  }

  /** The whole payment, recorded and not yet sent to VNPAY. */
  private void assertOnePendingRefund(Attempt attempt, String reason) {
    assertThat(refunds(attempt))
        .singleElement()
        .satisfies(
            refund ->
                assertThat(refund)
                    .containsEntry("reason", reason)
                    .containsEntry("status", "PENDING")
                    .containsEntry("amount", new BigDecimal("30000.00"))
                    .containsEntry("provider", "VNPAY")
                    .containsEntry("requested_at", null)
                    .containsEntry("refunded_at", null));
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> refundSeenByThePatient(Attempt attempt) {
    var response =
        request(
            HttpMethod.GET,
            PAYMENTS + "/" + payment(attempt).get("public_id"),
            attempt.booked().token(),
            null);
    return (Map<String, Object>) data(response).get("refund");
  }

  private int confirmations(Booked booked) {
    return jdbc.queryForObject(
        "select count(*) from appointment_histories"
            + " where appointment_id = ? and action = 'CONFIRMED'",
        Integer.class,
        booked.id());
  }

  private void assertUntouched(Attempt attempt) {
    assertThat(payment(attempt))
        .containsEntry("status", "PENDING")
        .containsEntry("provider_response_code", null);
    assertThat(appointment(attempt.booked())).containsEntry("status", "HELD");
  }

  private void lockAppointment(Booked booked) {
    jdbc.queryForObject(
        "select id from appointments where id = ? for update", Long.class, booked.id());
  }

  private void lockPatient(Booked booked) {
    jdbc.queryForObject(
        "select id from patients where id = ? for update", Long.class, booked.patientId());
  }

  private void expireHold(Booked booked) {
    jdbc.update(
        "update appointments set hold_expires_at = now() - interval '1 minute' where id = ?",
        booked.id());
  }
}
