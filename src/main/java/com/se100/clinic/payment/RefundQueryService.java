package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.TransactionStatus;
import java.math.BigDecimal;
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

/**
 * The database side of asking VNPAY what became of the refunds that were sent; the call itself
 * happens between {@link #claimNext} and {@link #apply}.
 *
 * <p>Nothing here sends a refund: a refund that VNPAY does not know of is left to a person, because
 * sending it again could return the money twice.
 */
@Service
@RequiredArgsConstructor
class RefundQueryService {

  private static final Logger log = LoggerFactory.getLogger(RefundQueryService.class);

  // vnp_ResponseCode of a query: about the query itself, not about the refund.
  private static final String QUERY_DONE = "00";

  // vnp_TransactionType of a refund of the whole payment and of a part of it.
  private static final String FULL_REFUND = "02";
  private static final String PARTIAL_REFUND = "03";

  // vnp_TransactionStatus of a refund. 05 and 06 mean it is on its way, which is also the case for
  // anything not listed: only these two end the questions.
  private static final String REFUNDED = "00";
  private static final String REFUND_REJECTED = "09";

  static final String REJECTED_NOTE = "VNPAY rejected the refund, needs a person";
  static final String UNRESOLVED_NOTE =
      "No result from VNPAY after " + RefundQuerySchedule.MAX_QUERIES + " queries, needs a person";

  private static final int NOTE_LENGTH = 255;

  private final RefundRepository refunds;
  private final VnpaySigner signer;
  private final VnpayProperties vnpay;
  private final Clock clock;

  /** A refund whose query has been booked; {@code last} when no other will follow. */
  record DueRefund(Long id, String reference, String createDate, BigDecimal amount, boolean last) {}

  /**
   * Takes the next refund due for a query and counts the query before it is made, so that no other
   * run asks about it again.
   */
  @Transactional
  Optional<DueRefund> claimNext(Instant now) {
    return refunds
        .lockNextDueForQuery(now)
        .map(
            refund -> {
              int asked = refund.getQueryAttempts() + 1;
              refund.setQueryAttempts(asked);
              refund.setNextQueryAt(
                  RefundQuerySchedule.next(refund.getRequestedAt(), asked, now).orElse(null));
              Payment payment = refund.getPayment();
              return new DueRefund(
                  refund.getId(),
                  payment.getProviderReference(),
                  payment.getVnpCreateDate(),
                  refund.getAmount(),
                  RefundQuerySchedule.isLast(asked));
            });
  }

  /**
   * Applies what VNPAY answered. Only a signed answer about this payment is believed, and only a
   * refund record with a clear status ends the questions.
   */
  @Transactional
  void apply(DueRefund due, Map<String, String> answer) {
    String code = Objects.toString(answer.get("vnp_ResponseCode"), "");
    if (!isSignedAnswerAbout(due, answer)) {
      log.error(
          "Query of the refund of payment {} gave an answer that cannot be trusted, response code {}",
          due.reference(),
          code);
      unresolved(due);
      return;
    }
    String type = Objects.toString(answer.get("vnp_TransactionType"), "");
    if (!QUERY_DONE.equals(code) || !(FULL_REFUND.equals(type) || PARTIAL_REFUND.equals(type))) {
      log.warn("VNPAY shows no refund of payment {} yet, response code {}", due.reference(), code);
      unresolved(due);
      return;
    }
    String status = Objects.toString(answer.get("vnp_TransactionStatus"), "");
    if (!matchesAmount(due, answer.get("vnp_Amount"))) {
      log.error(
          "Query of the refund of payment {} reports another amount than the one requested",
          due.reference());
      unresolved(due);
      return;
    }
    switch (status) {
      case REFUNDED ->
          settle(
              due,
              TransactionStatus.SUCCEEDED,
              VnpayTime.parseOr(answer.get("vnp_PayDate"), clock.instant()),
              null);
      case REFUND_REJECTED -> {
        log.error("VNPAY rejected the refund of payment {}", due.reference());
        settle(due, TransactionStatus.FAILED, null, REJECTED_NOTE);
      }
      default -> {
        log.info(
            "The refund of payment {} is not done yet, transaction status {}",
            due.reference(),
            status);
        unresolved(due);
      }
    }
  }

  /**
   * Notes that a query brought no result. Only the last one matters: until then the refund is asked
   * about again, and after it no one is.
   */
  @Transactional
  void unresolved(DueRefund due) {
    if (!due.last()) {
      return;
    }
    refunds
        .findById(due.id())
        .filter(refund -> refund.getStatus() == TransactionStatus.PENDING)
        .ifPresent(
            refund -> {
              String earlier = refund.getFailureNote();
              String note = earlier == null ? UNRESOLVED_NOTE : UNRESOLVED_NOTE + "; " + earlier;
              refund.setFailureNote(
                  note.length() > NOTE_LENGTH ? note.substring(0, NOTE_LENGTH) : note);
              log.error("The refund of payment {} could not be confirmed", due.reference());
            });
  }

  private boolean isSignedAnswerAbout(DueRefund due, Map<String, String> answer) {
    return signer.verifyQueryResponse(answer)
        && due.reference().equals(answer.get("vnp_TxnRef"))
        && vnpay.tmnCode().equals(answer.get("vnp_TmnCode"));
  }

  /** Whether {@code sent}, an amount as VNPAY writes it (times 100), is the refund's amount. */
  private static boolean matchesAmount(DueRefund due, String sent) {
    return sent != null
        && sent.matches("[0-9]{1,18}")
        && new BigDecimal(sent).compareTo(due.amount().movePointRight(2)) == 0;
  }

  private void settle(DueRefund due, TransactionStatus status, Instant refundedAt, String note) {
    if (refunds.settle(due.id(), status, refundedAt, note) == 0) {
      log.warn("The refund of payment {} was settled meanwhile", due.reference());
    }
  }
}
