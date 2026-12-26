package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.ScheduleTestData;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

class PaymentCreationIntegrationTest extends AbstractPaymentIntegrationTest {

  @Autowired private VnpaySigner signer;

  @Test
  void heldBooking_shouldGetASignedPaymentPage_andStoreWhatWasSent() {
    Booked booked = book(99999);

    Instant before = Instant.now();
    var response = pay(booked.token(), booked.publicId());
    Instant after = Instant.now();

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    Map<?, ?> body = data(response);
    assertThat(response.getHeaders().getLocation())
        .hasToString(PAYMENTS + "/" + body.get("paymentPublicId"));
    assertThat(((Number) body.get("amount")).longValue()).isEqualTo(29999);

    String url = (String) body.get("paymentUrl");
    assertThat(url).startsWith("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?");
    Map<String, String> sent = query(url);
    assertThat(signer.verifyCallback(sent)).isTrue();
    String reference = sent.get("vnp_TxnRef");
    assertThat(reference).matches("[0-9a-f]{32}");
    assertThat(sent)
        .containsEntry("vnp_Version", "2.1.0")
        .containsEntry("vnp_Command", "pay")
        .containsEntry("vnp_TmnCode", "TESTTMN1")
        // VNPAY takes the amount times 100.
        .containsEntry("vnp_Amount", "2999900")
        .containsEntry("vnp_CurrCode", "VND")
        .containsEntry("vnp_Locale", "vn")
        .containsEntry("vnp_OrderType", "other")
        // No patient data goes to the provider.
        .containsEntry("vnp_OrderInfo", "Dat coc " + reference)
        .containsEntry("vnp_ReturnUrl", "http://localhost:5173/payment/return")
        .containsKey("vnp_IpAddr")
        .doesNotContainKey("vnp_BankCode");
    assertThat(VnpayTime.parse(sent.get("vnp_CreateDate")))
        .isBetween(before.minusSeconds(1), after);

    var payment =
        jdbc.queryForMap("select * from payments where provider_reference = ?", (Object) reference);
    assertThat(payment)
        .containsEntry("public_id", UUID.fromString((String) body.get("paymentPublicId")))
        .containsEntry("status", "PENDING")
        .containsEntry("kind", "DEPOSIT")
        .containsEntry("method", "BANK_CARD")
        .containsEntry("provider", "VNPAY")
        .containsEntry("vnp_create_date", sent.get("vnp_CreateDate"));
    assertThat(payment.get("amount").toString()).isEqualTo("29999.00");

    // The page closes when the hold ends.
    Timestamp holdExpiresAt =
        jdbc.queryForObject(
            "select hold_expires_at from appointments where id = ?", Timestamp.class, booked.id());
    assertThat(payment).containsEntry("expires_at", holdExpiresAt);
    assertThat(sent).containsEntry("vnp_ExpireDate", VnpayTime.format(holdExpiresAt.toInstant()));
    assertThat(body.get("expiresAt")).isEqualTo(holdExpiresAt.toInstant().toString());

    var invoice =
        jdbc.queryForMap("select * from invoices where id = ?", payment.get("invoice_id"));
    assertThat(invoice)
        .containsEntry("appointment_id", booked.id())
        .containsEntry("status", "DRAFT")
        .containsEntry("payer", "PATIENT")
        .containsEntry("buyer_name_snapshot", "Test patient");
    assertThat(invoice.get("total_amount").toString()).isEqualTo("99999.00");
    assertThat(
            jdbc.queryForList(
                "select type, line_total::text from invoice_items where invoice_id = ?",
                payment.get("invoice_id")))
        .containsExactly(Map.of("type", "BASE_FEE", "line_total", "99999.00"));
  }

  @Test
  void everyAttempt_shouldBeANewPayment_onTheSameInvoice() {
    Booked booked = book(100000);

    var first = query((String) data(pay(booked.token(), booked.publicId())).get("paymentUrl"));
    var second = query((String) data(pay(booked.token(), booked.publicId())).get("paymentUrl"));

    assertThat(first.get("vnp_TxnRef")).isNotEqualTo(second.get("vnp_TxnRef"));
    assertThat(paymentCount(booked)).isEqualTo(2);
    assertThat(invoiceCount(booked)).isEqualTo(1);
  }

  /** Both requests are made to wait for the appointment before either can create its invoice. */
  @Test
  void simultaneousAttempts_shouldShareOneInvoice() throws Exception {
    Booked booked = book(100000);

    try (var executor = Executors.newFixedThreadPool(2)) {
      List<Future<ResponseEntity<Map<String, Object>>>> attempts =
          transaction.execute(
              tx -> {
                jdbc.queryForObject(
                    "select id from appointments where id = ? for update", Long.class, booked.id());
                var started =
                    List.of(
                        executor.submit(() -> pay(booked.token(), booked.publicId())),
                        executor.submit(() -> pay(booked.token(), booked.publicId())));
                awaitBlockedSessions(2);
                return started;
              });
      for (var attempt : attempts) {
        assertThat(attempt.get(15, TimeUnit.SECONDS).getStatusCode().value()).isEqualTo(201);
      }
    }

    assertThat(invoiceCount(booked)).isEqualTo(1);
    assertThat(paymentCount(booked)).isEqualTo(2);
  }

