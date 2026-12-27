package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** A refund no gateway can send stays pending until staff say they gave the money back. */
class HandedBackRefundIntegrationTest extends AbstractPaymentIntegrationTest {

  @Test
  void confirm_shouldMarkACashRefundAsReturnedByThatStaffMember() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID refund = pendingRefund(booked, null);

    assertThat(confirmable(booked, desk)).isTrue();
    var response = confirm(booked, desk.token(), refund);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(data(response).get("status")).isEqualTo("SUCCEEDED");
    Map<String, Object> row = refundRow(refund);
    assertThat(row.get("status")).isEqualTo("SUCCEEDED");
    assertThat(row.get("processed_by_staff_id")).isEqualTo(desk.staffId());
    assertThat(row.get("refunded_at")).isNotNull();
    assertThat(confirmable(booked, desk)).isFalse();
  }

  @Test
  void confirm_shouldAcceptASepayRefund_becauseStaffTransferItThemselves() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID refund = pendingRefund(booked, "SEPAY");

    assertThat(confirm(booked, desk.token(), refund).getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void confirm_shouldRefuseAVnpayRefund() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID refund = pendingRefund(booked, "VNPAY");

    assertThat(confirmable(booked, desk)).isFalse();
    var response = confirm(booked, desk.token(), refund);

    assertThat(response.getBody().get("code")).isEqualTo("REFUND_NOT_CONFIRMABLE");
    assertThat(refundRow(refund).get("status")).isEqualTo("PENDING");
  }

  @Test
  void confirm_shouldRefuseASecondConfirmation() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID refund = pendingRefund(booked, null);
    confirm(booked, desk.token(), refund);

    var again = confirm(booked, desk.token(), refund);

    assertThat(again.getBody().get("code")).isEqualTo("REFUND_NOT_CONFIRMABLE");
  }

  @Test
  void confirm_shouldNotFindARefundOfAnotherAppointment() {
    Booked booked = book(100000);
    Booked other = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    UUID refund = pendingRefund(other, null);

    var response = confirm(booked, desk.token(), refund);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(response.getBody().get("code")).isEqualTo("REFUND_NOT_FOUND");
    assertThat(refundRow(refund).get("status")).isEqualTo("PENDING");
  }

  @Test
  void confirm_shouldRefuseStaffOfAnotherClinic() {
    Booked booked = book(100000);
    Desk elsewhere = deskAt(otherClinic());
    UUID refund = pendingRefund(booked, null);

    var response = confirm(booked, elsewhere.token(), refund);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(refundRow(refund).get("status")).isEqualTo("PENDING");
  }

  private ResponseEntity<Map<String, Object>> confirm(Booked booked, String token, UUID refund) {
    return request(
        HttpMethod.POST,
        PAYMENTS + "/appointments/" + codeOf(booked) + "/refunds/" + refund + "/confirm",
        token,
        null);
  }

  private boolean confirmable(Booked booked, Desk desk) {
    var ledger =
        request(
            HttpMethod.GET,
            PAYMENTS + "/appointments/" + codeOf(booked) + "/ledger",
            desk.token(),
            null);
    Map<?, ?> refund = (Map<?, ?>) ((List<?>) data(ledger).get("refunds")).getFirst();
    return (Boolean) refund.get("confirmable");
  }

  /** A deposit paid through {@code provider} (null: at the desk) with its refund still waiting. */
  private UUID pendingRefund(Booked booked, String provider) {
    long payment = paidDeposit(booked.id(), "30000");
    jdbc.update("update payments set provider = ? where id = ?", provider, payment);
    UUID publicId = UUID.randomUUID();
    String reference = publicId.toString().replace("-", "");
    jdbc.update(
        """
        insert into refunds (public_id, code, payment_id, reason, amount, status, provider,
          idempotency_key)
        values (?, ?, ?, 'EARLY_CANCELLATION', 30000, 'PENDING', ?, ?)
        """,
        publicId,
        "RF-" + reference,
        payment,
        provider,
        reference);
    return publicId;
  }

  private Map<String, Object> refundRow(UUID publicId) {
    return jdbc.queryForMap("select * from refunds where public_id = ?", publicId);
  }
}
