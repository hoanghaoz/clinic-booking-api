package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** The frontend reads the statuses and error codes of these endpoints from the API document. */
@SuppressWarnings("unchecked")
class PaymentApiDocsIntegrationTest extends AbstractPaymentIntegrationTest {

  @Test
  void startingAPayment_shouldDocumentCreation_andItsOwnErrors() {
    Map<String, Object> responses = responses(PAYMENTS + "/vnpay", "post");

    assertThat(responses).containsKeys("201", "404", "409", "503").doesNotContainKey("200");
    assertThat(description(responses, "404")).contains("APPOINTMENT_NOT_FOUND");
    assertThat(description(responses, "409"))
        .contains("APPOINTMENT_NOT_PAYABLE", "DEPOSIT_ALREADY_PAID", "PATIENT_PROFILE_REQUIRED");
    assertThat(description(responses, "503")).contains("PAYMENT_GATEWAY_NOT_CONFIGURED");
    // The success body is still described next to the status.
    assertThat(responses.get("201").toString()).contains("ApiResultStartedPayment");
  }

  @Test
  void readingAPayment_shouldDocumentItsOwnErrors() {
    Map<String, Object> responses = responses(PAYMENTS + "/{publicId}", "get");

    assertThat(responses).containsKeys("200", "404", "409");
    assertThat(description(responses, "404")).contains("PAYMENT_NOT_FOUND");
    assertThat(description(responses, "409")).contains("PATIENT_PROFILE_REQUIRED");
    assertThat(responses.get("200").toString()).contains("ApiResultPaymentView");
  }

  private Map<String, Object> responses(String path, String method) {
    // This context has JWT on, so the document needs a token too.
    var document = request(HttpMethod.GET, "/v3/api-docs", tokenOf(user("PATIENT")), null);
    assertThat(document.getStatusCode().value()).isEqualTo(200);
    Map<String, Object> docs = document.getBody();
    Map<String, Object> paths = (Map<String, Object>) docs.get("paths");
    Map<String, Object> operation =
        (Map<String, Object>) ((Map<String, Object>) paths.get(path)).get(method);
    return (Map<String, Object>) operation.get("responses");
  }

  private static String description(Map<String, Object> responses, String status) {
    return (String) ((Map<String, Object>) responses.get(status)).get("description");
  }
}
