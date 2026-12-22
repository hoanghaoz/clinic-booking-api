package com.se100.clinic.appointment;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Waitlist offer settings.
 *
 * @param offerDuration how long a waitlist-offered HELD appointment stays reserved awaiting patient
 *     confirmation
 */
@ConfigurationProperties("app.waitlist")
record WaitlistProperties(Duration offerDuration) {

  WaitlistProperties {
    if (offerDuration == null || !offerDuration.isPositive()) {
      throw new IllegalArgumentException("app.waitlist.offer-duration must be positive");
    }
  }

  /** Offer hold never extends past the appointment start time. */
  Instant offerExpiresAt(Instant now, Instant startAt) {
    Instant deadline = now.plus(offerDuration).truncatedTo(ChronoUnit.SECONDS);
    return deadline.isBefore(startAt) ? deadline : startAt;
  }
}
