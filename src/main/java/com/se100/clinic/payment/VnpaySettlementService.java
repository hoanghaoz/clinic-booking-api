package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.ArrivedDeposit;
import com.se100.clinic.payment.enums.RefundReason;
import com.se100.clinic.payment.enums.TransactionStatus;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Applies a result reported by VNPAY to a payment and to its appointment. */
@Service
@RequiredArgsConstructor
class VnpaySettlementService {

  private static final Logger log = LoggerFactory.getLogger(VnpaySettlementService.class);

  private final PaymentRepository payments;
  private final RefundRepository refunds;
  private final RefundQueue refundQueue;
  private final AppointmentDepositService deposits;

  /**
   * Returns false when there is nothing left to apply. A success is applied at most once and wins
   * over every other outcome, even one written while it was being applied. Any other result is
   * applied only to a payment that is still pending.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  boolean settle(Payment payment, VnpayResult result) {
    if (result.succeeded()) {
      return succeed(payment, result);
    }
    if (payment.getStatus() != TransactionStatus.PENDING) {
      return false;
    }
    TransactionStatus next = TransactionStatus.FAILED;
    if (result.doubtful()) {
      next = TransactionStatus.PENDING;
      log.error(
          "Payment {} has a doubtful result (response code {}, transaction status {}); it stays"
              + " pending",
          payment.getProviderReference(),
          result.responseCode(),
          result.transactionStatus());
    }
    return payments.updatePending(
            payment.getId(), next, result.responseCode(), result.transactionNo())
        == 1;
  }

  /**
   * Gives up a pending payment for which VNPAY shows nothing paid. A later success still counts.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  void cancelUnpaid(Payment payment) {
    payments.updatePending(payment.getId(), TransactionStatus.CANCELLED, null, null);
  }

  private boolean succeed(Payment payment, VnpayResult result) {
    Long appointmentId = payment.getInvoice().getAppointmentId();
    if (payments.succeed(
            payment.getId(), result.responseCode(), result.transactionNo(), result.paidAt())
        == 0) {
      return false;
    }
    // Everything below is decided while the appointment is locked.
    ArrivedDeposit arrived = deposits.lockForSettlement(appointmentId);
    if (!arrived.accepted()) {
      refundInFull(payment, RefundReason.OTHER, "Tiền cọc về khi lịch hẹn không còn nhận được");
      return true;
    }
    BigDecimal paid =
        payments.receivedDeposit(appointmentId).subtract(refunds.returnedDeposit(appointmentId));
    if (paid.subtract(payment.getAmount()).compareTo(arrived.depositRequired()) >= 0) {
      refundInFull(payment, RefundReason.OVERPAYMENT, "Tiền cọc đã được trả đủ trước đó");
      return true;
    }
    if (paid.compareTo(arrived.depositRequired()) >= 0) {
      deposits.confirmPaidHold(appointmentId);
    }
    return true;
  }

  /** In the same transaction as the success, so the money is never left without its refund. */
  private void refundInFull(Payment payment, RefundReason reason, String description) {
    refundQueue.add(payment, payment.getAmount(), reason, description, null);
  }
}
