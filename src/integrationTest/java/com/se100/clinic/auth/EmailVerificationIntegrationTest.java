package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.se100.clinic.AbstractIntegrationTest;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Real database and real application; only the mail server is replaced, so the test can read the
 * code the user would receive.
 */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
class EmailVerificationIntegrationTest extends AbstractIntegrationTest {
  private static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

  @Autowired private JdbcTemplate jdbc;

  // The implementation class: the actuator mail health check needs a JavaMailSenderImpl bean.
  @MockitoBean private JavaMailSenderImpl mailSender;

  private ResponseEntity<Map<String, Object>> post(String path, Object body) {
    return restTemplate.exchange(
        path, HttpMethod.POST, new HttpEntity<>(body), new ParameterizedTypeReference<>() {});
  }

  private void register(String email, String password) {
    var response =
        post(
            "/api/v1/auth/register",
            Map.of("email", email, "password", password, "role", "PATIENT"));
    assertThat(response.getStatusCode().value()).isEqualTo(201);
  }

  /** The mail is sent on another thread after commit, so wait for it. */
  private String codeSentTo(String email, int mailsSoFar) {
    ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender, timeout(5000).times(mailsSoFar)).send(sent.capture());
    SimpleMailMessage last = sent.getAllValues().getLast();
    assertThat(last.getTo()).containsExactly(email);
    Matcher matcher = CODE.matcher(last.getText());
    assertThat(matcher.find()).isTrue();
    return matcher.group(1);
  }

  @Test
  void register_thenVerifyEmail_shouldUnlockLogin() {
    String email = "verify_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    String password = "StrongPassword123!";
    register(email, password);

    var blocked = post("/api/v1/auth/login", Map.of("username", email, "password", password));
    assertThat(blocked.getStatusCode().value()).isEqualTo(403);
    assertThat(blocked.getBody()).containsEntry("code", "EMAIL_NOT_VERIFIED");

    String code = codeSentTo(email, 1);
    var verified = post("/api/v1/auth/verify-email", Map.of("email", email, "code", code));
    assertThat(verified.getStatusCode().value()).isEqualTo(204);

    var login = post("/api/v1/auth/login", Map.of("username", email, "password", password));
    assertThat(login.getStatusCode().value()).isEqualTo(200);

    // The same code cannot be used twice.
    var reused = post("/api/v1/auth/verify-email", Map.of("email", email, "code", code));
    assertThat(reused.getStatusCode().value()).isEqualTo(400);
    assertThat(reused.getBody()).containsEntry("code", "INVALID_OTP");
  }

  @Test
  void verifyEmail_shouldRejectWrongCode_andBurnItAfterFiveTries() {
    String email = "burn_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    register(email, "StrongPassword123!");
    String code = codeSentTo(email, 1);
    String wrong = code.equals("000000") ? "000001" : "000000";

    for (int i = 0; i < 5; i++) {
      var attempt = post("/api/v1/auth/verify-email", Map.of("email", email, "code", wrong));
      assertThat(attempt.getStatusCode().value()).isEqualTo(400);
      assertThat(attempt.getBody()).containsEntry("code", "INVALID_OTP");
    }

    // The right code no longer works: the user has to ask for a new one.
    var late = post("/api/v1/auth/verify-email", Map.of("email", email, "code", code));
    assertThat(late.getStatusCode().value()).isEqualTo(400);
    assertThat(
            jdbc.queryForObject(
                "select email_verified_at is null from users where email = ?",
                Boolean.class,
                email))
        .isTrue();
  }

  @Test
  void resendVerification_shouldStaySilent_forUnknownEmailAndInsideCooldown() {
    String email = "resend_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    register(email, "StrongPassword123!");
    codeSentTo(email, 1);

    var unknown = post("/api/v1/auth/resend-verification", Map.of("email", "nobody_" + email));
    var tooSoon = post("/api/v1/auth/resend-verification", Map.of("email", email));

    assertThat(unknown.getStatusCode().value()).isEqualTo(204);
    assertThat(tooSoon.getStatusCode().value()).isEqualTo(204);
    // Neither request caused another mail: the registration mail is still the only one.
    verify(mailSender, after(1000).times(1)).send(any(SimpleMailMessage.class));
  }
}
