package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.payment.SettlementDtos.Outcome;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import com.se100.clinic.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/** Staff at the desk give back what the clinic collected beyond the final amount of a visit. */
class OverpaymentRefundIntegrationTest extends AbstractPaymentIntegrationTest {

  @Autowired private OverpaymentRefundService overpayments;

  @Test
  void refundOverpayment_shouldQueueVnpayFirstAndHandBackTheRestAtTheDesk() {
    Booked booked = book(100000);
    complete(booked);
    long vnpay = paidDeposit(booked.id(), "30000");
    long cash = cashPayment(booked.id(), "120000");
    Desk desk = deskAt(clinicOf(booked));

    var result = overpayments.refundOverpayment(codeOf(booked), desk.account());

    assertThat(result.amount()).isEqualByComparingTo("50000");
    assertThat(result.parts()).hasSize(2);
    assertThat(result.parts().get(0).amount()).isEqualByComparingTo("30000");
    assertThat(result.parts().get(0).status().name()).isEqualTo("PENDING");
    assertThat(result.parts().get(1).amount()).isEqualByComparingTo("20000");
    assertThat(result.parts().get(1).status().name()).isEqualTo("SUCCEEDED");

    Map<String, Object> queued = refundOf(vnpay);
    assertThat(queued.get("status")).isEqualTo("PENDING");
    assertThat(queued.get("provider")).isEqualTo("VNPAY");
    assertThat(queued.get("reason")).isEqualTo("OVERPAYMENT");
    assertThat(queued.get("next_attempt_at")).isNotNull();
    assertThat(queued.get("processed_by_staff_id")).isNull();

    Map<String, Object> handedBack = refundOf(cash);
    assertThat(handedBack.get("status")).isEqualTo("SUCCEEDED");
    assertThat(handedBack.get("provider")).isNull();
    assertThat(handedBack.get("processed_by_staff_id")).isEqualTo(desk.staffId());
    assertThat(handedBack.get("refunded_at")).isNotNull();

    var settlement = overpayments.settlementOf(codeOf(booked), desk.account());
    assertThat(settlement.outcome()).isEqualTo(Outcome.SETTLED);
    assertThat(settlement.amountToReturn()).isEqualByComparingTo("0");
  }

  @Test
  void refundOverpayment_shouldNotReturnMoreThanAPaymentHolds() {
    Booked booked = book(100000);
    complete(booked);
    long first = cashPayment(booked.id(), "60000");
    long second = cashPayment(booked.id(), "60000");
    Desk desk = deskAt(clinicOf(booked));

    var result = overpayments.refundOverpayment(codeOf(booked), desk.account());

    assertThat(result.amount()).isEqualByComparingTo("20000");
    assertThat(refundedOf(first).add(refundedOf(second))).isEqualByComparingTo("20000");
    assertThat(refundedOf(first)).isLessThanOrEqualTo(new BigDecimal("60000"));
    assertThat(refundedOf(second)).isLessThanOrEqualTo(new BigDecimal("60000"));
  }

  @Test
  void refundOverpayment_shouldRefuseASecondConfirmation() {
    Booked booked = book(100000);
    complete(booked);
    cashPayment(booked.id(), "130000");
    Desk desk = deskAt(clinicOf(booked));
    overpayments.refundOverpayment(codeOf(booked), desk.account());

    assertThatThrownBy(() -> overpayments.refundOverpayment(codeOf(booked), desk.account()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.NO_OVERPAYMENT));
    assertThat(refundTotal(booked.id())).isEqualByComparingTo("30000");
  }

  @Test
  void refundOverpayment_shouldRefuse_whenNothingIsOverpaid() {
    Booked booked = book(100000);
    complete(booked);
    cashPayment(booked.id(), "100000");
    Desk desk = deskAt(clinicOf(booked));

    assertThatThrownBy(() -> overpayments.refundOverpayment(codeOf(booked), desk.account()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.NO_OVERPAYMENT));
  }

  @Test
  void refundOverpayment_shouldRefuse_untilTheVisitIsClosed() {
    Booked booked = book(100000);
    cashPayment(booked.id(), "130000");
    Desk desk = deskAt(clinicOf(booked));
    jdbc.update("update appointments set status = 'CHECKED_IN' where id = ?", booked.id());

    assertThatThrownBy(() -> overpayments.refundOverpayment(codeOf(booked), desk.account()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.VISIT_NOT_COMPLETED));
    assertThat(refundTotal(booked.id())).isEqualByComparingTo("0");
  }

  @Test
  void refundOverpayment_shouldRefuseStaffOfAnotherClinic() {
    Booked booked = book(100000);
    complete(booked);
    cashPayment(booked.id(), "130000");
    Desk elsewhere = deskAt(otherClinic());

    assertThatThrownBy(() -> overpayments.refundOverpayment(codeOf(booked), elsewhere.account()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.FORBIDDEN));
    assertThat(refundTotal(booked.id())).isEqualByComparingTo("0");
  }

  @Test
  void refundOverpayment_shouldThrowNotFound_whenCodeUnknown() {
    Desk desk = deskAt(otherClinic());

    assertThatThrownBy(() -> overpayments.refundOverpayment("AP-NOPE", desk.account()))
        .isInstanceOf(NotFoundException.class);
  }

