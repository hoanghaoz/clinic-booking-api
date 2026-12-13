package com.se100.clinic.metric;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class MetricsTest {
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final Metrics metrics = new Metrics(registry);

  @Test
  void jobFailed_shouldCountEachTaskSeparately() {
    metrics.jobFailed(MetricsJob.HOLD_EXPIRY);
    metrics.jobFailed(MetricsJob.HOLD_EXPIRY);
    metrics.jobFailed(MetricsJob.OUTBOX_WORKER);

    assertThat(failures("hold_expiry")).isEqualTo(2);
    assertThat(failures("outbox_worker")).isEqualTo(1);
  }

  private double failures(String task) {
    return registry.get("job_failed").tag("task", task).counter().count();
  }
}
