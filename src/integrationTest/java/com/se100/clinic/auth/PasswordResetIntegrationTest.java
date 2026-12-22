package com.se100.clinic.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.se100.clinic.AbstractIntegrationTest;
import java.net.HttpCookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Forgot and reset password on the real application; only the mail server is replaced. */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef"
    })
class PasswordResetIntegrationTest extends AbstractIntegrationTest {
  private static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");
  private static final String OLD_PASSWORD = "OldPassword123!";
  private static final String NEW_PASSWORD = "BrandNew456!";

  @Autowired private JdbcTemplate jdbc;

  // The implementation class: the actuator mail health check needs a JavaMailSenderImpl bean.
  @MockitoBean private JavaMailSenderImpl mailSender;

  private ResponseEntity<Map<String, Object>> post(String path, Object body, String cookie) {
    HttpHeaders headers = new HttpHeaders();
    if (cookie != null) {
      headers.add(HttpHeaders.COOKIE, "refresh_token=" + cookie);
    }
    return restTemplate.exchange(
        path,
        HttpMethod.POST,
        new HttpEntity<>(body, headers),
        new ParameterizedTypeReference<>() {});
  }

  private ResponseEntity<Map<String, Object>> post(String path, Object body) {
    return post(path, body, null);
  }

  /** Registers and verifies an account directly in the database, so tests start from a user. */
  private String newVerifiedAccount() {
    String email = "reset_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    var created =
        post(
            "/api/v1/auth/register",
            Map.of("email", email, "password", OLD_PASSWORD, "role", "PATIENT"));
    assertThat(created.getStatusCode().value()).isEqualTo(201);
    jdbc.update("update users set email_verified_at = now() where email = ?", email);
    return email;
  }

