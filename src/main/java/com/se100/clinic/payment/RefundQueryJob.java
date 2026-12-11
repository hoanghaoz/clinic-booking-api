package com.se100.clinic.payment;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import com.se100.clinic.payment.RefundQueryService.DueRefund;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Asks VNPAY what became of the refunds that were sent. It only asks: whatever the answer, no
 * refund is sent again.
 */
@Component
@RequiredArgsConstructor
class RefundQueryJob {

  /** A run holds a scheduler thread while it waits for VNPAY, so it is kept short. */
  private static final int MAX_PER_RUN = 20;

  private static final Logger log = LoggerFactory.getLogger(RefundQueryJob.class);

  private final VnpayProperties vnpay;
  private final RefundQueryService queries;
  private final VnpayClient client;
  private final Clock clock;
  private final Metrics metrics;

  /** One refund at a time, so a run that stops early has used up no other refund's query. */
  @Scheduled(cron = "${app.payment.vnpay.refund-query-cron:15 * * * * *}")
  void queryRefundOutcomes() {
    if (!vnpay.configured()) {
      return;
    }
    Instant now = clock.instant();
    for (int asked = 0; asked < MAX_PER_RUN; asked++) {
      DueRefund due = queries.claimNext(now).orElse(null);
      if (due == null) {
        return;
      }
      try {
        queries.apply(due, client.query(due.reference(), due.createDate()));
      } catch (VnpayUnavailableException error) {
        metrics.jobFailed(MetricsJob.REFUND_QUERY);
        log.warn(
            "VNPAY did not answer the query of the refund of payment {}, the run stops: {}",
            due.reference(),
            error.getCause().toString());
        queries.unresolved(due);
        // The others would most likely wait out the same timeout.
        return;
      } catch (RuntimeException error) {
        metrics.jobFailed(MetricsJob.REFUND_QUERY);
        log.error("Could not check the refund of payment {}", due.reference(), error);
        queries.unresolved(due);
      }
    }
  }
}
