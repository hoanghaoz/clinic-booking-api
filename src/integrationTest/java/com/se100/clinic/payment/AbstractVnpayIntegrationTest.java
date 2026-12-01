package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;

/**
 * Plays VNPAY's part. The calls are signed here with the test secret; the signing itself is checked
 * against independent vectors in {@code VnpaySignerTest}.
 */
abstract class AbstractVnpayIntegrationTest extends AbstractPaymentIntegrationTest {
  protected static final String IPN = PAYMENTS + "/vnpay/ipn";

  @Autowired private VnpaySigner signer;

  /** A payment the patient has opened on VNPAY. */
  protected record Attempt(Booked booked, String reference, String amountSent) {}

  protected Attempt attempt(Booked booked) {
    String url = (String) data(pay(booked.token(), booked.publicId())).get("paymentUrl");
    Map<String, String> sent = new HashMap<>();
    for (String pair : URI.create(url).getRawQuery().split("&")) {
      String[] parts = pair.split("=", 2);
      sent.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return new Attempt(booked, sent.get("vnp_TxnRef"), sent.get("vnp_Amount"));
  }

  protected static Map<String, String> success(Attempt attempt) {
    return result(attempt, "00", "00");
  }

  protected static Map<String, String> result(
      Attempt attempt, String responseCode, String transactionStatus) {
    Map<String, String> params = new HashMap<>();
    params.put("vnp_TmnCode", "TESTTMN1");
    params.put("vnp_Amount", attempt.amountSent());
    params.put("vnp_BankCode", "NCB");
    params.put("vnp_OrderInfo", "Dat coc " + attempt.reference());
    params.put("vnp_PayDate", "20261201100005");
    params.put("vnp_ResponseCode", responseCode);
    params.put("vnp_TransactionNo", "14226112");
    params.put("vnp_TransactionStatus", transactionStatus);
    params.put("vnp_TxnRef", attempt.reference());
    return params;
  }

  /** The query string VNPAY would send, signature included. */
  protected String query(Map<String, String> params) {
    return URI.create(signer.paymentUrl(params)).getRawQuery();
  }

  protected Map<String, String> send(Map<String, String> params) {
    return sendQuery(query(params));
  }

  /** No token: VNPAY has none. */
  protected Map<String, String> sendQuery(String query) {
    var response =
        restTemplate.exchange(
            URI.create(IPN + "?" + query),
            HttpMethod.GET,
            null,
            new ParameterizedTypeReference<Map<String, String>>() {});
    assertThat(response.getStatusCode().value()).isEqualTo(200);
    return response.getBody();
  }

  protected Map<String, Object> payment(Attempt attempt) {
    return jdbc.queryForMap(
        "select * from payments where provider_reference = ?", (Object) attempt.reference());
  }

  protected Map<String, Object> appointment(Booked booked) {
    return jdbc.queryForMap(
        "select status, hold_expires_at from appointments where id = ?", booked.id());
  }

  protected List<Map<String, Object>> refunds(Attempt attempt) {
    return jdbc.queryForList(
        "select r.* from refunds r join payments p on p.id = r.payment_id"
            + " where p.provider_reference = ?",
        attempt.reference());
  }

  @SuppressWarnings("unchecked")
  protected Map<String, Object> refundSeenByThePatient(Attempt attempt) {
    var response =
        request(
            HttpMethod.GET,
            PAYMENTS + "/" + payment(attempt).get("public_id"),
            attempt.booked().token(),
            null);
    return (Map<String, Object>) data(response).get("refund");
  }

  protected int confirmations(Booked booked) {
    return jdbc.queryForObject(
        "select count(*) from appointment_histories"
            + " where appointment_id = ? and action = 'CONFIRMED'",
        Integer.class,
        booked.id());
  }

  protected void lockAppointment(Booked booked) {
    jdbc.queryForObject(
        "select id from appointments where id = ? for update", Long.class, booked.id());
  }

  protected void lockPatient(Booked booked) {
    jdbc.queryForObject(
        "select id from patients where id = ? for update", Long.class, booked.patientId());
  }
}
