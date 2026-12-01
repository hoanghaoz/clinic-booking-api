package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentCancelled;
import com.se100.clinic.payment.enums.RefundReason;
import java.math.BigDecimal;
import java.math.RoundingMode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Queues the return of the deposit of a cancelled appointment. */
@Component
@RequiredArgsConstructor
class AppointmentCancelledListener {

  private final PaymentRepository payments;
  private final RefundQueue refunds;

  /**
   * Runs before the cancellation commits: the refund and the cancellation are saved together, and
   * the appointment is still locked, so no payment of it is being settled meanwhile. A payment that
   * is settled afterwards finds the appointment cancelled and is returned there.
   */
  @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
  void refundDeposits(AppointmentCancelled event) {
    for (Payment payment : payments.keptDeposits(event.appointmentId())) {
      // Rounded down to the dong, as the deposit itself is.
      BigDecimal amount =
          payment
              .getAmount()
              .multiply(BigDecimal.valueOf(event.refundPercent()))
              .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN);
      if (amount.signum() > 0) {
        refunds.add(
            payment,
            amount,
            event.byClinic() ? RefundReason.OTHER : RefundReason.EARLY_CANCELLATION,
            event.byClinic()
                ? "Hoàn tiền cọc do phòng khám hủy lịch hẹn"
                : "Hoàn tiền cọc do bệnh nhân hủy lịch hẹn đúng hạn",
            event.historyId());
      }
    }
  }
}