  @Test
  void refundOverpayment_shouldReturnTheMoneyOnce_whenConfirmedTwiceAtTheSameTime()
      throws Exception {
    Booked booked = book(100000);
    complete(booked);
    cashPayment(booked.id(), "130000");
    Desk desk = deskAt(clinicOf(booked));
    String code = codeOf(booked);

    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<Boolean> confirm =
          () -> {
            try {
              overpayments.refundOverpayment(code, desk.account());
              return true;
            } catch (BusinessException refused) {
              return false;
            }
          };
      List<Future<Boolean>> both = pool.invokeAll(List.of(confirm, confirm));
      int succeeded = (both.get(0).get() ? 1 : 0) + (both.get(1).get() ? 1 : 0);

      assertThat(succeeded).isEqualTo(1);
      assertThat(refundTotal(booked.id())).isEqualByComparingTo("30000");
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void settlement_shouldNotCountWhatTheCompanyPaidAsThePatientsMoney() {
    Booked booked = book(100000);
    complete(booked);
    long company = cashPayment(booked.id(), "500000");
    jdbc.update(
        "update invoices set payer = 'COMPANY' where id = (select invoice_id from payments"
            + " where id = ?)",
        company);
    cashPayment(booked.id(), "100000");
    Desk desk = deskAt(clinicOf(booked));

    var settlement = overpayments.settlementOf(codeOf(booked), desk.account());

    assertThat(settlement.collected()).isEqualByComparingTo("100000");
    assertThat(settlement.outcome()).isEqualTo(Outcome.SETTLED);
    assertThatThrownBy(() -> overpayments.refundOverpayment(codeOf(booked), desk.account()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.NO_OVERPAYMENT));
    assertThat(refundTotal(booked.id())).isEqualByComparingTo("0");
  }

  @Test
  void refundOverpayment_shouldNeverTakeFromTheCompanysPayment() {
    Booked booked = book(100000);
    complete(booked);
    long company = cashPayment(booked.id(), "500000");
    jdbc.update(
        "update invoices set payer = 'COMPANY' where id = (select invoice_id from payments"
            + " where id = ?)",
        company);
    long patient = cashPayment(booked.id(), "130000");
    Desk desk = deskAt(clinicOf(booked));

    overpayments.refundOverpayment(codeOf(booked), desk.account());

    assertThat(refundedOf(company)).isEqualByComparingTo("0");
    assertThat(refundedOf(patient)).isEqualByComparingTo("30000");
  }

  @Test
  void refund_shouldWorkOverHttpForDeskStaffOnly() {
    Booked booked = book(100000);
    complete(booked);
    cashPayment(booked.id(), "130000");
    Desk desk = deskAt(clinicOf(booked));
    String base = PAYMENTS + "/appointments/" + codeOf(booked).toLowerCase();

    var asPatient = request(HttpMethod.POST, base + "/refund", booked.token(), null);
    var settlement = request(HttpMethod.GET, base + "/settlement", desk.token(), null);
    var refunded = request(HttpMethod.POST, base + "/refund", desk.token(), null);
    var again = request(HttpMethod.POST, base + "/refund", desk.token(), null);

    assertThat(asPatient.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(settlement.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(data(settlement).get("outcome")).isEqualTo("REFUND_DUE");
    assertThat(refunded.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(new BigDecimal(data(refunded).get("amount").toString()))
        .isEqualByComparingTo("30000");
    assertThat(again.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(again.getBody().get("code")).isEqualTo("NO_OVERPAYMENT");
  }

  private void complete(Booked booked) {
    jdbc.update("update appointments set status = 'COMPLETED' where id = ?", booked.id());
  }

  /** Money taken at the desk: no provider, so it can only be handed back there. */
  private long cashPayment(long appointmentId, String amount) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    long invoice =
        jdbc.queryForObject(
            """
            insert into invoices (public_id, code, appointment_id, buyer_name_snapshot, subtotal,
              total_amount)
            values (?, ?, ?, 'Test patient', 100000, 100000) returning id
            """,
            Long.class,
            UUID.randomUUID(),
            "HD-" + reference,
            appointmentId);
    return jdbc.queryForObject(
        """
        insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, status,
          idempotency_key)
        values (?, ?, ?, 'SETTLEMENT', 'CASH', ?, 'SUCCEEDED', ?) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "PT-" + reference,
        invoice,
        new BigDecimal(amount),
        reference);
  }

  private Map<String, Object> refundOf(long paymentId) {
    return jdbc.queryForMap("select * from refunds where payment_id = ?", paymentId);
  }

  private BigDecimal refundedOf(long paymentId) {
    return jdbc.queryForObject(
        "select coalesce(sum(amount), 0) from refunds where payment_id = ?",
        BigDecimal.class,
        paymentId);
  }

  private BigDecimal refundTotal(long appointmentId) {
    return jdbc.queryForObject(
        """
        select coalesce(sum(r.amount), 0) from refunds r
          join payments p on p.id = r.payment_id join invoices v on v.id = p.invoice_id
        where v.appointment_id = ?
        """,
        BigDecimal.class,
        appointmentId);
  }
}
