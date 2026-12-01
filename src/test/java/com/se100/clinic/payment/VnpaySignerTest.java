package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Expected hashes were computed outside Java, so they do not repeat the implementation: {@code
 * printf '%s' "<signed text>" | openssl dgst -sha512 -hmac TESTSECRET0123456789}.
 */
class VnpaySignerTest {
  private static final String PAY_URL = "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html";
  private static final String PAY_TEXT =
      "vnp_Amount=1000000&vnp_Command=pay&vnp_OrderInfo=Dat+coc+abc123"
          + "&vnp_ReturnUrl=http%3A%2F%2Flocalhost%3A5173%2Fpayment%2Freturn"
          + "&vnp_TmnCode=TESTTMN1&vnp_TxnRef=abc123&vnp_Version=2.1.0";
  private static final String PAY_HASH =
      "5a7fd12703c5b354dded403c23964501a4da213693c879b51bf2e5477b8e6864"
          + "944eda8dfe71eb2e1a6219806caae4f431a00aae6ac16ebb7411307dee533dae";
  private static final String QUERY_REQUEST_HASH =
      "b3f4b3ea7c1753451b0de4eb47f0e94629f274df53784c49339d5e9bf0235ece"
          + "6452f1758bef8fe327b775c7ca0ac20c69dd3c00371e2802d85cc247d8b5cc35";
  private static final String QUERY_RESPONSE_HASH =
      "2c25fc466d0d5a6ff0e41f7763e596a606d3db14310d7386f089ce40b7662fdc"
          + "98d7afdea5cdff7c1b3d16e73a7424f87793e5643c265b1047305b612eb0196c";
  private static final String REFUND_REQUEST_HASH =
      "b07fb99431ab58eeb3dcc47284deb452d92a120d0c93ec9ac8147065899e7212"
          + "9fe033f78d84a7679bcfdb15fad55da555a5efffb8618c72ccb86240bf91737f";
  private static final String REFUND_RESPONSE_HASH =
      "f45ce31cbdf6c539d43642dc4530859b1d3b497557dfa4cd8e4b4951dae962a6"
          + "45937fd2b886beb590e2640bfa4c6086b31223ef47285531e5a1ae4627314650";

  private final VnpaySigner signer = new VnpaySigner(properties("TESTSECRET0123456789"));

  @Test
  void paymentUrl_shouldSignSortedAndEncodedParameters_skippingEmptyValues() {
    assertThat(signer.paymentUrl(payParams()))
        .isEqualTo(PAY_URL + "?" + PAY_TEXT + "&vnp_SecureHash=" + PAY_HASH);
  }

  @Test
  void verifyCallback_shouldAcceptSignature_inEitherHexCase() {
    Map<String, String> callback = signedCallback();
    assertThat(signer.verifyCallback(callback)).isTrue();

    callback.put("vnp_SecureHash", PAY_HASH.toUpperCase());
    assertThat(signer.verifyCallback(callback)).isTrue();
  }

  @Test
  void verifyCallback_shouldIgnoreHashType_andParametersOutsideVnpayNamespace() {
    Map<String, String> callback = signedCallback();
    callback.put("vnp_SecureHashType", "HmacSHA512");
    callback.put("utm_source", "mail");

    assertThat(signer.verifyCallback(callback)).isTrue();
  }

  @Test
  void verifyCallback_shouldReject_whenAValueChanged() {
    Map<String, String> callback = signedCallback();
    callback.put("vnp_Amount", "100");

    assertThat(signer.verifyCallback(callback)).isFalse();
  }

  @Test
  void verifyCallback_shouldReject_whenAParameterWasAdded() {
    Map<String, String> callback = signedCallback();
    callback.put("vnp_ResponseCode", "00");

    assertThat(signer.verifyCallback(callback)).isFalse();
  }

  @Test
  void verifyCallback_shouldReject_whenHashIsMissingOrBlank() {
    Map<String, String> callback = signedCallback();
    callback.remove("vnp_SecureHash");
    assertThat(signer.verifyCallback(callback)).isFalse();

    callback.put("vnp_SecureHash", " ");
    assertThat(signer.verifyCallback(callback)).isFalse();
  }

  @Test
  void verifyCallback_shouldReject_whenSignedWithAnotherSecret() {
    VnpaySigner other = new VnpaySigner(properties("ANOTHERSECRET"));

    assertThat(other.verifyCallback(signedCallback())).isFalse();
  }

