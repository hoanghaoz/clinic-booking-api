package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** A payment recorded at the desk by mistake is cancelled, never deleted. */
class CollectionCancellationIntegrationTest extends AbstractPaymentIntegrationTest {

  @Test
  void cancel_shouldKeepThePaymentWithWhoAndWhy_andMakeTheMoneyDueAgain() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID payment = collect(booked, desk, "30000");
    assertThat(cancellable(booked, desk)).isTrue();

    var response = cancel(booked, desk.token(), payment, "Bấm nhầm lịch");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(data(response).get("status")).isEqualTo("CANCELLED");
    assertThat(data(response).get("cancelReason")).isEqualTo("Bấm nhầm lịch");
    Map<String, Object> row = row(payment);
    assertThat(row.get("status")).isEqualTo("CANCELLED");
    assertThat(row.get("cancelled_at")).isNotNull();
    assertThat(row.get("cancelled_by_user_id")).isEqualTo(userIdOf(desk));
    assertThat(cancellable(booked, desk)).isFalse();
    var settlement = request(HttpMethod.GET, path(booked) + "/settlement", desk.token(), null);
    assertThat(((Map<?, ?>) data(settlement).get("collectNow")).get("kind")).isEqualTo("DEPOSIT");
  }

  @Test
  void cancel_shouldRefuseASecondTime() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID payment = collect(booked, desk, "30000");
    cancel(booked, desk.token(), payment, "Nhầm");

    var again = cancel(booked, desk.token(), payment, "Nhầm");

    assertThat(again.getBody().get("code")).isEqualTo("PAYMENT_NOT_CANCELLABLE");
  }

  @Test
  void cancel_shouldRefuseMoneyThatCameThroughAGateway() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    paidDeposit(booked.id(), "30000");
    UUID online =
        jdbc.queryForObject(
            "select p.public_id from payments p join invoices v on v.id = p.invoice_id"
                + " where v.appointment_id = ?",
            UUID.class,
            booked.id());

    var response = cancel(booked, desk.token(), online, "Nhầm");

    assertThat(response.getBody().get("code")).isEqualTo("PAYMENT_NOT_CANCELLABLE");
    assertThat(row(online).get("status")).isEqualTo("SUCCEEDED");
  }

  @Test
  void cancel_shouldRefuseAPaymentThatIsBeingRefunded() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID payment = collect(booked, desk, "30000");
    String reference = UUID.randomUUID().toString().replace("-", "");
    jdbc.update(
        """
        insert into refunds (public_id, code, payment_id, reason, amount, status, idempotency_key)
        select ?, ?, id, 'OTHER', 30000, 'PENDING', ? from payments where public_id = ?
        """,
        UUID.randomUUID(),
        "RF-" + reference,
        reference,
        payment);

    var response = cancel(booked, desk.token(), payment, "Nhầm");

    assertThat(response.getBody().get("code")).isEqualTo("PAYMENT_NOT_CANCELLABLE");
    assertThat(row(payment).get("status")).isEqualTo("SUCCEEDED");
  }

  @Test
  void cancel_shouldNeedAReason_andStaffOfTheClinic_andThePaymentOfTheAppointment() {
    Booked booked = book(100000);
    Booked other = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID payment = collect(booked, desk, "30000");

    assertThat(cancel(booked, desk.token(), payment, " ").getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(cancel(booked, deskAt(otherClinic()).token(), payment, "Nhầm").getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(
            cancel(other, deskAt(clinicOf(other)).token(), payment, "Nhầm").getBody().get("code"))
        .isEqualTo("PAYMENT_NOT_FOUND");
    assertThat(row(payment).get("status")).isEqualTo("SUCCEEDED");
  }

  @Test
  void receipt_shouldBeAPdfForDeskStaff_untilThePaymentIsCancelled() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID payment = collect(booked, desk, "30000");

    var pdf = receipt(booked, desk.token(), payment);
    assertThat(pdf.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(pdf.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
    assertThat(new String(pdf.getBody(), 0, 4, java.nio.charset.StandardCharsets.US_ASCII))
        .isEqualTo("%PDF");
    assertThat(receipt(booked, booked.token(), payment).getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);

    cancel(booked, desk.token(), payment, "Nhầm");
    assertThat(receipt(booked, desk.token(), payment).getStatusCode())
        .isEqualTo(HttpStatus.CONFLICT);
  }

  private ResponseEntity<byte[]> receipt(Booked booked, String token, UUID payment) {
    var headers = new org.springframework.http.HttpHeaders();
    headers.setBearerAuth(token);
    return restTemplate.exchange(
        path(booked) + "/collections/" + payment + "/receipt",
        HttpMethod.GET,
        new org.springframework.http.HttpEntity<>(headers),
        byte[].class);
  }

  private String path(Booked booked) {
    return PAYMENTS + "/appointments/" + codeOf(booked);
  }

  private UUID collect(Booked booked, Desk desk, String amount) {
    var response =
        request(
            HttpMethod.POST,
            path(booked) + "/collections",
            desk.token(),
            Map.of("method", "CASH", "amount", new BigDecimal(amount)));
    return UUID.fromString((String) data(response).get("paymentPublicId"));
  }

  private ResponseEntity<Map<String, Object>> cancel(
      Booked booked, String token, UUID payment, String reason) {
    return request(
        HttpMethod.POST,
        path(booked) + "/collections/" + payment + "/cancel",
        token,
        Map.of("reason", reason));
  }

  private boolean cancellable(Booked booked, Desk desk) {
    var ledger = request(HttpMethod.GET, path(booked) + "/ledger", desk.token(), null);
    Map<?, ?> payment = (Map<?, ?>) ((List<?>) data(ledger).get("payments")).getFirst();
    return (Boolean) payment.get("cancellable");
  }

  private Map<String, Object> row(UUID payment) {
    return jdbc.queryForMap("select * from payments where public_id = ?", payment);
  }

  private long userIdOf(Desk desk) {
    return jdbc.queryForObject(
        "select id from users where public_id = ?", Long.class, desk.account());
  }
}
