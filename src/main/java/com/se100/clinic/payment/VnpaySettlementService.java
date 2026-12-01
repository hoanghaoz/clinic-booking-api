package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.ArrivedDeposit;
import com.se100.clinic.payment.enums.RefundReason;
import com.se100.clinic.payment.enums.TransactionStatus;
import java.math.BigDecimal;
import java.util.UUID;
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
  private final AppointmentDepositService deposits;

  /**
   * Returns false when there is nothing left to apply, because the payment was already decided or
   * another caller decided it first. A result is applied at most once: the payment only leaves the
   * status read here through an update that names that status.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  boolean settle(Payment payment, VnpayResult result) {
    TransactionStatus read = payment.getStatus();
    if (result.succeeded()) {
      // A success is also accepted late, after the payment was recorded as failed or cancelled.
      return read != TransactionStatus.SUCCEEDED && succeed(payment, read, result);
    }
    if (read != TransactionStatus.PENDING) {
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
    return move(payment, read, next, result);
  }

  private boolean succeed(Payment payment, TransactionStatus read, VnpayResult result) {
    Long appointmentId = payment.getInvoice().getAppointmentId();
    if (!move(payment, read, TransactionStatus.SUCCEEDED, result)) {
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

  /**
   * Records that the whole payment has to go back; it is sent to VNPAY later. Written in the same
   * transaction as the success, so received money is never left without its refund.
   */
  private void refundInFull(Payment payment, RefundReason reason, String description) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    Refund refund = new Refund();
    refund.setCode("RF-" + reference);
    refund.setPayment(payment);
    refund.setReason(reason);
    refund.setDescription(description);
    refund.setAmount(payment.getAmount());
    refund.setProvider(PaymentService.PROVIDER);
    refund.setIdempotencyKey(reference);
    refunds.save(refund);
    log.warn(
        "Payment {} is to be refunded in full, reason {}", payment.getProviderReference(), reason);
  }

  private boolean move(
      Payment payment, TransactionStatus from, TransactionStatus to, VnpayResult result) {
    return payments.move(
            payment.getId(),
            from,
            to,
            result.responseCode(),
            result.transactionNo(),
            to == TransactionStatus.SUCCEEDED ? result.paidAt() : null)
        == 1;
  }
}
