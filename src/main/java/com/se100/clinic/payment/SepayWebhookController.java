package com.se100.clinic.payment;

import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.error.BusinessException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * SePay's servers call this with no token; the signature is the proof. The body is read as bytes,
 * because the signature covers exactly what was sent. The answer is the one SePay requires, not the
 * one the rest of the API uses, and any failure is a non-2xx status so SePay sends it again.
 */
@RestController
@RequestMapping("/api/v1/payments/sepay")
@Tag(name = "Thanh toán")
@RequiredArgsConstructor
class SepayWebhookController {

  record SepayAck(boolean success) {}

  private final SepayProperties sepay;
  private final SepaySignature signature;
  private final SepayWebhookService notifications;
  private final JsonMapper json;

  @PostMapping("/webhook")
  @Operation(summary = "SePay báo biến động số dư, chỉ máy chủ SePay gọi")
  @ApiResponse(responseCode = "200", description = "Đã nhận", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "400",
      description = "PAYMENT_SIGNATURE_INVALID — thiếu chữ ký hoặc nội dung đã bị sửa",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "503",
      description = "PAYMENT_GATEWAY_NOT_CONFIGURED — chưa cấu hình SePay",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  SepayAck receive(
      @RequestHeader(name = "X-SePay-Signature", required = false) String signatureHeader,
      @RequestHeader(name = "X-SePay-Timestamp", required = false) String timestampHeader,
      @RequestBody byte[] body) {
    if (!sepay.configured()) {
      throw new BusinessException(
          PaymentErrorCode.PAYMENT_GATEWAY_NOT_CONFIGURED,
          "Thanh toán trực tuyến chưa được cấu hình");
    }
    if (!signature.matches(signatureHeader, timestampHeader, body)) {
      throw new BusinessException(
          PaymentErrorCode.PAYMENT_SIGNATURE_INVALID, "Chữ ký của SePay không hợp lệ");
    }
    notifications.receive(json.readValue(body, SepayNotification.class));
    return new SepayAck(true);
  }
}