  @Test
  void anotherPatient_shouldNotSeeTheAppointment() {
    Booked booked = book(100000);
    Booked other = book(100000);

    assertError(pay(other.token(), booked.publicId()), 404, "APPOINTMENT_NOT_FOUND");
    assertThat(paymentCount(booked)).isZero();
  }

  @Test
  void onlyALoggedInPatient_shouldStartAPayment() {
    Booked booked = book(100000);

    assertThat(pay(null, booked.publicId()).getStatusCode().value()).isEqualTo(401);
    assertThat(pay(tokenOf(user("DOCTOR")), booked.publicId()).getStatusCode().value())
        .isEqualTo(403);
    assertError(pay(tokenOf(user("PATIENT")), booked.publicId()), 409, "PATIENT_PROFILE_REQUIRED");
    assertThat(paymentCount(booked)).isZero();
  }

  @Test
  void expiredHold_shouldNotBePayable() {
    Booked booked = book(100000);
    jdbc.update(
        "update appointments set hold_expires_at = now() - interval '1 second' where id = ?",
        booked.id());

    assertError(pay(booked.token(), booked.publicId()), 409, "APPOINTMENT_NOT_PAYABLE");
    assertThat(paymentCount(booked)).isZero();
  }

  /** Rescheduling keeps the hold deadline, so a visit can be moved to start before it. */
  @Test
  void holdThatOutlivesTheStartOfTheVisit_shouldCloseThePageAtTheStart() {
    Booked booked = book(100000);
    startsAndHoldsFor(booked, 5, 10);
    Instant startAt =
        jdbc.queryForObject(
                "select start_at from appointments where id = ?", Timestamp.class, booked.id())
            .toInstant();

    var response = pay(booked.token(), booked.publicId());

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(data(response).get("expiresAt")).isEqualTo(startAt.toString());
    assertThat(query((String) data(response).get("paymentUrl")))
        .containsEntry("vnp_ExpireDate", VnpayTime.format(startAt));
  }

  @Test
  void heldVisitThatAlreadyStarted_shouldNotBePayable() {
    Booked booked = book(100000);
    startsAndHoldsFor(booked, -3, 2);

    assertError(pay(booked.token(), booked.publicId()), 409, "APPOINTMENT_NOT_PAYABLE");
    assertThat(paymentCount(booked)).isZero();
  }

  @Test
  void closedAppointments_shouldNotBePayable() {
    for (String status : List.of("CANCELLED", "EXPIRED", "CHECKED_IN", "COMPLETED", "NO_SHOW")) {
      Booked booked = book(100000);
      jdbc.update(
          "update appointments set status = ?, hold_expires_at = null where id = ?",
          status,
          booked.id());

      assertError(pay(booked.token(), booked.publicId()), 409, "APPOINTMENT_NOT_PAYABLE");
    }
  }

  @Test
  void appointmentWithoutADeposit_shouldNotBePayable() {
    // 30 percent of 3 rounds down to nothing, so the booking is confirmed without a deposit.
    Booked booked = book(3);

    assertError(pay(booked.token(), booked.publicId()), 409, "APPOINTMENT_NOT_PAYABLE");
  }

  @Test
  void fullyPaidDeposit_shouldNotBePaidAgain() {
    Booked booked = book(100000);
    paidDeposit(booked.id(), "30000");

    assertError(pay(booked.token(), booked.publicId()), 409, "DEPOSIT_ALREADY_PAID");
    assertThat(paymentCount(booked)).isEqualTo(1);
  }

  /** Staff may confirm a held booking unpaid; the patient can still pay what is missing. */
  @Test
  void confirmedAppointment_shouldPayTheMissingPart_withinFifteenMinutes() {
    Booked booked = book(100000);
    jdbc.update(
        "update appointments set status = 'CONFIRMED', hold_expires_at = null where id = ?",
        booked.id());
    paidDeposit(booked.id(), "10000");

    Instant before = Instant.now();
    var response = pay(booked.token(), booked.publicId());
    Instant after = Instant.now();

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(((Number) data(response).get("amount")).longValue()).isEqualTo(20000);
    assertThat(Instant.parse((String) data(response).get("expiresAt")))
        .isBetween(
            before.plus(Duration.ofMinutes(15)).minusSeconds(1),
            after.plus(Duration.ofMinutes(15)));
    assertThat(invoiceCount(booked)).isEqualTo(1);
  }

  /** Money that is waiting to be returned no longer counts as paid. */
  @Test
  void refundedMoney_shouldNotCountAsPaid() {
    Booked booked = book(100000);
    insertRefund(paidDeposit(booked.id(), "30000"), "30000", "PENDING");

    var response = pay(booked.token(), booked.publicId());

    assertThat(response.getStatusCode().value()).isEqualTo(201);
    assertThat(((Number) data(response).get("amount")).longValue()).isEqualTo(30000);
  }

