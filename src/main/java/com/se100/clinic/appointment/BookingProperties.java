package com.se100.clinic.appointment;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Deposit settings for online booking.
 *
 * @param depositPercent share of the booked price paid before the visit is confirmed; 0 turns
 *     deposits off
 * @param holdDuration how long an unpaid booking holds its slot
 * @param holdGrace how long past that deadline the slot is kept before it is released
 */
@ConfigurationProperties("app.booking")
record BookingProperties(int depositPercent, Duration holdDuration, Duration holdGrace) {

  BookingProperties {
    if (depositPercent < 0 || depositPercent > 100) {
      throw new IllegalArgumentException("DEPOSIT_PERCENT must be between 0 and 100");
    }
    if (holdDuration == null || !holdDuration.isPositive()) {
      throw new IllegalArgumentException("app.booking.hold-duration must be positive");
    }
    if (holdGrace == null || holdGrace.isNegative()) {
      throw new IllegalArgumentException("app.booking.hold-grace must not be negative");
    }
  }

  /** Whole dong, rounded down. */
  BigDecimal depositFor(BigDecimal price) {
    return price
        .multiply(BigDecimal.valueOf(depositPercent))
        .divide(BigDecimal.valueOf(100), 0, RoundingMode.DOWN);
  }

  /** A hold never lasts past the start of the visit. */
  Instant holdExpiresAt(Instant now, Instant startAt) {
    Instant deadline = now.plus(holdDuration).truncatedTo(ChronoUnit.SECONDS);
    return deadline.isBefore(startAt) ? deadline : startAt;
  }
}
