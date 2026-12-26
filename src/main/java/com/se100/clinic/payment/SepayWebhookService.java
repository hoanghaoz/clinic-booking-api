package com.se100.clinic.payment;

import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies a signed SePay notification. A transfer that cannot be applied is logged for a person and
 * still accepted: sending it again would not change the answer.
 */
@Service
@RequiredArgsConstructor
class SepayWebhookService {

  private static final Logger log = LoggerFactory.getLogger(SepayWebhookService.class);

  private final SepayProperties sepay;
  private final PaymentRepository payments;
  private final VnpaySettlementService settlement;

  @Transactional
  void receive(SepayNotification transfer) {
    if (!"in".equals(transfer.transferType())
        || !sepay.accountNumber().equals(transfer.accountNumber())) {
      return;
    }
    Optional<Payment> found =
        Optional.ofNullable(transfer.code())
            .flatMap(
                code ->
                    payments.findByProviderAndProviderReference(
                        PaymentService.SEPAY, code.toUpperCase(Locale.ROOT)));
    if (found.isEmpty()) {
      log.warn(
          "SePay transfer {} of {} matches no payment", transfer.id(), transfer.transferAmount());
      return;
    }
    Payment payment = found.get();
    if (transfer.transferAmount() == null
        || transfer.transferAmount().compareTo(payment.getAmount()) != 0) {
      log.warn(
          "SePay transfer {} of {} does not match the {} asked by payment {}",
          transfer.id(),
          transfer.transferAmount(),
          payment.getAmount(),
          payment.getProviderReference());
      return;
    }

    String transactionNo = String.valueOf(transfer.id());
    boolean applied =
        settlement.settle(payment, VnpayResult.paid(transactionNo, transfer.paidAt()));
    // Read again, so a redelivery that ran at the same time is not taken for a second transfer.
    if (!applied && !transactionNo.equals(payments.transactionNo(payment.getId()))) {
      log.warn(
          "SePay transfer {} of {} is extra money on payment {}, needs a person",
          transfer.id(),
          transfer.transferAmount(),
          payment.getProviderReference());
    }
  }
}
