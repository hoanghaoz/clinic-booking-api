package com.se100.clinic.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * When VNPAY is asked about a payment that has no result yet, counted from the moment it was sent.
 * The first four times fall before an unpaid hold is released, 30 minutes after the booking.
 */
final class VnpayQuerySchedule {

  private static final List<Duration> TIMES =
      List.of(
          Duration.ofMinutes(5),
          Duration.ofMinutes(11),
          Duration.ofMinutes(17),
          Duration.ofMinutes(25),
          Duration.ofHours(1),
          Duration.ofHours(24));

  /** VNPAY refuses a query repeated too soon, so a late one pushes the next back. */
  private static final Duration MIN_GAP = Duration.ofMinutes(6);

  private VnpayQuerySchedule() {}

  static Instant first(Instant sentAt) {
    return sentAt.plus(TIMES.getFirst());
  }

  static boolean isLast(int asked) {
    return asked >= TIMES.size();
  }

  /** The time of the query that follows {@code asked} of them; empty when none is left. */
  static Optional<Instant> next(Instant sentAt, int asked, Instant now) {
    if (isLast(asked)) {
      return Optional.empty();
    }
    Instant planned = sentAt.plus(TIMES.get(asked));
    Instant earliest = now.plus(MIN_GAP);
    return Optional.of(planned.isAfter(earliest) ? planned : earliest);
  }
}
