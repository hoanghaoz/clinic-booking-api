package com.se100.clinic.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The database side of asking VNPAY about payments; the call itself happens between the two. */
@Service
@RequiredArgsConstructor
class VnpayQueryService {

  private static final Logger log = LoggerFactory.getLogger(VnpayQueryService.class);

  // vnp_ResponseCode of a query: about the query itself, not about the payment.
  private static final String QUERY_DONE = "00";
  private static final String TRANSACTION_NOT_FOUND = "91";

  /** vnp_TransactionType of the payment itself; the other types are refunds. */
  private static final String PAYMENT_RECORD = "01";

  private final PaymentRepository payments;
  private final VnpaySettlementService settlement;
  private final VnpaySigner signer;
  private final VnpayProperties vnpay;
  private final Clock clock;

  /** A payment whose query has been booked; {@code last} when no other will follow. */
  record DuePayment(Long id, String reference, String createDate, boolean last) {}

  /**
   * Takes the next payment due for a query and counts the query before it is made, so that no other
   * run asks about it again.
   */
  @Transactional
  Optional<DuePayment> claimNext(Instant now) {
    return payments
        .lockNextDueForQuery(now)
        .map(
            payment -> {
              int asked = payment.getQueryAttempts() + 1;
              payment.setQueryAttempts(asked);
              payment.setNextQueryAt(
                  VnpayQuerySchedule.next(VnpayTime.parse(payment.getVnpCreateDate()), asked, now)
                      .orElse(null));
              return new DuePayment(
                  payment.getId(),
                  payment.getProviderReference(),
                  payment.getVnpCreateDate(),
                  VnpayQuerySchedule.isLast(asked));
            });
  }

  /**
   * Applies what VNPAY answered. Only a signed answer about this payment is believed, and anything
   * short of a clear result leaves the payment as it is.
   */
  @Transactional
  void apply(DuePayment due, Map<String, String> answer) {
    String code = Objects.toString(answer.get("vnp_ResponseCode"), "");
    if (!isSignedAnswerAbout(due, answer)) {
      log.error(
          "Query of payment {} gave an answer that cannot be trusted, response code {}",
          due.reference(),
          code);
      return;
    }
    Payment payment = payments.findById(due.id()).orElseThrow();
    // As for a payment page nobody used.
    if (TRANSACTION_NOT_FOUND.equals(code)) {
      nothingPaid(due, payment);
      return;
    }
    if (!QUERY_DONE.equals(code) || !PAYMENT_RECORD.equals(answer.get("vnp_TransactionType"))) {
      log.warn(
          "Query of payment {} returned no record of it, response code {}", due.reference(), code);
      return;
    }
    String status = Objects.toString(answer.get("vnp_TransactionStatus"), "");
    switch (status) {
      case VnpayResult.SUCCESS -> paid(payment, answer);
      case VnpayResult.INCOMPLETE -> nothingPaid(due, payment);
      case VnpayResult.FAILED ->
          settlement.settle(payment, VnpayResult.failed(answer.get("vnp_TransactionNo")));
      // 04 and 07 mean the customer may have been charged; others are unknown here.
      default ->
          log.error(
              "Payment {} stays pending: VNPAY reports transaction status {}",
              due.reference(),
              status);
    }
  }

  private boolean isSignedAnswerAbout(DuePayment due, Map<String, String> answer) {
    return signer.verifyQueryResponse(answer)
        && due.reference().equals(answer.get("vnp_TxnRef"))
        && vnpay.tmnCode().equals(answer.get("vnp_TmnCode"));
  }

  private void paid(Payment payment, Map<String, String> answer) {
    if (!payment.matchesVnpayAmount(answer.get("vnp_Amount"))) {
      log.error(
          "Query of payment {} reports another amount than the one requested",
          payment.getProviderReference());
      return;
    }
    settlement.settle(
        payment,
        VnpayResult.paid(
            answer.get("vnp_TransactionNo"),
            VnpayTime.parseOr(answer.get("vnp_PayDate"), clock.instant())));
  }

  /** While queries remain the customer may still pay, so only the last one gives the payment up. */
  private void nothingPaid(DuePayment due, Payment payment) {
    if (due.last()) {
      settlement.cancelUnpaid(payment);
    }
  }
}
