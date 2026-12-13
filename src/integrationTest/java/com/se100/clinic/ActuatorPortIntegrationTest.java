package com.se100.clinic;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.test.context.TestPropertySource;

/** Metrics are served on the management port only, without a token, so Prometheus can read them. */
@TestPropertySource(
    properties = {
      // Tests turn metric export off by default.
      "management.prometheus.metrics.export.enabled=true",
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
class ActuatorPortIntegrationTest extends AbstractIntegrationTest {

  @Value("${local.management.port}")
  private int managementPort;

  @Test
  void metrics_shouldBeReadableWithoutAToken_onTheManagementPort() {
    // The request metrics only exist once the API has served something.
    restTemplate.getForEntity("/api/v1/specialties", String.class);

    var response =
        restTemplate.getForEntity(
            "http://localhost:" + managementPort + "/actuator/prometheus", String.class);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    // The metrics the alert rules are written against.
    assertThat(response.getBody())
        .contains(
            "http_server_requests_seconds_count",
            "http_server_requests_seconds_sum",
            "http_server_requests_seconds_bucket",
            "jvm_memory_used_bytes",
            "jvm_memory_max_bytes",
            "hikaricp_connections_pending",
            "outbox_pending",
            "outbox_failed",
            "refund_pending")
        // NaN would mean the number could not be read from the database.
        .doesNotContain("outbox_pending NaN", "outbox_failed NaN", "refund_pending NaN");
  }

  @Test
  void metrics_shouldNotBeServed_onTheApiPort() {
    var response = restTemplate.getForEntity("/actuator/prometheus", String.class);

    assertThat(response.getStatusCode().value()).isNotEqualTo(200);
  }
}
