package com.se100.clinic.assistant;

import com.se100.clinic.shared.error.BusinessException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Bounds what the paid model providers can be asked for: per caller each hour, and for everyone
 * each day. Counts live in memory, so a restart clears them and each instance counts on its own.
 */
@Component
class AssistantRateLimiter {
  private static final Duration HOUR = Duration.ofHours(1);
  private static final Duration DAY = Duration.ofDays(1);

  /** Calls made since {@code start}. */
  private record Window(Instant start, int used) {
    boolean over(Duration length, Instant now) {
      return !now.isBefore(start.plus(length));
    }

    Window next() {
      return new Window(start, used + 1);
    }
  }

  private final Clock clock;
  private final int guestPerHour;
  private final int patientPerHour;
  private final int perDay;
  private final Map<String, Window> callers = new HashMap<>();
  private Window day;

  AssistantRateLimiter(
      Clock clock,
      @Value("${app.assistant.limit.guest-per-hour}") int guestPerHour,
      @Value("${app.assistant.limit.patient-per-hour}") int patientPerHour,
      @Value("${app.assistant.limit.per-day}") int perDay) {
    this.clock = clock;
    this.guestPerHour = guestPerHour;
    this.patientPerHour = patientPerHour;
    this.perDay = perDay;
  }

  /**
   * Counts one question, or refuses it without counting. A patient is known by account, a guest
   * ({@code userId == null}) by address.
   */
  synchronized void acquire(Long userId, String clientAddress) {
    Instant now = clock.instant();
    if (day == null || day.over(DAY, now)) {
      day = new Window(now, 0);
    }
    if (day.used() >= perDay) {
      throw limited("Trợ lý AI đã hết lượt trong hôm nay, vui lòng quay lại sau");
    }
    // Only accepted calls add an entry, so this stays as small as an hour of traffic.
    callers.values().removeIf(window -> window.over(HOUR, now));
    String key = userId != null ? "user:" + userId : "address:" + clientAddress;
    Window window = callers.getOrDefault(key, new Window(now, 0));
    if (window.used() >= (userId != null ? patientPerHour : guestPerHour)) {
      throw limited("Bạn đã hỏi trợ lý quá nhiều, vui lòng thử lại sau");
    }
    callers.put(key, window.next());
    day = day.next();
  }

  private static BusinessException limited(String message) {
    return new BusinessException(AssistantErrorCode.ASSISTANT_RATE_LIMITED, message);
  }
}