  /**
   * The mails are sent on other threads after commit, so wait for all of them and pick the reset
   * mail by its subject: the registration mail may arrive before or after it.
   */
  private String resetCodeSentTo(String email, int mailsSoFar) {
    ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender, timeout(5000).times(mailsSoFar)).send(sent.capture());
    SimpleMailMessage reset =
        sent.getAllValues().stream()
            .filter(m -> "Mã đặt lại mật khẩu".equals(m.getSubject()))
            .findFirst()
            .orElseThrow();
    assertThat(reset.getTo()).containsExactly(email);
    Matcher matcher = CODE.matcher(reset.getText());
    assertThat(matcher.find()).isTrue();
    return matcher.group(1);
  }

  private static String refreshCookie(ResponseEntity<?> login) {
    List<String> setCookies = login.getHeaders().get(HttpHeaders.SET_COOKIE);
    String header =
        setCookies.stream().filter(h -> h.startsWith("refresh_token=")).findFirst().orElseThrow();
    return HttpCookie.parse(header).getFirst().getValue();
  }

  @Test
  void forgotThenReset_shouldChangePassword_andEndOldSessions() {
    String email = newVerifiedAccount();
    // Two mails in total here: the registration one and the reset one.
    var oldLogin = post("/api/v1/auth/login", Map.of("username", email, "password", OLD_PASSWORD));
    assertThat(oldLogin.getStatusCode().value()).isEqualTo(200);
    String oldRefresh = refreshCookie(oldLogin);

    assertThat(post("/api/v1/auth/forgot-password", Map.of("email", email)).getStatusCode().value())
        .isEqualTo(204);
    String code = resetCodeSentTo(email, 2);

    var reset =
        post(
            "/api/v1/auth/reset-password",
            Map.of("email", email, "code", code, "newPassword", NEW_PASSWORD));
    assertThat(reset.getStatusCode().value()).isEqualTo(204);

    assertThat(post("/api/v1/auth/refresh", null, oldRefresh).getStatusCode().value())
        .isEqualTo(401);
    var withOld = post("/api/v1/auth/login", Map.of("username", email, "password", OLD_PASSWORD));
    assertThat(withOld.getStatusCode().value()).isEqualTo(401);
    var withNew = post("/api/v1/auth/login", Map.of("username", email, "password", NEW_PASSWORD));
    assertThat(withNew.getStatusCode().value()).isEqualTo(200);

    // The code works once.
    var again =
        post(
            "/api/v1/auth/reset-password",
            Map.of("email", email, "code", code, "newPassword", "Another789!Pw"));
    assertThat(again.getStatusCode().value()).isEqualTo(400);
    assertThat(again.getBody()).containsEntry("code", "INVALID_OTP");
  }

  @Test
  void reset_shouldVerifyEmail_whenAccountWasUnverified() {
    String email = "unver_" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    post(
        "/api/v1/auth/register",
        Map.of("email", email, "password", OLD_PASSWORD, "role", "PATIENT"));
    // The account never confirms the registration code; the reset code alone must be enough.
    assertThat(post("/api/v1/auth/forgot-password", Map.of("email", email)).getStatusCode().value())
        .isEqualTo(204);
    String code = resetCodeSentTo(email, 2);

    var reset =
        post(
            "/api/v1/auth/reset-password",
            Map.of("email", email, "code", code, "newPassword", NEW_PASSWORD));

    assertThat(reset.getStatusCode().value()).isEqualTo(204);
    var login = post("/api/v1/auth/login", Map.of("username", email, "password", NEW_PASSWORD));
    assertThat(login.getStatusCode().value()).isEqualTo(200);
  }

  @Test
  void reset_shouldKeepCodeUsable_whenNewPasswordIsTooWeak() {
    String email = newVerifiedAccount();
    post("/api/v1/auth/forgot-password", Map.of("email", email));
    String code = resetCodeSentTo(email, 2);

    var weak =
        post(
            "/api/v1/auth/reset-password",
            Map.of("email", email, "code", code, "newPassword", "short"));
    assertThat(weak.getStatusCode().value()).isEqualTo(400);
    assertThat(weak.getBody()).containsEntry("code", "VALIDATION_ERROR");

    var retry =
        post(
            "/api/v1/auth/reset-password",
            Map.of("email", email, "code", code, "newPassword", NEW_PASSWORD));
    assertThat(retry.getStatusCode().value()).isEqualTo(204);
  }

  private ResponseEntity<Map<String, Object>> verifyCode(String email, String code) {
    return post("/api/v1/auth/verify-reset-code", Map.of("email", email, "code", code));
  }

  private static void assertInvalidOtp(ResponseEntity<Map<String, Object>> response) {
    assertThat(response.getStatusCode().value()).isEqualTo(400);
    assertThat(response.getBody()).containsEntry("code", "INVALID_OTP");
  }

  @Test
  void verifyResetCode_shouldLeaveCodeUsable_evenAfterFourWrongGuesses() {
    String email = newVerifiedAccount();
    post("/api/v1/auth/forgot-password", Map.of("email", email));
    String code = resetCodeSentTo(email, 2);
    String wrong = code.equals("000000") ? "000001" : "000000";
    for (int i = 0; i < 4; i++) {
      assertInvalidOtp(verifyCode(email, wrong));
    }

    var checked = verifyCode(email, code);
    assertThat(checked.getStatusCode().value()).isEqualTo(204);
    assertThat(checked.getHeaders().getCacheControl()).contains("no-store");

    var reset =
        post(
            "/api/v1/auth/reset-password",
            Map.of("email", email, "code", code, "newPassword", NEW_PASSWORD));
    assertThat(reset.getStatusCode().value()).isEqualTo(204);
    // Used up by the reset, so the check refuses it from now on.
    assertInvalidOtp(verifyCode(email, code));
  }

  @Test
  void verifyResetCode_shouldDestroyCodeForBothEndpoints_afterFiveWrongGuesses() {
    String email = newVerifiedAccount();
    post("/api/v1/auth/forgot-password", Map.of("email", email));
    String code = resetCodeSentTo(email, 2);
    String wrong = code.equals("000000") ? "000001" : "000000";
    for (int i = 0; i < 5; i++) {
      assertInvalidOtp(verifyCode(email, wrong));
    }

    assertInvalidOtp(verifyCode(email, code));
    assertInvalidOtp(
        post(
            "/api/v1/auth/reset-password",
            Map.of("email", email, "code", code, "newPassword", NEW_PASSWORD)));
  }

  @Test
  void verifyResetCode_shouldAnswerTheSame_forUnknownEmailAndWrongCode() {
    String email = newVerifiedAccount();

    var unknownEmail = verifyCode("nobody_" + email, "123456");
    var noCodeIssued = verifyCode(email, "123456");

    assertInvalidOtp(unknownEmail);
    assertInvalidOtp(noCodeIssued);
    assertThat(unknownEmail.getBody().get("detail"))
        .isEqualTo(noCodeIssued.getBody().get("detail"));
  }

  @Test
  void forgotPassword_shouldStaySilent_forUnknownEmailAndInsideCooldown() {
    String email = newVerifiedAccount();
    var unknown = post("/api/v1/auth/forgot-password", Map.of("email", "nobody_" + email));
    assertThat(unknown.getStatusCode().value()).isEqualTo(204);

    post("/api/v1/auth/forgot-password", Map.of("email", email));
    resetCodeSentTo(email, 2);
    var tooSoon = post("/api/v1/auth/forgot-password", Map.of("email", email));

    assertThat(tooSoon.getStatusCode().value()).isEqualTo(204);
    // Still two mails in total: registration and the first reset request.
    verify(mailSender, after(1000).times(2)).send(any(SimpleMailMessage.class));
  }
}
