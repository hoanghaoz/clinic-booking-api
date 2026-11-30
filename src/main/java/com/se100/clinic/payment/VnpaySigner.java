package com.se100.clinic.payment;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * VNPAY 2.1.0 checksums, all HMAC-SHA512 in lowercase hex.
 *
 * <p>The payment URL, the IPN and the return URL sign {@code name=value} pairs sorted by name,
 * URL-encoded and joined with {@code &}. The query and refund API signs bare values joined with
 * {@code |}, in an order VNPAY fixes for each message.
 */
@Component
class VnpaySigner {

  private static final String ALGORITHM = "HmacSHA512";
  private static final String SECURE_HASH = "vnp_SecureHash";
  private static final String SECURE_HASH_TYPE = "vnp_SecureHashType";

  private static final List<String> QUERY_REQUEST =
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
  private static final List<String> REFUND_REQUEST =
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
  private static final List<String> REFUND_RESPONSE =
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
  private static final List<String> QUERY_RESPONSE =
      Stream.concat(REFUND_RESPONSE.stream(), Stream.of("vnp_PromotionCode", "vnp_PromotionAmount"))
          .toList();

  private final VnpayProperties properties;

  VnpaySigner(VnpayProperties properties) {
    this.properties = properties;
  }

  /** The URL the customer is redirected to. */
  String paymentUrl(Map<String, String> params) {
    String query = signedQuery(params);
    return properties.payUrl() + "?" + query + "&" + SECURE_HASH + "=" + hmac(query);
  }

  /**
   * Checks an IPN or return URL call; parameters outside the {@code vnp_} namespace are ignored.
   */
  boolean verifyCallback(Map<String, String> params) {
    Map<String, String> signed =
        params.entrySet().stream()
            .filter(entry -> entry.getKey().startsWith("vnp_"))
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    return matches(params.get(SECURE_HASH), signedQuery(signed));
  }

  String queryRequestHash(Map<String, String> request) {
    return hmac(joined(QUERY_REQUEST, request));
  }

  boolean verifyQueryResponse(Map<String, String> response) {
    return matches(response.get(SECURE_HASH), joined(QUERY_RESPONSE, response));
  }

  String refundRequestHash(Map<String, String> request) {
    return hmac(joined(REFUND_REQUEST, request));
  }

  boolean verifyRefundResponse(Map<String, String> response) {
    return matches(response.get(SECURE_HASH), joined(REFUND_RESPONSE, response));
  }

  private static String signedQuery(Map<String, String> params) {
    return new TreeMap<>(params)
        .entrySet().stream()
            .filter(entry -> !entry.getKey().equals(SECURE_HASH))
            .filter(entry -> !entry.getKey().equals(SECURE_HASH_TYPE))
            .filter(entry -> StringUtils.hasLength(entry.getValue()))
            .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
            .collect(Collectors.joining("&"));
  }

  /** US-ASCII as in VNPAY's Java sample. */
  private static String encode(String text) {
    return URLEncoder.encode(text, StandardCharsets.US_ASCII);
  }

  private static String joined(List<String> fields, Map<String, String> values) {
    return fields.stream()
        .map(field -> values.getOrDefault(field, ""))
        .collect(Collectors.joining("|"));
  }

  /** Constant-time comparison, so the answer does not leak how much of a forged hash was right. */
  private boolean matches(String received, String signedText) {
    if (!StringUtils.hasText(received)) {
      return false;
    }
    return MessageDigest.isEqual(
        hmac(signedText).getBytes(StandardCharsets.US_ASCII),
        received.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII));
  }

  private String hmac(String text) {
    if (!StringUtils.hasText(properties.hashSecret())) {
      throw new IllegalStateException("VNP_HASH_SECRET is not set");
    }
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(
          new SecretKeySpec(properties.hashSecret().getBytes(StandardCharsets.UTF_8), ALGORITHM));
      return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException error) {
      throw new IllegalStateException("HMAC-SHA512 is not available", error);
    }
  }
}
