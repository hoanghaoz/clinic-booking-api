package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/**
 * The page the customer's browser comes back to hands VNPAY's parameters to the server. They are
 * only a way to find the payment: what is shown is what the server already recorded.
 */
class VnpayReturnIntegrationTest extends AbstractVnpayIntegrationTest {
  private static final String RETURN = PAYMENTS + "/vnpay/return";

  @Test
  void successInTheAddress_shouldShowTheRecordedStatus_andChangeNothing() {
    Attempt attempt = attempt(book(100000));
    Map<String, Object> paymentBefore = payment(attempt);
    Map<String, Object> appointmentBefore = appointment(attempt.booked());

    var response = comeBack(query(success(attempt)));

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
    Map<?, ?> shown = data(response);
    assertThat(shown.keySet().stream().map(String::valueOf))
        .containsExactlyInAnyOrder("paymentPublicId", "status", "amount", "refund");
    assertThat(shown.get("paymentPublicId")).isEqualTo(paymentBefore.get("public_id").toString());
    assertThat(shown.get("status")).isEqualTo("PENDING");
    assertThat(new BigDecimal(shown.get("amount").toString())).isEqualByComparingTo("30000");
    assertThat(shown.get("refund")).isNull();
    assertThat(payment(attempt)).isEqualTo(paymentBefore);
    assertThat(appointment(attempt.booked())).isEqualTo(appointmentBefore);
    assertThat(confirmations(attempt.booked())).isZero();
    assertThat(refunds(attempt)).isEmpty();
  }

  @Test
  void afterTheNotification_shouldShowItsResult_whateverTheAddressSays() {
    Attempt attempt = attempt(book(100000));
    send(success(attempt));

    var response = comeBack(query(result(attempt, "24", "02")));

    assertThat(data(response).get("status")).isEqualTo("SUCCEEDED");
    assertThat(payment(attempt)).containsEntry("status", "SUCCEEDED");
  }

  @Test
  void moneyBeingReturned_shouldBeShown() {
    Attempt attempt = attempt(book(100000));
    paidDeposit(attempt.booked().id(), "30000");
    send(success(attempt));

    var response = comeBack(query(success(attempt)));

    Map<?, ?> refund = (Map<?, ?>) data(response).get("refund");
    assertThat(refund.get("status")).isEqualTo("PENDING");
    assertThat(new BigDecimal(refund.get("amount").toString())).isEqualByComparingTo("30000");
  }

  @Test
  void wrongSignature_shouldBeRefused() {
    Attempt attempt = attempt(book(100000));
    String signed = query(success(attempt));

    assertRefused(
        comeBack(signed.replace("vnp_BankCode=NCB", "vnp_BankCode=XYZ")),
        400,
        "PAYMENT_SIGNATURE_INVALID");
    assertRefused(
        comeBack(signed.substring(0, signed.indexOf("&vnp_SecureHash"))),
        400,
        "PAYMENT_SIGNATURE_INVALID");
    // An unsigned guess at a reference learns nothing, not even whether it exists.
    assertRefused(comeBack("vnp_TxnRef=unknown"), 400, "PAYMENT_SIGNATURE_INVALID");
  }

  @Test
  void unknownPayment_shouldAnswerNotFound() {
    Attempt attempt = attempt(book(100000));
    Map<String, String> unknown = new HashMap<>(success(attempt));
    unknown.put("vnp_TxnRef", "0".repeat(32));
    Map<String, String> noReference = new HashMap<>(success(attempt));
    noReference.remove("vnp_TxnRef");
    // Another merchant's terminal.
    Map<String, String> otherTerminal = new HashMap<>(success(attempt));
    otherTerminal.put("vnp_TmnCode", "OTHERTMN");

    assertRefused(comeBack(query(unknown)), 404, "PAYMENT_NOT_FOUND");
    assertRefused(comeBack(query(noReference)), 404, "PAYMENT_NOT_FOUND");
    assertRefused(comeBack(query(otherTerminal)), 404, "PAYMENT_NOT_FOUND");
  }

  /** No token: the browser may come back after the session has ended. */
  private ResponseEntity<Map<String, Object>> comeBack(String query) {
    return restTemplate.exchange(
        URI.create(RETURN + "?" + query),
        HttpMethod.GET,
        null,
        new ParameterizedTypeReference<>() {});
  }

  private static void assertRefused(
      ResponseEntity<Map<String, Object>> response, int status, String code) {
    assertThat(response.getStatusCode().value()).isEqualTo(status);
    assertThat(response.getBody()).containsEntry("code", code).doesNotContainKey("data");
  }
}
