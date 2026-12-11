package com.se100.clinic.outbox;

import com.se100.clinic.metric.BacklogGauge;
import com.se100.clinic.outbox.enums.OutboxStatus;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Reports how many outbox messages are waiting to be sent, and how many were given up on. */
@Component
class OutboxBacklogMetrics {
  private final BacklogGauge pending;
  private final BacklogGauge failed;

  OutboxBacklogMetrics(MeterRegistry registry, OutboxRepository repository) {
    pending =
        BacklogGauge.register(
            registry,
            "outbox_pending",
            "Outbox messages waiting to be sent",
            Tags.empty(),
            () -> repository.countByStatus(OutboxStatus.PENDING));
    failed =
        BacklogGauge.register(
            registry,
            "outbox_failed",
            "Outbox messages that used up their retries",
            Tags.empty(),
            () -> repository.countByStatus(OutboxStatus.FAILED));
  }

  @Scheduled(fixedDelay = 15, timeUnit = TimeUnit.SECONDS)
  void refresh() {
    pending.refresh();
    failed.refresh();
  }
}
