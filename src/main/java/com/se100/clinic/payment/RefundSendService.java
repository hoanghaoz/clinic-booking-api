package com.se100.clinic.payment;

import com.se100.clinic.payment.VnpayClient.RefundRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The database side of sending refunds; the call itself happens between {@link #claimNext} and the
 * method that records its outcome.
 *
 * <p>A refund is claimed before it is sent, and a claim is only given back when the request
 * certainly never left. Any other outcome keeps it, because sending twice could return the money
 * twice.
 */
@Service
@RequiredArgsConstructor
class RefundSendService {

  private static final Logger log = LoggerFactory.getLogger(RefundSendService.class);

  static final int MAX_ATTEMPTS = 5;

  /** Waits after the first, second and third failure to connect; later failures wait as long. */
  private static final List<Duration> RETRY_WAITS =
      List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(30));

  /** VNPAY answers before the refund is done, so its outcome is asked for a little later. */
  private static final Duration FIRST_OUTCOME_QUERY = Duration.ofMinutes(6);

  // vnp_ResponseCode of a refund: the request was taken, or had been taken before.
  private static final String RECEIVED = "00";
  private static final String ALREADY_REQUESTED = "94";

  private final RefundRepository refunds;
  private final VnpaySigner signer;
  private final Clock clock;

  /** A refund that has been claimed and is to be sent; {@code attempt} counts this one. */
  record RefundCall(Long id, int attempt, RefundRequest request) {}

  /** Takes the next refund that is due and marks it as sent before it is. */
  @Transactional
  Optional<RefundCall> claimNext(Instant now) {
    return refunds
        .lockNextToSend(now)
        .map(
            refund -> {
              Payment payment = refund.getPayment();
              Instant requestedAt = clock.instant();
              String requestId = VnpayClient.newRequestId();
              refund.setRequestedAt(requestedAt);
              refund.setRequestAttempts(refund.getRequestAttempts() + 1);
              refund.setProviderReference(requestId);
              refund.setNextQueryAt(requestedAt.plus(FIRST_OUTCOME_QUERY));
              refund.setFailureNote(null);
              boolean full = refund.getAmount().compareTo(payment.getAmount()) == 0;
              return new RefundCall(
                  refund.getId(),
                  refund.getRequestAttempts(),
                  new RefundRequest(
                      requestId,
                      payment.getProviderReference(),
                      payment.getVnpCreateDate(),
                      payment.getProviderTransactionNo(),
                      refund.getAmount(),
                      full));
            });
  }

  /** Records VNPAY's answer. Even a good one leaves the refund pending: it is not done yet. */
  @Transactional
  void answered(RefundCall call, Map<String, String> answer) {
    keepClaim(call, noteAbout(call, answer));
  }

  /** Keeps the claim, because the request may have arrived, and notes what is known. */
  @Transactional
  void keepClaim(RefundCall call, String note) {
    if (refunds.note(call.id(), call.request().requestId(), note) == 0) {
      log.warn("The claim on the refund of payment {} was lost", call.request().reference());
    }
  }

  /** The request never left: the refund goes back to be sent later, or to a person. */
  @Transactional
  void release(RefundCall call, Instant now) {
    boolean giveUp = call.attempt() >= MAX_ATTEMPTS;
    Instant next =
        giveUp ? null : now.plus(RETRY_WAITS.get(Math.min(call.attempt(), RETRY_WAITS.size()) - 1));
    String note =
        giveUp
            ? "No connection to VNPAY after " + MAX_ATTEMPTS + " attempts, needs a person"
            : "No connection to VNPAY, will retry";
    if (refunds.releaseClaim(call.id(), call.request().requestId(), next, note) == 0) {
      log.warn("The claim on the refund of payment {} was lost", call.request().reference());
    }
  }

  private String noteAbout(RefundCall call, Map<String, String> answer) {
    if (!signer.verifyRefundResponse(answer)
        || !call.request().reference().equals(answer.get("vnp_TxnRef"))) {
      return "VNPAY answer could not be verified";
    }
    String code = answer.get("vnp_ResponseCode");
    if (RECEIVED.equals(code) || ALREADY_REQUESTED.equals(code)) {
      return null;
    }
    return "VNPAY answered response code "
        + (code != null && code.matches("[0-9A-Za-z]{1,10}") ? code : "?");
  }
}
