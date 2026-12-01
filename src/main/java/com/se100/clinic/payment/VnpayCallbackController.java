package com.se100.clinic.payment;

import com.se100.clinic.payment.PaymentDtos.IpnResponse;
import com.se100.clinic.payment.PaymentDtos.ReturnView;
import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The two ways VNPAY's parameters reach this server. Neither takes a token; the signature is the
 * proof. Only the notification records a result: it comes from VNPAY's servers and is answered in
 * VNPAY's format, always with status 200. The return call comes from the customer's browser, only
 * reads, and is answered like the rest of the API.
 */
@RestController
@RequestMapping("/api/v1/payments/vnpay")
@Tag(name = "Thanh toán")
@RequiredArgsConstructor
class VnpayCallbackController {

  private static final Logger log = LoggerFactory.getLogger(VnpayCallbackController.class);
  private final VnpayIpnService notifications;
  private final PaymentService payments;

  @GetMapping("/ipn")
  @Operation(summary = "VNPAY báo kết quả thanh toán, chỉ máy chủ VNPAY gọi")
  IpnResponse ipn(@RequestParam Map<String, String> params) {
    // Caught outside the transaction, so a failure to commit is answered the same way.
    try {
      return notifications.receive(params);
    } catch (RuntimeException error) {
      log.error(
          "VNPAY notification could not be processed, reference={}",
          loggable(params.get("vnp_TxnRef")),
          error);
      return IpnResponse.UNKNOWN_ERROR;
    }
  }

  @GetMapping("/return")
  @Operation(
      summary = "Xem kết quả đã ghi của lần thanh toán khi VNPAY trả trình duyệt về",
      description =
          "Gửi nguyên các tham số VNPAY gắn vào địa chỉ trang return. Không cần đăng nhập. Chỉ"
              + " đọc: trạng thái chỉ đổi khi VNPAY xác nhận với máy chủ.")
  @ApiResponse(responseCode = "200", description = "Thành công", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "400",
      description = "PAYMENT_SIGNATURE_INVALID — thiếu chữ ký hoặc tham số đã bị sửa",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "404",
      description = "PAYMENT_NOT_FOUND — không có giao dịch ứng với tham số",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "503",
      description = "PAYMENT_GATEWAY_NOT_CONFIGURED — chưa cấu hình VNPAY",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<ReturnView>> returned(@RequestParam Map<String, String> params) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(payments.returned(params)));
  }

  /** The value may come from anyone, so only a plain reference reaches the log. */
  private static String loggable(String reference) {
    return reference != null && reference.matches("[0-9A-Za-z]{1,100}") ? reference : "(invalid)";
  }
}
