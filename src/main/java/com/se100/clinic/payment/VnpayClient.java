package com.se100.clinic.payment;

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
    Map<String, String> request = new HashMap<>();
    // VNPAY refuses an id it has seen the same day.
    request.put("vnp_RequestId", UUID.randomUUID().toString().replace("-", ""));
    request.put("vnp_Version", "2.1.0");
    request.put("vnp_Command", "querydr");
    request.put("vnp_TmnCode", properties.tmnCode());
    request.put("vnp_TxnRef", reference);
    request.put("vnp_OrderInfo", "Truy van giao dich " + reference);
    request.put("vnp_TransactionDate", transactionDate);
    request.put("vnp_CreateDate", VnpayTime.format(clock.instant()));
    request.put("vnp_IpAddr", properties.serverIp());
    request.put("vnp_SecureHash", signer.queryRequestHash(request));
    return post(request);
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
      throw new IllegalStateException("VNPAY answered HTTP " + response.statusCode());
    }
    Map<String, Object> fields = json.readValue(response.body(), new TypeReference<>() {});
    if (fields == null) {
      throw new IllegalStateException("VNPAY answered without a body");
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
