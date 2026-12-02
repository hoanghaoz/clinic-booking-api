package com.se100.clinic.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * When VNPAY is asked what became of a refund, counted from the moment the request was sent. The
 * bank takes a while, so the first questions come soon and the later ones are spread out.
 */
final class RefundQuerySchedule {

  /** After these, a query is made every {@link #REPEAT} until {@link #MAX_QUERIES} are used. */
  private static final List<Duration> TIMES =
      List.of(
          Duration.ofMinutes(6),
          Duration.ofMinutes(15),
          Duration.ofMinutes(30),
          Duration.ofHours(2),
          Duration.ofHours(12));

  private static final Duration REPEAT = Duration.ofHours(12);

  static final int MAX_QUERIES = 10;

  /** VNPAY refuses a query repeated too soon, so a late one pushes the next back. */
  private static final Duration MIN_GAP = Duration.ofMinutes(6);

  private RefundQuerySchedule() {}

  static Instant first(Instant requestedAt) {
    return requestedAt.plus(TIMES.getFirst());
  }

  static boolean isLast(int asked) {
    return asked >= MAX_QUERIES;
  }

  /** The time of the query that follows {@code asked} of them; empty when none is left. */
  static Optional<Instant> next(Instant requestedAt, int asked, Instant now) {
    if (isLast(asked)) {
      return Optional.empty();
    }
    Duration offset =
        asked < TIMES.size()
            ? TIMES.get(asked)
            : TIMES.getLast().plus(REPEAT.multipliedBy(asked - TIMES.size() + 1));
    Instant planned = requestedAt.plus(offset);
    Instant earliest = now.plus(MIN_GAP);
    return Optional.of(planned.isAfter(earliest) ? planned : earliest);
  }
}
