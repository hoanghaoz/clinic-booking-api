package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.appointment.ReservationErrorCode;
import com.se100.clinic.payment.SettlementDtos.Outcome;
import com.se100.clinic.payment.SettlementDtos.Settlement;
import com.se100.clinic.shared.error.NotFoundException;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The final amount of a visit: booked price plus extra fees, less what was collected. */
class SettlementIntegrationTest extends AbstractPaymentIntegrationTest {

  @Autowired private SettlementService settlement;

  @Test
  void settle_shouldChargeTheWholePrice_whenNothingWasCollected() {
    Booked booked = book(100000);

    Settlement result = settlement.settle(booked.id());

    assertThat(result.baseFee()).isEqualByComparingTo("100000");
    assertThat(result.additionalFees()).isEqualByComparingTo("0");
    assertThat(result.totalFee()).isEqualByComparingTo("100000");
    assertThat(result.collected()).isEqualByComparingTo("0");
    assertThat(result.amountDue()).isEqualByComparingTo("100000");
    assertThat(result.amountToReturn()).isEqualByComparingTo("0");
    assertThat(result.outcome()).isEqualTo(Outcome.DUE);
  }

  @Test
  void settle_shouldTakeTheDepositOffThePrice() {
    Booked booked = book(100000);
    paidDeposit(booked.id(), "30000");

    Settlement result = settlement.settle(booked.id());

    assertThat(result.collected()).isEqualByComparingTo("30000");
    assertThat(result.amountDue()).isEqualByComparingTo("70000");
    assertThat(result.outcome()).isEqualTo(Outcome.DUE);
  }

  @Test
  void settle_shouldAddEveryExtraFeeOfTheVisit() {
    Booked booked = book(100000);
    paidDeposit(booked.id(), "30000");
    charge(booked, "50000");
    charge(booked, "25000.50");

    Settlement result = settlement.settle(booked.id());

    assertThat(result.additionalFees()).isEqualByComparingTo("75000.50");
    assertThat(result.totalFee()).isEqualByComparingTo("175000.50");
    assertThat(result.amountDue()).isEqualByComparingTo("145000.50");
  }

  /** The price comes from the booking, so the base fee line of an invoice is not added again. */
  @Test
  void settle_shouldNotCountTheBaseFeeTwice_whenTheInvoiceAlreadyHoldsIt() {
    Booked booked = book(100000);
    jdbc.update(
        """
        insert into invoices (public_id, code, appointment_id, buyer_name_snapshot, subtotal,
          total_amount)
        values (?, ?, ?, 'Test patient', 100000, 100000)
        """,
        UUID.randomUUID(),
        "HD-" + UUID.randomUUID().toString().substring(0, 12),
        booked.id());
    jdbc.update(
        """
        insert into invoice_items (invoice_id, type, charge_key, description_snapshot, unit_price,
          line_total)
        select id, 'BASE_FEE', 'APPOINTMENT:' || appointment_id, 'Phí khám', 100000, 100000
        from invoices where appointment_id = ?
        """,
        booked.id());

    assertThat(settlement.settle(booked.id()).totalFee()).isEqualByComparingTo("100000");
  }

  @Test
  void settle_shouldIgnoreAFeeTakenOffTheInvoice() {
    Booked booked = book(100000);
    charge(booked, "50000");
    jdbc.update(
        """
        update invoice_items set voided_at = now()
        where invoice_id in (select id from invoices where appointment_id = ?)
        """,
        booked.id());

    assertThat(settlement.settle(booked.id()).additionalFees()).isEqualByComparingTo("0");
  }

  @Test
  void settle_shouldIgnoreAVoidedInvoice() {
    Booked booked = book(100000);
    charge(booked, "50000");
    jdbc.update(
        "update invoices set status = 'VOID', voided_at = now() where appointment_id = ?",
        booked.id());

    assertThat(settlement.settle(booked.id()).additionalFees()).isEqualByComparingTo("0");
  }

  /** An issued invoice is a final document; its fees still have to be paid. */
  @Test
  void settle_shouldCountTheFeesOfAnIssuedInvoice() {
    Booked booked = book(100000);
    charge(booked, "50000");
    jdbc.update(
        "update invoices set status = 'ISSUED', issued_at = now() where appointment_id = ?",
        booked.id());

    assertThat(settlement.settle(booked.id()).additionalFees()).isEqualByComparingTo("50000");
  }

  @Test
  void settle_shouldNotCountMoneyThatNeverArrived() {
    Booked booked = book(100000);
    for (String status : new String[] {"PENDING", "FAILED", "CANCELLED"}) {
      long payment = paidDeposit(booked.id(), "30000");
      jdbc.update("update payments set status = ? where id = ?", status, payment);
    }

    assertThat(settlement.settle(booked.id()).collected()).isEqualByComparingTo("0");
  }

