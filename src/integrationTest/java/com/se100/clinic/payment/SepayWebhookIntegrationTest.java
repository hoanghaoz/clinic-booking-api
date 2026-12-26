package com.se100.clinic.payment;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** A booking of 200000 asks for a deposit of 60000. */
@ExtendWith(OutputCaptureExtension.class)
class SepayWebhookIntegrationTest extends AbstractSepayIntegrationTest {

  private record Transfer(Booked booked, String content) {}

  private Transfer transfer() {
    Booked booked = book(200_000);
    return new Transfer(booked, (String) startTransfer(booked).get("transferContent"));
  }

  @Test
  void webhook_shouldConfirmAppointment_whenAmountAndCodeMatch() {
    Transfer transfer = transfer();

    var response = deliver(body(9001, ACCOUNT, "\"" + transfer.content() + "\"", "in", 60000));

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(response.getBody()).isEqualTo("{\"success\":true}");
    assertThat(payment(transfer))
        .containsEntry("status", "SUCCEEDED")
        .containsEntry("provider_transaction_no", "9001");
    assertThat(
            jdbc.queryForObject(
                    "select paid_at from payments where provider_reference = ?",
                    java.sql.Timestamp.class,
                    transfer.content())
                .toInstant())
        .isEqualTo(Instant.parse("2026-12-26T03:15:30Z"));
    assertThat(appointmentStatus(transfer)).isEqualTo("CONFIRMED");
  }

  @Test
  void webhook_shouldApplyOnce_whenDeliveredTwice(CapturedOutput output) {
    Transfer transfer = transfer();
    String body = body(9002, ACCOUNT, "\"" + transfer.content() + "\"", "in", 60000);

    deliver(body);
    var again = deliver(body);

    assertThat(again.getStatusCode().value()).isEqualTo(200);
    assertThat(appointmentStatus(transfer)).isEqualTo("CONFIRMED");
    assertThat(refunds(transfer)).isEmpty();
    assertThat(output).doesNotContain("SePay transfer 9002");
  }

  @Test
  void webhook_shouldAskForAPerson_whenTheSameCodeIsPaidAgain(CapturedOutput output) {
    Transfer transfer = transfer();
    String content = "\"" + transfer.content() + "\"";
    deliver(body(9003, ACCOUNT, content, "in", 60000));

    var again = deliver(body(9004, ACCOUNT, content, "in", 60000));

    assertThat(again.getStatusCode().value()).isEqualTo(200);
    assertThat(payment(transfer)).containsEntry("provider_transaction_no", "9003");
    assertThat(output).contains("SePay transfer 9004 of 60000 is extra money");
  }

  @Test
  void webhook_shouldReject_whenSignatureIsWrong() {
    Transfer transfer = transfer();
    String body = body(9005, ACCOUNT, "\"" + transfer.content() + "\"", "in", 60000);

    var response = post(body, "sha256=" + "0".repeat(64));

    assertThat(response.getStatusCode().value()).isEqualTo(400);
    assertThat(response.getBody()).contains("PAYMENT_SIGNATURE_INVALID");
    assertUnpaid(transfer);
  }

  @Test
  void webhook_shouldLeaveHeld_whenAmountDiffers(CapturedOutput output) {
    Transfer transfer = transfer();

    var response = deliver(body(9006, ACCOUNT, "\"" + transfer.content() + "\"", "in", 59000));

    assertThat(response.getBody()).isEqualTo("{\"success\":true}");
    assertUnpaid(transfer);
    assertThat(output).contains("SePay transfer 9006 of 59000 does not match");
  }

  @Test
  void webhook_shouldIgnore_whenTransferIsOutgoingOrAccountDiffers() {
    Transfer transfer = transfer();
    String content = "\"" + transfer.content() + "\"";

    var outgoing = deliver(body(9007, ACCOUNT, content, "out", 60000));
    var elsewhere = deliver(body(9008, "999999999", content, "in", 60000));

    assertThat(outgoing.getStatusCode().value()).isEqualTo(200);
    assertThat(elsewhere.getStatusCode().value()).isEqualTo(200);
    assertUnpaid(transfer);
  }

  @Test
  void webhook_shouldAnswerSuccess_whenCodeIsUnknownOrNull() {
    var unknown = deliver(body(9009, ACCOUNT, "\"PKZZZZZZZZ\"", "in", 60000));
    var none = deliver(body(9010, ACCOUNT, "null", "in", 60000));

    assertThat(unknown.getBody()).isEqualTo("{\"success\":true}");
    assertThat(none.getBody()).isEqualTo("{\"success\":true}");
  }

  @Test
  void webhook_shouldQueueRefund_whenAppointmentNoLongerAccepts() {
    Transfer transfer = transfer();
    jdbc.update(
        "update appointments set status = 'EXPIRED', hold_expires_at = null where id = ?",
        transfer.booked().id());

    deliver(body(9011, ACCOUNT, "\"" + transfer.content() + "\"", "in", 60000));

    assertThat(payment(transfer)).containsEntry("status", "SUCCEEDED");
    assertThat(appointmentStatus(transfer)).isEqualTo("EXPIRED");
    assertThat(refunds(transfer))
        .singleElement()
        .satisfies(
            refund -> {
              assertThat(refund).containsEntry("provider", "SEPAY");
              assertThat(refund).containsEntry("status", "PENDING");
              assertThat((BigDecimal) refund.get("amount")).isEqualByComparingTo("60000");
            });
  }

  /** As SePay writes it; {@code code} is a JSON value. */
  private static String body(
      long id, String account, String code, String transferType, int amount) {
    return """
        {"id":%d,"gateway":"MBBank","transactionDate":"2026-12-26 10:15:30",\
        "accountNumber":"%s","subAccount":"","code":%s,"content":"chuyen tien",\
        "transferType":"%s","description":"","transferAmount":%d,"accumulated":0,\
        "referenceCode":"FT1"}"""
        .formatted(id, account, code, transferType, amount);
  }

  private ResponseEntity<String> deliver(String body) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(WEBHOOK_SECRET.getBytes(UTF_8), "HmacSHA256"));
      byte[] signed = mac.doFinal(("1735200000." + body).getBytes(UTF_8));
      return post(body, "sha256=" + HexFormat.of().formatHex(signed));
    } catch (GeneralSecurityException error) {
      throw new IllegalStateException(error);
    }
  }

  private ResponseEntity<String> post(String body, String signature) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.set("X-SePay-Signature", signature);
    headers.set("X-SePay-Timestamp", "1735200000");
    return restTemplate.exchange(
        PAYMENTS + "/sepay/webhook",
        HttpMethod.POST,
        new HttpEntity<>(body, headers),
        String.class);
  }

  private Map<String, Object> payment(Transfer transfer) {
    return jdbc.queryForMap(
        "select status, provider_transaction_no from payments where provider_reference = ?",
        transfer.content());
  }

  private List<Map<String, Object>> refunds(Transfer transfer) {
    return jdbc.queryForList(
        "select r.provider, r.status, r.amount from refunds r join payments p on p.id ="
            + " r.payment_id where p.provider_reference = ?",
        transfer.content());
  }

  private String appointmentStatus(Transfer transfer) {
    return jdbc.queryForObject(
        "select status from appointments where id = ?", String.class, transfer.booked().id());
  }

  private void assertUnpaid(Transfer transfer) {
    assertThat(payment(transfer)).containsEntry("status", "PENDING");
    assertThat(appointmentStatus(transfer)).isEqualTo("HELD");
  }
}
