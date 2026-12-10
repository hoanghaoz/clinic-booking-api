package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WaitlistPropertiesTest {

  @Test
  void shouldRejectNonPositiveOfferDuration() {
    assertThatThrownBy(() -> new WaitlistProperties(null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new WaitlistProperties(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new WaitlistProperties(Duration.ofMinutes(-5)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void offerExpiresAtShouldClampAtAppointmentStart() {
    WaitlistProperties props = new WaitlistProperties(Duration.ofMinutes(15));
    Instant now = Instant.parse("2026-12-20T01:00:00.500Z");

    assertThat(props.offerExpiresAt(now, Instant.parse("2026-12-20T02:00:00Z")))
        .isEqualTo(Instant.parse("2026-12-20T01:15:00Z"));
    assertThat(props.offerExpiresAt(now, Instant.parse("2026-12-20T01:10:00Z")))
        .isEqualTo(Instant.parse("2026-12-20T01:10:00Z"));
  }
}
