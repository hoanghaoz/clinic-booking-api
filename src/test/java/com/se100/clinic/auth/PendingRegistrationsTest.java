package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.Ticker;
import com.se100.clinic.auth.enums.UserRole;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PendingRegistrationsTest {
  private final AtomicLong nanos = new AtomicLong();
  private final Ticker ticker = nanos::get;
  private final PendingRegistrations pending =
      new PendingRegistrations(Duration.ofHours(1), Duration.ofSeconds(60), ticker);

  private void advance(Duration time) {
    nanos.addAndGet(time.toNanos());
  }

  private PendingRegistrations.Pending add(String email) {
    return pending.add(email, email, "hashed", UserRole.PATIENT);
  }

  @Test
  void find_shouldReturnWhatWasAdded_byItsToken() {
    PendingRegistrations.Pending added = add("a@example.com");

    assertThat(pending.find(added.token())).contains(added);
    assertThat(added.email()).isEqualTo("a@example.com");
    assertThat(added.passwordHash()).isEqualTo("hashed");
    assertThat(added.role()).isEqualTo(UserRole.PATIENT);
  }

  @Test
  void find_shouldBeEmpty_whenTokenUnknownOrMissing() {
    add("a@example.com");

    assertThat(pending.find("nope")).isEmpty();
    assertThat(pending.find(null)).isEmpty();
  }

  @Test
  void add_shouldKeepTwoRegistrationsOfOneEmailApart() {
    PendingRegistrations.Pending first = add("a@example.com");
    PendingRegistrations.Pending second = add("a@example.com");

    assertThat(second.token()).isNotEqualTo(first.token());
    // Negative ids never collide with a real user id in the OTP store.
    assertThat(first.otpSubjectId()).isNegative();
    assertThat(second.otpSubjectId()).isNegative().isNotEqualTo(first.otpSubjectId());
    assertThat(pending.find(first.token())).contains(first);
  }

  @Test
  void find_shouldBeEmpty_afterTtl() {
    PendingRegistrations.Pending added = add("a@example.com");

    advance(Duration.ofMinutes(59));
    assertThat(pending.find(added.token())).isPresent();
    advance(Duration.ofMinutes(2));
    assertThat(pending.find(added.token())).isEmpty();
  }

  @Test
  void remove_shouldForgetTheRegistration() {
    PendingRegistrations.Pending added = add("a@example.com");

    pending.remove(added.token());

    assertThat(pending.find(added.token())).isEmpty();
  }

  @Test
  void tryAcquireCooldown_shouldAllowOneMailPerAddressPerWindow() {
    assertThat(pending.tryAcquireCooldown("a@example.com")).isTrue();
    assertThat(pending.tryAcquireCooldown("a@example.com")).isFalse();
    assertThat(pending.tryAcquireCooldown("b@example.com")).isTrue();

    advance(Duration.ofSeconds(61));

    assertThat(pending.tryAcquireCooldown("a@example.com")).isTrue();
  }
}
