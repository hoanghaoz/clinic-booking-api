package com.se100.clinic.payment;

import com.se100.clinic.metric.BacklogGauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Reports how many refunds have not been sent to VNPAY yet. */
@Component
class RefundBacklogMetrics {
  private final BacklogGauge pending;

  RefundBacklogMetrics(MeterRegistry registry, RefundRepository refunds) {
    pending =
        BacklogGauge.register(
            registry,
            "refund_pending",
            "Refunds not yet sent to VNPAY",
            Tags.empty(),
            refunds::countWaitingToBeSent);
  }

  @Scheduled(fixedDelay = 15, timeUnit = TimeUnit.SECONDS)
  void refresh() {
    pending.refresh();
  }
}
