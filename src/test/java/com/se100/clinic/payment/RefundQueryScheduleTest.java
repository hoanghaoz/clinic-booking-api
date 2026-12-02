package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RefundQueryScheduleTest {
  private static final Instant SENT = Instant.parse("2026-12-01T03:00:00Z");

  @Test
  void firstQuery_shouldBeSixMinutesAfterTheRequest() {
    assertThat(RefundQuerySchedule.first(SENT)).isEqualTo(minutes(6));
  }

  @Test
  void laterQueries_shouldFollowTheMarks_thenRepeatEveryTwelveHours() {
    List<Instant> asked = new ArrayList<>();
    Instant due = RefundQuerySchedule.first(SENT);
    for (int count = 1; count <= RefundQuerySchedule.MAX_QUERIES; count++) {
      asked.add(due);
      var next = RefundQuerySchedule.next(SENT, count, due);
      assertThat(RefundQuerySchedule.isLast(count))
          .isEqualTo(count == RefundQuerySchedule.MAX_QUERIES);
      assertThat(next.isEmpty()).isEqualTo(count == RefundQuerySchedule.MAX_QUERIES);
      due = next.orElse(null);
    }

    assertThat(asked)
        .containsExactly(
            minutes(6),
            minutes(15),
            minutes(30),
            minutes(120),
            minutes(12 * 60),
            minutes(24 * 60),
            minutes(36 * 60),
            minutes(48 * 60),
            minutes(60 * 60),
            minutes(72 * 60));
  }

  @Test
  void queries_shouldBeTen() {
    assertThat(RefundQuerySchedule.MAX_QUERIES).isEqualTo(10);
  }

  /** VNPAY refuses a query repeated too soon, so a late run pushes the next one back. */
  @Test
  void lateQuery_shouldKeepSixMinutesToTheNextOne() {
    assertThat(RefundQuerySchedule.next(SENT, 1, minutes(9))).contains(minutes(15));
    assertThat(RefundQuerySchedule.next(SENT, 2, minutes(500))).contains(minutes(506));
  }

  private static Instant minutes(int after) {
    return SENT.plus(Duration.ofMinutes(after));
  }
}
