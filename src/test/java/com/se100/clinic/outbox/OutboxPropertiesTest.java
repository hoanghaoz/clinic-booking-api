package com.se100.clinic.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class OutboxPropertiesTest {

  private static OutboxProperties bind() throws IOException {
    MockEnvironment environment = new MockEnvironment();
    new YamlPropertySourceLoader()
        .load("application", new ClassPathResource("application.yml"))
        .forEach(environment.getPropertySources()::addLast);
    return Binder.get(environment).bind("app.outbox", OutboxProperties.class).get();
  }

  @Test
  void applicationYml_shouldRetryAfterThirtySeconds_atMostFiveTimes() throws IOException {
    OutboxProperties properties = bind();

    assertThat(properties.retryDelay()).isEqualTo(Duration.ofSeconds(30));
    assertThat(properties.maxRetries()).isEqualTo(5);
  }

  @Test
  void retryDelayThatIsMissingOrNotPositive_shouldBeRejected() {
    for (Duration delay : new Duration[] {Duration.ZERO, Duration.ofSeconds(-1), null}) {
      assertThatThrownBy(() -> new OutboxProperties(delay, 5, true))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("retry-delay");
    }
  }

  @Test
  void negativeMaxRetries_shouldBeRejected() {
    assertThatThrownBy(() -> new OutboxProperties(Duration.ofSeconds(30), -1, true))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-retries");
  }

  @Test
  void zeroMaxRetries_shouldBeAllowed_meaningTheMessageIsTriedOnce() {
    assertThat(new OutboxProperties(Duration.ofSeconds(30), 0, true).maxRetries()).isZero();
  }
}
