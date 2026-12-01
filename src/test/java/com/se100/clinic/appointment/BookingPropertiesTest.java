package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class BookingPropertiesTest {
  private static final Instant NOW = Instant.parse("2026-12-01T01:00:00.123456Z");

  @Test
  void applicationYml_shouldTurnDepositsOffByDefault() throws IOException {
    BookingProperties properties = bind(new MockEnvironment());

    assertThat(properties.depositPercent()).isZero();
    assertThat(properties.holdDuration()).isEqualTo(Duration.ofMinutes(15));
    assertThat(properties.holdGrace()).isEqualTo(Duration.ofMinutes(15));
  }

  @Test
  void applicationYml_shouldReadTheDepositPercentFromTheEnvironment() throws IOException {
    BookingProperties properties =
        bind(new MockEnvironment().withProperty("DEPOSIT_PERCENT", "30"));

    assertThat(properties.depositPercent()).isEqualTo(30);
  }

  @Test
  void percentOutsideZeroToHundred_shouldBeRejected() {
    for (int percent : new int[] {-1, 101}) {
      assertThatThrownBy(() -> properties(percent))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("DEPOSIT_PERCENT");
    }
  }

  @Test
  void holdDurationThatIsNotPositive_shouldBeRejected() {
    for (Duration duration : new Duration[] {Duration.ZERO, null}) {
      assertThatThrownBy(() -> new BookingProperties(30, duration, Duration.ZERO))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("hold-duration");
    }
  }

  @Test
  void holdGraceThatIsMissingOrNegative_shouldBeRejected() {
    for (Duration grace : new Duration[] {Duration.ofSeconds(-1), null}) {
      assertThatThrownBy(() -> new BookingProperties(30, Duration.ofMinutes(15), grace))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("hold-grace");
    }
  }

  /** VNPAY takes whole dong, and the patient is never asked for more than the share. */
  @Test
  void depositFor_shouldRoundDownToAWholeDong() {
    assertThat(properties(30).depositFor(new BigDecimal("150000.00")))
        .isEqualByComparingTo("45000");
    assertThat(properties(30).depositFor(new BigDecimal("99999.00"))).isEqualByComparingTo("29999");
    assertThat(properties(30).depositFor(new BigDecimal("99999.00")).scale()).isZero();
    assertThat(properties(100).depositFor(new BigDecimal("120000.00")))
        .isEqualByComparingTo("120000");
  }

  @Test
  void depositFor_shouldBeZero_whenDepositsAreOffOrTheShareIsBelowOneDong() {
    assertThat(properties(0).depositFor(new BigDecimal("150000.00"))).isEqualByComparingTo("0");
    assertThat(properties(30).depositFor(new BigDecimal("3.00"))).isEqualByComparingTo("0");
  }

  @Test
  void holdExpiresAt_shouldBeTheHoldDurationFromNow_inWholeSeconds() {
    assertThat(properties(30).holdExpiresAt(NOW, NOW.plus(Duration.ofDays(2))))
        .isEqualTo(Instant.parse("2026-12-01T01:15:00Z"));
  }

  @Test
  void holdExpiresAt_shouldNotPassTheStartOfTheVisit() {
    Instant startAt = Instant.parse("2026-12-01T01:05:00Z");

    assertThat(properties(30).holdExpiresAt(NOW, startAt)).isEqualTo(startAt);
  }

  private static BookingProperties properties(int percent) {
    return new BookingProperties(percent, Duration.ofMinutes(15), Duration.ofMinutes(15));
  }

  private static BookingProperties bind(MockEnvironment environment) throws IOException {
    new YamlPropertySourceLoader()
        .load("application", new ClassPathResource("application.yml"))
        .forEach(environment.getPropertySources()::addLast);
    return Binder.get(environment).bind("app.booking", BookingProperties.class).get();
  }
}
