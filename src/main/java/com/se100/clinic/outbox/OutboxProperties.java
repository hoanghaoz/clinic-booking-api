package com.se100.clinic.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Retry settings of the outbox relay.
 *
 * @param retryDelay how long to wait before a failed message is sent again
 * @param maxRetries how many times a failed message is sent again before it is marked FAILED; 0
 *     means it is tried once
 * @param isEnabled whether the outbox is enabled
 */
@ConfigurationProperties("app.outbox")
record OutboxProperties(
    @DefaultValue("30s") Duration retryDelay,
    @DefaultValue("5") int maxRetries,
    @DefaultValue("true") boolean isEnabled) {

  OutboxProperties {
    if (retryDelay == null || !retryDelay.isPositive()) {
      throw new IllegalArgumentException("app.outbox.retry-delay must be positive");
    }
    if (maxRetries < 0) {
      throw new IllegalArgumentException("app.outbox.max-retries must not be negative");
    }
  }
}
