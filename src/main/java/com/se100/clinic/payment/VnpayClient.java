package com.se100.clinic.payment;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * VNPAY's merchant API. It must not be called inside a transaction: an answer can take as long as
 * the read timeout, and database locks must not be held that long.
 */
@Component
class VnpayClient {

  private final VnpayProperties properties;
  private final VnpaySigner signer;
  private final JsonMapper json;
  private final Clock clock;
  private final HttpClient http;

  VnpayClient(VnpayProperties properties, VnpaySigner signer, JsonMapper json, Clock clock) {
    this.properties = properties;
    this.signer = signer;
    this.json = json;
    this.clock = clock;
    this.http =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(properties.connectTimeout())
            .build();
  }

  /**
   * Asks what became of a payment. The answer is returned as received: the caller checks its
   * signature before believing any of it.
   *
   * @param transactionDate the stored {@code vnp_CreateDate} of the payment
   * @throws VnpayUnavailableException when no answer arrives
   */
  Map<String, String> query(String reference, String transactionDate) {
    Map<String, String> request = baseRequest("querydr", newRequestId());
    request.put("vnp_TxnRef", reference);
    request.put("vnp_OrderInfo", "Truy van giao dich " + reference);
    request.put("vnp_TransactionDate", transactionDate);
    request.put("vnp_SecureHash", signer.queryRequestHash(request));
    return post(request);
  }

  /** A refund of a payment, as it is sent. The id is kept by the caller before the call. */
  record RefundRequest(
      String requestId,
      String reference,
      String transactionDate,
      String transactionNo,
      BigDecimal amount,
      boolean full) {}

  /**
   * Asks VNPAY to return money. An answer, even a good one, only says the request was received: the
   * refund itself is confirmed by querying it.
   *
   * @throws VnpayUnavailableException when no answer arrives; {@link
   *     VnpayUnavailableException#neverReached()} tells whether the request may have arrived
   */
  Map<String, String> refund(RefundRequest refund) {
    Map<String, String> request = baseRequest("refund", refund.requestId());
    request.put("vnp_TransactionType", refund.full() ? "02" : "03");
    request.put("vnp_TxnRef", refund.reference());
    // In hundredths of a dong, as in the payment request.
    request.put("vnp_Amount", Long.toString(refund.amount().movePointRight(2).longValueExact()));
    if (refund.transactionNo() != null) {
      request.put("vnp_TransactionNo", refund.transactionNo());
    }
    request.put("vnp_TransactionDate", refund.transactionDate());
    request.put("vnp_CreateBy", "system");
    request.put("vnp_OrderInfo", "Hoan tien " + refund.reference());
    request.put("vnp_SecureHash", signer.refundRequestHash(request));
    return post(request);
  }

  /** VNPAY refuses an id it has seen the same day. */
  static String newRequestId() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  /** What every request to the merchant API carries. */
  private Map<String, String> baseRequest(String command, String requestId) {
    Map<String, String> request = new HashMap<>();
    request.put("vnp_RequestId", requestId);
    request.put("vnp_Version", "2.1.0");
    request.put("vnp_Command", command);
    request.put("vnp_TmnCode", properties.tmnCode());
    request.put("vnp_CreateDate", VnpayTime.format(clock.instant()));
    request.put("vnp_IpAddr", properties.serverIp());
    return request;
  }

  private Map<String, String> post(Map<String, String> body) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("VNPAY must not be called inside a transaction");
    }
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(properties.apiUrl()))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
            .build();
    HttpResponse<String> response = send(request);
    if (response.statusCode() != 200) {
      throw new VnpayAnswerException("VNPAY answered HTTP " + response.statusCode());
    }
    Map<String, Object> fields;
    try {
      fields = json.readValue(response.body(), new TypeReference<>() {});
    } catch (JacksonException error) {
      throw new VnpayAnswerException("VNPAY answer could not be read", error);
    }
    if (fields == null) {
      throw new VnpayAnswerException("VNPAY answered without a body");
    }
    Map<String, String> answer = new HashMap<>();
    fields.forEach(
        (name, value) -> {
          if (value != null) {
            answer.put(name, value.toString());
          }
        });
    return answer;
  }

  /** The wait covers the whole exchange; the JDK's request timeout ends at the response headers. */
  private HttpResponse<String> send(HttpRequest request) {
    CompletableFuture<HttpResponse<String>> call =
        http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    try {
      return call.get(properties.readTimeout().toMillis(), TimeUnit.MILLISECONDS);
    } catch (ExecutionException | TimeoutException error) {
      call.cancel(true);
      throw new VnpayUnavailableException(error);
    } catch (InterruptedException error) {
      call.cancel(true);
      Thread.currentThread().interrupt();
      throw new VnpayUnavailableException(error);
    }
  }
}
