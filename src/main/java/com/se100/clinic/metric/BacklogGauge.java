package com.se100.clinic.metric;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class BacklogGauge {

  private final String name;
  private final Supplier<? extends Number> read;
  private volatile double value = Double.NaN;

  private BacklogGauge(String name, Supplier<? extends Number> read) {
    this.name = name;
    this.read = read;
  }

  public static BacklogGauge register(
      MeterRegistry registry,
      String name,
      String description,
      Tags tags,
      Supplier<? extends Number> read) {
    BacklogGauge backlog = new BacklogGauge(name, read);
    Gauge.builder(name, backlog, gauge -> gauge.value)
        .description(description)
        .tags(tags)
        .strongReference(true) // otherwise the registry holds it weakly
        .register(registry);
    return backlog;
  }

  /**
   * Reads the number. Never throws, so one failing read does not keep the other gauges from being
   * refreshed.
   */
  public void refresh() {
    try {
      value = read.get().doubleValue();
    } catch (RuntimeException e) {
      value = Double.NaN;
      log.warn("Could not read the gauge {}: {}", name, e.toString());
    }
  }
}
