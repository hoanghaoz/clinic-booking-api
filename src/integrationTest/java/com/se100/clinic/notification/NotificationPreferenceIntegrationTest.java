package com.se100.clinic.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.auth.JwtTokenService;
import com.se100.clinic.notification.enums.NotificationChannel;
import com.se100.clinic.notification.enums.NotificationType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** Notification preferences over real HTTP, JWT and PostgreSQL. */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
class NotificationPreferenceIntegrationTest extends AbstractIntegrationTest {

  private static final String URL = "/api/v1/notifications/preferences";

  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtTokenService jwt;
  @Autowired private NotificationPreferenceService preferences;

  private record Account(long userId, String token) {}

  private Account account() {
    long user =
        ScheduleTestData.user(jdbc, "pref_" + UUID.randomUUID(), "test-password", "PATIENT");
    String subject =
        jdbc.queryForObject("select public_id::text from users where id = ?", String.class, user);
    return new Account(user, jwt.issue(subject).accessToken());
  }

  private ResponseEntity<Map<String, Object>> call(
      HttpMethod method, Account account, String body) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(account.token());
    headers.setContentType(MediaType.APPLICATION_JSON);
    return restTemplate.exchange(
        URL, method, new HttpEntity<>(body, headers), new ParameterizedTypeReference<>() {});
  }

  private static boolean enabled(
      ResponseEntity<Map<String, Object>> response, String type, String channel) {
    return ((List<?>) response.getBody().get("data"))
        .stream()
            .map(item -> (Map<?, ?>) item)
            .filter(item -> type.equals(item.get("type")) && channel.equals(item.get("channel")))
            .map(item -> (Boolean) item.get("enabled"))
            .findFirst()
            .orElseThrow();
  }

  @Test
  void everyChannelIsOnByDefault() {
    var response = call(HttpMethod.GET, account(), null);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(enabled(response, "SYSTEM", "IN_APP")).isTrue();
    assertThat(enabled(response, "SYSTEM", "EMAIL")).isTrue();
  }

  @Test
  void switchedOffChannelIsSavedPerUserAndCanBeSwitchedBackOn() {
    Account me = account();
    Account other = account();
    String off =
        "{\"preferences\":[{\"type\":\"SYSTEM\",\"channel\":\"EMAIL\",\"enabled\":false}]}";
    String on = "{\"preferences\":[{\"type\":\"SYSTEM\",\"channel\":\"EMAIL\",\"enabled\":true}]}";

    var updated = call(HttpMethod.PUT, me, off);

    assertThat(updated.getStatusCode().value()).isEqualTo(200);
    assertThat(enabled(updated, "SYSTEM", "EMAIL")).isFalse();
    assertThat(enabled(updated, "SYSTEM", "IN_APP")).isTrue();
    assertThat(preferences.allowedChannels(me.userId(), NotificationType.SYSTEM))
        .containsExactly(NotificationChannel.IN_APP);
    // Another user keeps the default.
    assertThat(enabled(call(HttpMethod.GET, other, null), "SYSTEM", "EMAIL")).isTrue();

    call(HttpMethod.PUT, me, on);
    assertThat(enabled(call(HttpMethod.GET, me, null), "SYSTEM", "EMAIL")).isTrue();
    // The same pair is updated in place, not stored twice.
    assertThat(
            jdbc.queryForObject(
                "select count(*) from notification_preferences where user_id = ?",
                Integer.class,
                me.userId()))
        .isEqualTo(1);
  }

  @Test
  void typeThatIsAlwaysSentCannotBeSwitchedOff() {
    var response =
        call(
            HttpMethod.PUT,
            account(),
            "{\"preferences\":[{\"type\":\"APPOINTMENT_CONFIRMED\",\"channel\":\"EMAIL\","
                + "\"enabled\":false}]}");

    assertThat(response.getStatusCode().value()).isEqualTo(400);
    assertThat(response.getBody().get("code")).isEqualTo("NOTIFICATION_TYPE_NOT_MUTABLE");
  }
}
