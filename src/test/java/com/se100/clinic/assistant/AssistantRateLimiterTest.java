package com.se100.clinic.assistant;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.shared.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class AssistantRateLimiterTest {
  private static final String ADDRESS = "203.0.113.5";

  private final MovingClock clock = new MovingClock();

  @Test
  void acquire_shouldLimitAGuestByAddress_untilAnHourHasPassed() {
    var limiter = limiter(2, 30, 500);
    limiter.acquire(null, ADDRESS);
    limiter.acquire(null, ADDRESS);

    assertLimited(() -> limiter.acquire(null, ADDRESS));
    assertThatCode(() -> limiter.acquire(null, "203.0.113.6")).doesNotThrowAnyException();

    clock.pass(Duration.ofHours(1));
    assertThatCode(() -> limiter.acquire(null, ADDRESS)).doesNotThrowAnyException();
  }

  @Test
  void acquire_shouldLimitAPatientByAccount_whateverTheAddress() {
    var limiter = limiter(1, 2, 500);
    limiter.acquire(7L, ADDRESS);
    limiter.acquire(7L, "203.0.113.6");

    assertLimited(() -> limiter.acquire(7L, "203.0.113.7"));
    assertThatCode(() -> limiter.acquire(8L, ADDRESS)).doesNotThrowAnyException();
    assertThatCode(() -> limiter.acquire(null, ADDRESS)).doesNotThrowAnyException();
  }

  @Test
  void acquire_shouldStopEveryone_whenTheDayIsUsedUp() {
    var limiter = limiter(10, 30, 2);
    limiter.acquire(7L, ADDRESS);
    limiter.acquire(null, ADDRESS);

    assertLimited(() -> limiter.acquire(8L, "203.0.113.9"));

    clock.pass(Duration.ofDays(1));
    assertThatCode(() -> limiter.acquire(8L, "203.0.113.9")).doesNotThrowAnyException();
  }

  @Test
  void acquire_shouldNotUseUpTheDay_whenACallerIsRefused() {
    var limiter = limiter(1, 30, 2);
    limiter.acquire(null, ADDRESS);
    assertLimited(() -> limiter.acquire(null, ADDRESS));
    assertLimited(() -> limiter.acquire(null, ADDRESS));

    assertThatCode(() -> limiter.acquire(7L, ADDRESS)).doesNotThrowAnyException();
  }

  private AssistantRateLimiter limiter(int guestPerHour, int patientPerHour, int perDay) {
    return new AssistantRateLimiter(clock, guestPerHour, patientPerHour, perDay);
  }

  private static void assertLimited(ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(AssistantErrorCode.ASSISTANT_RATE_LIMITED);
  }

  private static final class MovingClock extends Clock {
    private Instant now = Instant.parse("2026-12-27T01:00:00Z");

    void pass(Duration time) {
      now = now.plus(time);
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }
}
