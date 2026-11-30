package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.junit.jupiter.api.Test;

class VnpayTimeTest {

  /** 17:30 UTC is already the next day in Vietnam. GMT-7 would give 20261130103005. */
  @Test
  void format_shouldWriteTheInstantInGmtPlus7() {
    assertThat(VnpayTime.format(Instant.parse("2026-11-30T17:30:05.987Z")))
        .isEqualTo("20261201003005");
  }

  @Test
  void parse_shouldReadAGmtPlus7Timestamp() {
    assertThat(VnpayTime.parse("20261201003005")).isEqualTo(Instant.parse("2026-11-30T17:30:05Z"));
  }

  @Test
  void parse_shouldRejectImpossibleOrMalformedValues() {
    assertThatThrownBy(() -> VnpayTime.parse("20260231120000"))
        .isInstanceOf(DateTimeParseException.class);
    assertThatThrownBy(() -> VnpayTime.parse("2026-12-01"))
        .isInstanceOf(DateTimeParseException.class);
  }
}
