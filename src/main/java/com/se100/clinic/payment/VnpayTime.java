package com.se100.clinic.payment;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;

/**
 * VNPAY dates are {@code yyyyMMddHHmmss} in GMT+7. The offset is fixed here: it is VNPAY's
 * contract, not the application time zone. VNPAY's Java sample uses the zone {@code Etc/GMT+7},
 * which is UTC-7.
 */
final class VnpayTime {

  private static final ZoneOffset GMT_PLUS_7 = ZoneOffset.ofHours(7);
  private static final DateTimeFormatter FORMAT =
      DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT);

  private VnpayTime() {}

  static String format(Instant instant) {
    return FORMAT.format(instant.atOffset(GMT_PLUS_7));
  }

  static Instant parse(String value) {
    return LocalDateTime.parse(value, FORMAT).toInstant(GMT_PLUS_7);
  }

  /** For a date VNPAY may leave out, such as the pay date. */
  static Instant parseOr(String value, Instant absent) {
    return value == null || value.isBlank() ? absent : parse(value);
  }
}