  @Test
  void owner_shouldReadThePaymentAndItsRefund() {
    Booked booked = book(100000);
    String id = (String) data(pay(booked.token(), booked.publicId())).get("paymentPublicId");

    var pending = request(HttpMethod.GET, PAYMENTS + "/" + id, booked.token(), null);

    assertThat(pending.getStatusCode().value()).isEqualTo(200);
    assertThat(data(pending).get("publicId")).isEqualTo(id);
    assertThat(data(pending).get("appointmentPublicId")).isEqualTo(booked.publicId().toString());
    assertThat(data(pending).get("status")).isEqualTo("PENDING");
    assertThat(((Number) data(pending).get("amount")).longValue()).isEqualTo(30000);
    assertThat(data(pending).get("paidAt")).isNull();
    assertThat(data(pending).get("refund")).isNull();

    Long payment =
        jdbc.queryForObject(
            "select id from payments where public_id = ?", Long.class, UUID.fromString(id));
    insertRefund(payment, "30000", "PENDING");

    var refunding = request(HttpMethod.GET, PAYMENTS + "/" + id, booked.token(), null);

    Map<?, ?> refund = (Map<?, ?>) data(refunding).get("refund");
    assertThat(refund.get("status")).isEqualTo("PENDING");
    assertThat(((Number) refund.get("amount")).longValue()).isEqualTo(30000);
  }

  @Test
  void anotherPatient_shouldNotReadThePayment() {
    Booked booked = book(100000);
    String id = (String) data(pay(booked.token(), booked.publicId())).get("paymentPublicId");

    assertError(
        request(HttpMethod.GET, PAYMENTS + "/" + id, book(100000).token(), null),
        404,
        "PAYMENT_NOT_FOUND");
    assertError(
        request(HttpMethod.GET, PAYMENTS + "/" + UUID.randomUUID(), booked.token(), null),
        404,
        "PAYMENT_NOT_FOUND");
    assertThat(request(HttpMethod.GET, PAYMENTS + "/" + id, null, null).getStatusCode().value())
        .isEqualTo(401);
  }

  /** Moves the visit and its hold deadline to whole seconds relative to now, in minutes. */
  @Test
  void contractBooking_shouldTakeTheDeposit_withoutChargingThePatientThePackage() {
    Booked booked = book(100000);
    var data = ScheduleTestData.create(jdbc);
    jdbc.update(
        "update appointments set contract_member_id = ? where id = ?",
        data.corporateMember("100000").id(),
        booked.id());

    assertThat(pay(booked.token(), booked.publicId()).getStatusCode().value()).isEqualTo(201);

    assertThat(
            jdbc.queryForMap(
                "select payer, total_amount::int as total,"
                    + " (select count(*) from invoice_items where invoice_id = i.id) as lines,"
                    + " (select amount::int from payments where invoice_id = i.id) as deposit"
                    + " from invoices i where appointment_id = ?",
                booked.id()))
        .containsEntry("payer", "PATIENT")
        .containsEntry("total", 0)
        .containsEntry("lines", 0L)
        .containsEntry("deposit", 30000);
  }

  private void startsAndHoldsFor(Booked booked, int startInMinutes, int holdForMinutes) {
    jdbc.update(
        """
        update appointments set
          start_at = date_trunc('second', now()) + make_interval(mins => ?),
          end_at = date_trunc('second', now()) + make_interval(mins => ? + 20),
          hold_expires_at = date_trunc('second', now()) + make_interval(mins => ?)
        where id = ?
        """,
        startInMinutes,
        startInMinutes,
        holdForMinutes,
        booked.id());
  }

  private void insertRefund(long paymentId, String amount, String status) {
    String code = "HT-" + UUID.randomUUID().toString().replace("-", "");
    jdbc.update(
        "insert into refunds (public_id, code, payment_id, reason, amount, status, idempotency_key)"
            + " values (?, ?, ?, 'OTHER', ?::numeric, ?, ?)",
        UUID.randomUUID(),
        code,
        paymentId,
        amount,
        status,
        code);
  }

  private int paymentCount(Booked booked) {
    return jdbc.queryForObject(
        "select count(*) from payments p join invoices i on i.id = p.invoice_id"
            + " where i.appointment_id = ?",
        Integer.class,
        booked.id());
  }

  private int invoiceCount(Booked booked) {
    return jdbc.queryForObject(
        "select count(*) from invoices where appointment_id = ?", Integer.class, booked.id());
  }

  private static Map<String, String> query(String url) {
    Map<String, String> params = new LinkedHashMap<>();
    for (String pair : URI.create(url).getRawQuery().split("&")) {
      String[] parts = pair.split("=", 2);
      params.put(
          URLDecoder.decode(parts[0], StandardCharsets.UTF_8),
          URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return params;
  }

  private static void assertError(
      ResponseEntity<Map<String, Object>> response, int status, String code) {
    assertThat(response.getStatusCode().value()).isEqualTo(status);
    assertThat(response.getBody()).containsEntry("code", code);
  }
}
