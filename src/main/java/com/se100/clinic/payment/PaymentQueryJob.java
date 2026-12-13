package com.se100.clinic.payment;

import com.se100.clinic.metric.Metrics;
import com.se100.clinic.metric.MetricsJob;
import com.se100.clinic.payment.VnpayQueryService.DuePayment;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Asks VNPAY about pending payments, whose notification may never arrive. */
@Component
@RequiredArgsConstructor
class PaymentQueryJob {

  /** A run holds a scheduler thread while it waits for VNPAY, so it is kept short. */
  private static final int MAX_PER_RUN = 20;

  private static final Logger log = LoggerFactory.getLogger(PaymentQueryJob.class);

  private final VnpayProperties vnpay;
  private final VnpayQueryService queries;
  private final VnpayClient client;
  private final Clock clock;
  private final Metrics metrics;

  /** One payment at a time, so a run that stops early has used up no other payment's query. */
  @Scheduled(cron = "${app.payment.vnpay.query-cron:30 * * * * *}")
  void queryPendingPayments() {
    if (!vnpay.configured()) {
      return;
    }
    Instant now = clock.instant();
    for (int asked = 0; asked < MAX_PER_RUN; asked++) {
      DuePayment due = queries.claimNext(now).orElse(null);
      if (due == null) {
        return;
      }
      try {
        queries.apply(due, client.query(due.reference(), due.createDate()));
      } catch (VnpayUnavailableException error) {
        metrics.jobFailed(MetricsJob.PAYMENT_QUERY);
        // The others would most likely wait out the same timeout.
        log.warn(
            "VNPAY did not answer the query of payment {}, the run stops: {}",
            due.reference(),
            error.getCause().toString());
        return;
      } catch (RuntimeException error) {
        metrics.jobFailed(MetricsJob.PAYMENT_QUERY);
        log.error("Could not check payment {}", due.reference(), error);
      }
    }
  }
}