  @Test
  void signing_shouldFail_whenSecretIsNotConfigured() {
    VnpaySigner unconfigured = new VnpaySigner(properties(""));

    assertThatThrownBy(() -> unconfigured.paymentUrl(payParams()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("VNP_HASH_SECRET");
  }

  @Test
  void queryRequestHash_shouldJoinValuesInVnpayOrder() {
    Map<String, String> request =
        Map.of(
            "vnp_RequestId", "req1",
            "vnp_Version", "2.1.0",
            "vnp_Command", "querydr",
            "vnp_TmnCode", "TESTTMN1",
            "vnp_TxnRef", "abc123",
            "vnp_TransactionDate", "20261201003005",
            "vnp_CreateDate", "20261201004000",
            "vnp_IpAddr", "127.0.0.1",
            "vnp_OrderInfo", "Truy van abc123");

    assertThat(signer.queryRequestHash(request)).isEqualTo(QUERY_REQUEST_HASH);
  }

  @Test
  void verifyQueryResponse_shouldSignAbsentFieldsAsEmpty() {
    // No promotion fields: both are signed as empty strings.
    Map<String, String> response = response("res1", "querydr", "QueryDR Success");
    response.put("vnp_PayDate", "20261201003200");
    response.put("vnp_TransactionNo", "14226112");
    response.put("vnp_TransactionType", "01");
    response.put("vnp_TransactionStatus", "00");
    response.put("vnp_OrderInfo", "Dat coc abc123");
    response.put("vnp_SecureHash", QUERY_RESPONSE_HASH);

    assertThat(signer.verifyQueryResponse(response)).isTrue();

    response.put("vnp_TransactionStatus", "02");
    assertThat(signer.verifyQueryResponse(response)).isFalse();
  }

  @Test
  void refundRequestHash_shouldJoinValuesInVnpayOrder() {
    Map<String, String> request = new HashMap<>();
    request.put("vnp_RequestId", "req2");
    request.put("vnp_Version", "2.1.0");
    request.put("vnp_Command", "refund");
    request.put("vnp_TmnCode", "TESTTMN1");
    request.put("vnp_TransactionType", "02");
    request.put("vnp_TxnRef", "abc123");
    request.put("vnp_Amount", "1000000");
    request.put("vnp_TransactionNo", "14226112");
    request.put("vnp_TransactionDate", "20261201003005");
    request.put("vnp_CreateBy", "system");
    request.put("vnp_CreateDate", "20261201005000");
    request.put("vnp_IpAddr", "127.0.0.1");
    request.put("vnp_OrderInfo", "Hoan tien abc123");

    assertThat(signer.refundRequestHash(request)).isEqualTo(REFUND_REQUEST_HASH);
  }

  @Test
  void verifyRefundResponse_shouldCheckTheRefundFieldOrder() {
    Map<String, String> response = response("res2", "refund", "Refund Success");
    response.put("vnp_PayDate", "20261201005002");
    response.put("vnp_TransactionNo", "14226200");
    response.put("vnp_TransactionType", "02");
    response.put("vnp_TransactionStatus", "05");
    response.put("vnp_OrderInfo", "Hoan tien abc123");
    response.put("vnp_SecureHash", REFUND_RESPONSE_HASH);

    assertThat(signer.verifyRefundResponse(response)).isTrue();
    assertThat(signer.verifyQueryResponse(response)).isFalse();
  }

  private static Map<String, String> payParams() {
    Map<String, String> params = new LinkedHashMap<>();
    params.put("vnp_Version", "2.1.0");
    params.put("vnp_TxnRef", "abc123");
    params.put("vnp_Command", "pay");
    params.put("vnp_TmnCode", "TESTTMN1");
    params.put("vnp_Amount", "1000000");
    params.put("vnp_OrderInfo", "Dat coc abc123");
    params.put("vnp_ReturnUrl", "http://localhost:5173/payment/return");
    params.put("vnp_BankCode", "");
    return params;
  }

  private static Map<String, String> signedCallback() {
    Map<String, String> callback = payParams();
    callback.put("vnp_SecureHash", PAY_HASH);
    return callback;
  }

  private static Map<String, String> response(String id, String command, String message) {
    Map<String, String> response = new HashMap<>();
    response.put("vnp_ResponseId", id);
    response.put("vnp_Command", command);
    response.put("vnp_ResponseCode", "00");
    response.put("vnp_Message", message);
    response.put("vnp_TmnCode", "TESTTMN1");
    response.put("vnp_TxnRef", "abc123");
    response.put("vnp_Amount", "1000000");
    response.put("vnp_BankCode", "NCB");
    return response;
  }

  private static VnpayProperties properties(String secret) {
    return new VnpayProperties(
        "TESTTMN1",
        secret,
        PAY_URL,
        "https://sandbox.vnpayment.vn/merchant_webapi/api/transaction",
        "http://localhost:5173/payment/return",
        "127.0.0.1",
        null,
        null);
  }
}
