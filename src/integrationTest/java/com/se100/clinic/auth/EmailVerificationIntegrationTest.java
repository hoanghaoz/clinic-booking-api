package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.shared.mail.Mail;
import com.se100.clinic.shared.mail.MailService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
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

  @Autowired private JdbcTemplate jdbc;

  @MockitoBean private MailService mailService;

  private ResponseEntity<Map<String, Object>> post(String path, Object body) {
    return restTemplate.exchange(
        path, HttpMethod.POST, new HttpEntity<>(body), new ParameterizedTypeReference<>() {});
  }

  private ResponseEntity<Map<String, Object>> requestSignUp(String email, String password) {
    return post(
        "/api/v1/auth/register", Map.of("email", email, "password", password, "role", "PATIENT"));
  }

  /** Returns the registration token. */
  @SuppressWarnings("unchecked")
  private String register(String email, String password) {
    var response = requestSignUp(email, password);
    assertThat(response.getStatusCode().value()).isEqualTo(202);
    return ((Map<String, String>) response.getBody().get("data")).get("registrationToken");
  }

  private ResponseEntity<Map<String, Object>> verifyEmail(String token, String code) {
    return post("/api/v1/auth/verify-email", Map.of("registrationToken", token, "code", code));
  }

  private int accountsWith(String email) {
    return jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email);
  }

  /** The mail is sent on another thread after commit, so wait for it. */
  private String codeSentTo(String email, int mailsSoFar) {
    ArgumentCaptor<Mail> sent = ArgumentCaptor.forClass(Mail.class);
    verify(mailService, timeout(5000).times(mailsSoFar)).send(sent.capture());
    Mail last = sent.getAllValues().getLast();
    assertThat(last.to()).isEqualTo(email);
    return last.code();
  }

  @Test
  void register_thenVerifyEmail_shouldCreateTheAccountOnlyThen() {
    String email = "verify_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    String password = "StrongPassword123!";
    String token = register(email, password);

    assertThat(accountsWith(email)).isZero();
    var tooEarly = post("/api/v1/auth/login", Map.of("username", email, "password", password));
    assertThat(tooEarly.getStatusCode().value()).isEqualTo(401);

    String code = codeSentTo(email, 1);
    assertThat(verifyEmail(token, code).getStatusCode().value()).isEqualTo(204);

    assertThat(
            jdbc.queryForObject(
                "select email_verified_at is not null from users where email = ?",
                Boolean.class,
                email))
        .isTrue();
    var login = post("/api/v1/auth/login", Map.of("username", email, "password", password));
    assertThat(login.getStatusCode().value()).isEqualTo(200);

    // The same code cannot be used twice.
    var reused = verifyEmail(token, code);
    assertThat(reused.getStatusCode().value()).isEqualTo(400);
    assertThat(reused.getBody()).containsEntry("code", "INVALID_OTP");
  }

  @Test
  void verifyEmail_shouldRejectWrongCode_andBurnItAfterFiveTries() {
    String email = "burn_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    String token = register(email, "StrongPassword123!");
    String code = codeSentTo(email, 1);
    String wrong = code.equals("000000") ? "000001" : "000000";

    for (int i = 0; i < 5; i++) {
      var attempt = verifyEmail(token, wrong);
      assertThat(attempt.getStatusCode().value()).isEqualTo(400);
      assertThat(attempt.getBody()).containsEntry("code", "INVALID_OTP");
    }

    // The right code no longer works: the user has to ask for a new one.
    assertThat(verifyEmail(token, code).getStatusCode().value()).isEqualTo(400);
    assertThat(accountsWith(email)).isZero();
  }

  @Test
  void anotherMailToTheSameAddress_shouldWaitOutTheCooldown() {
    String email = "resend_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    String token = register(email, "StrongPassword123!");
    codeSentTo(email, 1);

    var unknown =
        post("/api/v1/auth/resend-verification", Map.of("registrationToken", "no-such-token"));
    var tooSoon = post("/api/v1/auth/resend-verification", Map.of("registrationToken", token));
    var again = requestSignUp(email, "StrongPassword123!");

    assertThat(unknown.getStatusCode().value()).isEqualTo(204);
    assertThat(tooSoon.getStatusCode().value()).isEqualTo(204);
    assertThat(again.getStatusCode().value()).isEqualTo(429);
    assertThat(again.getBody()).containsEntry("code", "OTP_COOLDOWN");
    // None of them caused another mail: the registration mail is still the only one.
    verify(mailService, after(1000).times(1)).send(any(Mail.class));
  }
}
