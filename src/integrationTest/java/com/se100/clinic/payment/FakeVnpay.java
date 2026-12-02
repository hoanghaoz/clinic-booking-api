package com.se100.clinic.payment;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stands in for VNPAY's merchant API: it records every request and answers as the test says. The
 * checksums are computed here from VNPAY's documented field order, apart from the production
 * signer.
 */
final class FakeVnpay {

  static final List<String> QUERY_REQUEST_FIELDS =
      List.of(
          "vnp_RequestId",
          "vnp_Version",
          "vnp_Command",
          "vnp_TmnCode",
          "vnp_TxnRef",
          "vnp_TransactionDate",
          "vnp_CreateDate",
          "vnp_IpAddr",
          "vnp_OrderInfo");
  static final List<String> REFUND_REQUEST_FIELDS =
      List.of(
          "vnp_RequestId",
          "vnp_Version",
          "vnp_Command",
          "vnp_TmnCode",
          "vnp_TransactionType",
          "vnp_TxnRef",
          "vnp_Amount",
          "vnp_TransactionNo",
          "vnp_TransactionDate",
          "vnp_CreateBy",
          "vnp_CreateDate",
          "vnp_IpAddr",
          "vnp_OrderInfo");
  private static final List<String> REFUND_RESPONSE_FIELDS =
      List.of(
          "vnp_ResponseId",
          "vnp_Command",
          "vnp_ResponseCode",
          "vnp_Message",
          "vnp_TmnCode",
          "vnp_TxnRef",
          "vnp_Amount",
          "vnp_BankCode",
          "vnp_PayDate",
          "vnp_TransactionNo",
          "vnp_TransactionType",
          "vnp_TransactionStatus",
          "vnp_OrderInfo");
  private static final List<String> QUERY_RESPONSE_FIELDS =
      List.of(
          "vnp_ResponseId",
          "vnp_Command",
          "vnp_ResponseCode",
          "vnp_Message",
          "vnp_TmnCode",
          "vnp_TxnRef",
          "vnp_Amount",
          "vnp_BankCode",
          "vnp_PayDate",
          "vnp_TransactionNo",
          "vnp_TransactionType",
          "vnp_TransactionStatus",
          "vnp_OrderInfo",
          "vnp_PromotionCode",
          "vnp_PromotionAmount");
  private static final String SECRET = "integration-test-hash-secret";
  private static final JsonMapper JSON = new JsonMapper();

  record Received(String method, String contentType, Map<String, String> fields) {}

  record Answer(int status, String body) {
    /** The connection is closed without any answer, as when VNPAY's side goes down mid-request. */
    static final Answer DROP = new Answer(-1, "");

    static Answer of(Map<String, String> fields) {
      return new Answer(200, JSON.writeValueAsString(fields));
    }
  }

  final List<Received> requests = new CopyOnWriteArrayList<>();
  private final HttpServer server;
  private volatile Function<Map<String, String>, Answer> behaviour;

  private FakeVnpay(HttpServer server) {
    this.server = server;
  }

  static FakeVnpay start() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      FakeVnpay vnpay = new FakeVnpay(server);
      server.createContext("/transaction", vnpay::handle);
      server.setExecutor(
          Executors.newCachedThreadPool(Thread.ofPlatform().daemon().name("vnpay-", 0).factory()));
      server.start();
      return vnpay;
    } catch (IOException error) {
      throw new UncheckedIOException(error);
    }
  }

  String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/transaction";
  }

  void answers(Function<Map<String, String>, Answer> next) {
    behaviour = next;
  }

  void reset() {
    requests.clear();
    // What VNPAY says when it cannot help; nothing may be decided from it.
    behaviour = request -> Answer.of(Map.of("vnp_ResponseCode", "99"));
  }

  /** An unsigned record of a payment of 30,000 dong with the given transaction status. */
  static Map<String, String> record(Map<String, String> request, String transactionStatus) {
    Map<String, String> fields = new HashMap<>();
    fields.put("vnp_ResponseId", "response-1");
    fields.put("vnp_Command", "querydr");
    fields.put("vnp_ResponseCode", "00");
    fields.put("vnp_Message", "QueryDR Success");
    fields.put("vnp_TmnCode", request.get("vnp_TmnCode"));
    fields.put("vnp_TxnRef", request.get("vnp_TxnRef"));
    fields.put("vnp_Amount", "3000000");
    fields.put("vnp_BankCode", "NCB");
    fields.put("vnp_PayDate", "20261201100005");
    fields.put("vnp_TransactionNo", "14226112");
    fields.put("vnp_TransactionType", "01");
    fields.put("vnp_TransactionStatus", transactionStatus);
    fields.put("vnp_OrderInfo", request.get("vnp_OrderInfo"));
    return fields;
  }

  /** An unsigned answer to a refund request, echoing what was asked. */
  static Map<String, String> refundRecord(Map<String, String> request, String transactionStatus) {
    Map<String, String> fields = new HashMap<>();
    fields.put("vnp_ResponseId", "response-2");
    fields.put("vnp_Command", "refund");
    fields.put("vnp_ResponseCode", "00");
    fields.put("vnp_Message", "Refund Success");
    fields.put("vnp_TmnCode", request.get("vnp_TmnCode"));
    fields.put("vnp_TxnRef", request.get("vnp_TxnRef"));
    fields.put("vnp_Amount", request.get("vnp_Amount"));
    fields.put("vnp_BankCode", "NCB");
    fields.put("vnp_PayDate", "20261201110000");
    fields.put("vnp_TransactionNo", "14226200");
    fields.put("vnp_TransactionType", request.get("vnp_TransactionType"));
    fields.put("vnp_TransactionStatus", transactionStatus);
    fields.put("vnp_OrderInfo", request.get("vnp_OrderInfo"));
    return fields;
  }

  static Map<String, String> signedRefund(Map<String, String> response) {
    Map<String, String> fields = new HashMap<>(response);
    fields.put("vnp_SecureHash", hash(REFUND_RESPONSE_FIELDS, response));
    return fields;
  }

  static Map<String, String> signed(Map<String, String> response) {
    Map<String, String> fields = new HashMap<>(response);
    fields.put("vnp_SecureHash", hash(QUERY_RESPONSE_FIELDS, response));
    return fields;
  }

  static String hash(List<String> order, Map<String, String> values) {
    String text =
        order.stream()
            .map(field -> values.getOrDefault(field, ""))
            .collect(Collectors.joining("|"));
    try {
      Mac mac = Mac.getInstance("HmacSHA512");
      mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
      return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException error) {
      throw new IllegalStateException(error);
    }
  }

  private void handle(HttpExchange exchange) throws IOException {
    try (exchange) {
      Map<String, String> fields =
          JSON.readValue(exchange.getRequestBody().readAllBytes(), new TypeReference<>() {});
      requests.add(
          new Received(
              exchange.getRequestMethod(),
              exchange.getRequestHeaders().getFirst("Content-Type"),
              fields));
      Answer answer = behaviour.apply(fields);
      if (answer.status() < 0) {
        throw new IOException("connection dropped by the test");
      }
      byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(answer.status(), body.length);
      exchange.getResponseBody().write(body);
    }
  }
}