  @Test
  void settle_shouldTakeBackADepositThatIsReturnedOrOnItsWayBack() {
    Booked booked = book(100000);
    long first = paidDeposit(booked.id(), "30000");
    long second = paidDeposit(booked.id(), "20000");
    refund(first, "30000", "SUCCEEDED");
    refund(second, "5000", "PENDING");

    Settlement result = settlement.settle(booked.id());

    assertThat(result.collected()).isEqualByComparingTo("15000");
    assertThat(result.amountDue()).isEqualByComparingTo("85000");
  }

  /** A refund that failed or was cancelled gave nothing back. */
  @Test
  void settle_shouldKeepTheDeposit_whenItsRefundFailedOrWasCancelled() {
    Booked booked = book(100000);
    long failed = paidDeposit(booked.id(), "30000");
    long cancelled = paidDeposit(booked.id(), "10000");
    refund(failed, "30000", "FAILED");
    refund(cancelled, "10000", "CANCELLED");

    assertThat(settlement.settle(booked.id()).collected()).isEqualByComparingTo("40000");
  }

  @Test
  void settle_shouldReturnTheExcess_whenMoreWasCollectedThanTheFinalAmount() {
    Booked booked = book(100000);
    paidDeposit(booked.id(), "150000");

    Settlement result = settlement.settle(booked.id());

    assertThat(result.amountDue()).isEqualByComparingTo("0");
    assertThat(result.amountToReturn()).isEqualByComparingTo("50000");
    assertThat(result.outcome()).isEqualTo(Outcome.REFUND_DUE);
  }

  @Test
  void settle_shouldBeSettled_whenTheCollectedMoneyIsExactlyTheFinalAmount() {
    Booked booked = book(100000);
    paidDeposit(booked.id(), "100000");

    Settlement result = settlement.settle(booked.id());

    assertThat(result.amountDue()).isEqualByComparingTo("0");
    assertThat(result.amountToReturn()).isEqualByComparingTo("0");
    assertThat(result.outcome()).isEqualTo(Outcome.SETTLED);
  }

  /** What the counter collects at the end of the visit counts as collected too. */
  @Test
  void settle_shouldCountMoneyCollectedAtTheCounter() {
    Booked booked = book(100000);
    long payment = paidDeposit(booked.id(), "100000");
    jdbc.update("update payments set kind = 'SETTLEMENT', method = 'CASH' where id = ?", payment);

    assertThat(settlement.settle(booked.id()).outcome()).isEqualTo(Outcome.SETTLED);
  }

  /** Money and fees of another appointment never leak into this one. */
  @Test
  void settle_shouldOnlyCountTheGivenAppointment() {
    Booked booked = book(100000);
    Booked other = book(100000);
    paidDeposit(other.id(), "30000");
    charge(other, "50000");

    Settlement result = settlement.settle(booked.id());

    assertThat(result.collected()).isEqualByComparingTo("0");
    assertThat(result.additionalFees()).isEqualByComparingTo("0");
  }

  @Test
  void settle_shouldThrowNotFound_whenTheAppointmentDoesNotExist() {
    assertThatThrownBy(() -> settlement.settle(Long.MAX_VALUE))
        .isInstanceOfSatisfying(
            NotFoundException.class,
            e ->
                assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.APPOINTMENT_NOT_FOUND));
  }

  /**
   * Puts one extra fee on the open invoice of the appointment, as the examination flow would. The
   * line is written directly: a real medical order would need a whole visit around it.
   */
  private void charge(Booked booked, String price) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    jdbc.update(
        """
        insert into invoices (public_id, code, appointment_id, buyer_name_snapshot, subtotal,
          total_amount)
        select ?, ?, ?, 'Test patient', 0, 0
        where not exists (select 1 from invoices where appointment_id = ? and status = 'DRAFT')
        """,
        UUID.randomUUID(),
        "HD-" + reference,
        booked.id(),
        booked.id());
    jdbc.update(
        """
        insert into invoice_items (invoice_id, type, charge_key, description_snapshot, unit_price,
          line_total)
        select id, 'ADDITIONAL', ?, 'Chỉ định thêm', ?, ?
        from invoices where appointment_id = ? and status = 'DRAFT'
        """,
        // Not the "ORDER:" prefix of real charges, whose key must stay unique across the database.
        "SETTLEMENT-TEST:" + UUID.randomUUID(),
        new BigDecimal(price),
        new BigDecimal(price),
        booked.id());
  }

  private void refund(long paymentId, String amount, String status) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    jdbc.update(
        """
        insert into refunds (public_id, code, payment_id, amount, reason, status, idempotency_key)
        values (?, ?, ?, ?, 'OTHER', ?, ?)
        """,
        UUID.randomUUID(),
        "HT-" + reference,
        paymentId,
        new BigDecimal(amount),
        status,
        reference);
  }
}
