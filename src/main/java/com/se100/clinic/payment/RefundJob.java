package com.se100.clinic.payment;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import com.se100.clinic.payment.RefundSendService.RefundCall;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Sends the refunds that are waiting to VNPAY, one at a time. */
@Component
@RequiredArgsConstructor
class RefundJob {

  /** A run holds a scheduler thread while it waits for VNPAY, so it is kept short. */
  private static final int MAX_PER_RUN = 20;

  private static final Logger log = LoggerFactory.getLogger(RefundJob.class);

  private final VnpayProperties vnpay;
  private final RefundSendService sends;
  private final VnpayClient client;
  private final Clock clock;
  private final Metrics metrics;

  /**
   * Each refund is claimed and committed before it is sent, outside any transaction, so another run
   * never sends it again. The next one is claimed only after this one is answered.
   */
  @Scheduled(cron = "${app.payment.vnpay.refund-cron:0 * * * * *}")
  void sendPendingRefunds() {
    if (!vnpay.configured()) {
      return;
    }
    Instant now = clock.instant();
    for (int sent = 0; sent < MAX_PER_RUN; sent++) {
      RefundCall call = sends.claimNext(now).orElse(null);
      if (call == null) {
        return;
      }
      String reference = call.request().reference();
      try {
        sends.answered(call, client.refund(call.request()));
      } catch (VnpayUnavailableException error) {
        metrics.jobFailed(MetricsJob.REFUND_SEND);
        if (error.neverReached()) {
          log.warn("No connection to VNPAY for the refund of payment {}", reference);
          sends.release(call, clock.instant());
        } else {
          log.error(
              "No answer to the refund of payment {}; it may have arrived, so it is not sent again",
              reference);
          sends.keepClaim(call, "No answer from VNPAY, the request may have arrived");
        }
        // The others would most likely fail in the same way.
        return;
      } catch (VnpayAnswerException error) {
        metrics.jobFailed(MetricsJob.REFUND_SEND);
        log.error(
            "The refund of payment {} got an unreadable answer: {}", reference, error.getMessage());
        sends.keepClaim(call, error.getMessage());
      } catch (RuntimeException error) {
        metrics.jobFailed(MetricsJob.REFUND_SEND);
        log.error("The refund of payment {} failed; it is not sent again", reference, error);
        sends.keepClaim(call, "Error before the answer was read");
      }
    }
  }
}
