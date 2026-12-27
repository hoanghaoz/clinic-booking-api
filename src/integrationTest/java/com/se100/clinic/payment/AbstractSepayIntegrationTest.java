package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.TestPropertySource;

/** A made-up SePay account on top of the deposit settings. Nothing here calls SePay. */
@TestPropertySource(
    properties = {
      "app.payment.sepay.account-number=0123456789",
      "app.payment.sepay.bank=MBBank",
      "app.payment.sepay.webhook-secret=" + AbstractSepayIntegrationTest.WEBHOOK_SECRET
    })
abstract class AbstractSepayIntegrationTest extends AbstractPaymentIntegrationTest {
  protected static final String ACCOUNT = "0123456789";
  static final String WEBHOOK_SECRET = "integration-test-webhook-secret";

  /** Starts a deposit and returns what the patient is shown. */
  protected Map<String, Object> startTransfer(Booked booked) {
    var response =
        request(
            HttpMethod.POST,
            PAYMENTS + "/sepay",
            booked.token(),
            Map.of("appointmentPublicId", booked.publicId()));
    assertThat(response.getStatusCode().value()).isEqualTo(201);
    return (Map<String, Object>) response.getBody().get("data");
  }
}
