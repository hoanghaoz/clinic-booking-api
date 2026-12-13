package com.se100.clinic.metric;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class Metrics {
  private final MeterRegistry registry;

  /** Counts one failure of a background job. */
  public void jobFailed(MetricsJob job) {
    // The tag is not called "job": Prometheus already uses that label for the scrape job.
    registry.counter("job_failed", "task", job.name().toLowerCase(Locale.ROOT)).increment();
  }
}
