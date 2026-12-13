package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.RefundReason;
import com.se100.clinic.payment.enums.TransactionStatus;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Records money that has to go back to the payer; it is sent to VNPAY later. */
@Component
@RequiredArgsConstructor
class RefundQueue {

  private static final Logger log = LoggerFactory.getLogger(RefundQueue.class);

  private final RefundRepository refunds;
  private final Clock clock;

  /**
   * Written in the caller's transaction, together with the decision that the money has to go back.
   *
   * @param cancellationHistoryId the cancellation that caused the refund, null for any other cause
   */
  @Transactional(propagation = Propagation.MANDATORY)
  void add(
      Payment payment,
      BigDecimal amount,
      RefundReason reason,
      String description,
      Long cancellationHistoryId) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    Refund refund = new Refund();
    refund.setCode("RF-" + reference);
    refund.setPayment(payment);
    refund.setCancellationHistoryId(cancellationHistoryId);
    refund.setReason(reason);
    refund.setDescription(description);
    refund.setAmount(amount);
    refund.setProvider(payment.getProvider());
    refund.setIdempotencyKey(reference);
    refund.setNextAttemptAt(clock.instant());
    refunds.save(refund);
    log.warn(
        "Refund of {} queued for payment {}, reason {}",
        amount,
        payment.getProviderReference(),
        reason);
  }

  /**
   * Records money handed back at the desk. It is final when written, so no job sends it anywhere.
   *
   * @param staffId the staff member who gave the money back
   */
  @Transactional(propagation = Propagation.MANDATORY)
  void addHandedBack(
      Payment payment, BigDecimal amount, RefundReason reason, String description, Long staffId) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    Refund refund = new Refund();
    refund.setCode("RF-" + reference);
    refund.setPayment(payment);
    refund.setReason(reason);
    refund.setDescription(description);
    refund.setAmount(amount);
    refund.setStatus(TransactionStatus.SUCCEEDED);
    refund.setIdempotencyKey(reference);
    refund.setProcessedByStaffId(staffId);
    refund.setRefundedAt(clock.instant());
    refunds.save(refund);
    log.info("Refund of {} handed back for payment {}", amount, payment.getReceiptCode());
  }
}
