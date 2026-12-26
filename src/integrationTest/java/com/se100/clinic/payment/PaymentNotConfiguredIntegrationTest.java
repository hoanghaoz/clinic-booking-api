package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.auth.JwtTokenService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** No payment credentials: the application starts, and only online payment is unavailable. */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef",
      "app.booking.deposit-percent=0",
      "app.payment.vnpay.tmn-code=",
      "app.payment.vnpay.hash-secret=",
      "app.payment.sepay.account-number=",
      "app.payment.sepay.bank=",
      "app.payment.sepay.webhook-secret="
    })
class PaymentNotConfiguredIntegrationTest extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtTokenService jwt;

  @Test
  void startingAPayment_shouldAnswerServiceUnavailable() {
    long user =
        ScheduleTestData.user(jdbc, "nopay_" + UUID.randomUUID(), "test-password", "PATIENT");
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(
        jwt.issue(
                jdbc.queryForObject(
                    "select public_id::text from users where id = ?", String.class, user))
            .accessToken());

    var response =
        restTemplate.exchange(
            "/api/v1/payments/vnpay",
            HttpMethod.POST,
            new HttpEntity<>(Map.of("appointmentPublicId", UUID.randomUUID()), headers),
            new ParameterizedTypeReference<Map<String, Object>>() {});

    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(response.getBody()).containsEntry("code", "PAYMENT_GATEWAY_NOT_CONFIGURED");
  }

  @Test
  void startingASepayPayment_shouldAnswerServiceUnavailable() {
    long user =
        ScheduleTestData.user(jdbc, "nosepay_" + UUID.randomUUID(), "test-password", "PATIENT");
    String subject =
        jdbc.queryForObject("select public_id::text from users where id = ?", String.class, user);
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(jwt.issue(subject).accessToken());

    var response =
        restTemplate.exchange(
            "/api/v1/payments/sepay",
            HttpMethod.POST,
            new HttpEntity<>(Map.of("appointmentPublicId", UUID.randomUUID()), headers),
            new ParameterizedTypeReference<Map<String, Object>>() {});

    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(response.getBody()).containsEntry("code", "PAYMENT_GATEWAY_NOT_CONFIGURED");
  }

  @Test
  void returningFromVnpay_shouldAnswerServiceUnavailable() {
    var response =
        restTemplate.exchange(
            "/api/v1/payments/vnpay/return?vnp_TxnRef=any&vnp_SecureHash=ab",
            HttpMethod.GET,
            null,
            new ParameterizedTypeReference<Map<String, Object>>() {});

    assertThat(response.getStatusCode().value()).isEqualTo(503);
    assertThat(response.getBody()).containsEntry("code", "PAYMENT_GATEWAY_NOT_CONFIGURED");
  }
}
