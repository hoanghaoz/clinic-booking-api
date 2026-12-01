package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class VnpayQueryScheduleTest {
  private static final Instant SENT = Instant.parse("2026-12-01T03:00:00Z");

  @Test
  void firstQuery_shouldBeFiveMinutesAfterSending() {
    assertThat(VnpayQuerySchedule.first(SENT)).isEqualTo(minutes(5));
  }

  @Test
  void laterQueries_shouldFollowTheMarks_whenEachRunsOnTime() {
    List<Instant> asked = new java.util.ArrayList<>();
    Instant due = VnpayQuerySchedule.first(SENT);
    for (int count = 1; count <= 6; count++) {
      asked.add(due);
      var next = VnpayQuerySchedule.next(SENT, count, due);
      assertThat(VnpayQuerySchedule.isLast(count)).isEqualTo(count == 6);
      assertThat(next.isEmpty()).isEqualTo(count == 6);
      due = next.orElse(null);
    }

    assertThat(asked)
        .containsExactly(
            minutes(5), minutes(11), minutes(17), minutes(25), minutes(60), minutes(24 * 60));
  }

  /** VNPAY refuses a query repeated too soon, so a late run pushes the next one back. */
  @Test
  void lateQuery_shouldKeepSixMinutesToTheNextOne() {
    assertThat(VnpayQuerySchedule.next(SENT, 1, minutes(9))).contains(minutes(15));
    assertThat(VnpayQuerySchedule.next(SENT, 2, minutes(500))).contains(minutes(506));
  }

  private static Instant minutes(int after) {
    return SENT.plus(Duration.ofMinutes(after));
  }
}
