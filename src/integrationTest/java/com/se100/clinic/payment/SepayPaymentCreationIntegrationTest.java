package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

class SepayPaymentCreationIntegrationTest extends AbstractSepayIntegrationTest {

  @Test
  void start_shouldRecordPendingSepayPayment() {
    Booked booked = book(200_000);

    Map<String, Object> started = startTransfer(booked);

    String content = (String) started.get("transferContent");
    assertThat(content).matches("PK[A-Z0-9]{8}");
    assertThat(new BigDecimal(started.get("amount").toString())).isEqualByComparingTo("60000");
    assertThat(started).containsEntry("accountNumber", ACCOUNT).containsEntry("bank", "MBBank");
    assertThat((String) started.get("qrUrl"))
        .startsWith(
            "https://vietqr.app/img?acc=0123456789&bank=MBBank&amount=60000&des=" + content);
    Map<String, Object> row =
        jdbc.queryForMap(
            "select provider, method, kind, status, provider_reference, amount from payments"
                + " where public_id = ?::uuid",
            started.get("paymentPublicId"));
    assertThat(row)
        .containsEntry("provider", "SEPAY")
        .containsEntry("method", "BANK_TRANSFER")
        .containsEntry("kind", "DEPOSIT")
        .containsEntry("status", "PENDING")
        .containsEntry("provider_reference", content);
  }

  @Test
  void start_shouldAnswerNotFound_forAnotherPatientsAppointment() {
    Booked booked = book(200_000);
    Booked other = book(200_000);

    var response =
        request(
            HttpMethod.POST,
            PAYMENTS + "/sepay",
            other.token(),
            Map.of("appointmentPublicId", booked.publicId()));

    assertThat(response.getStatusCode().value()).isEqualTo(404);
  }
}
