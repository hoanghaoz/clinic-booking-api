package com.se100.clinic.payment;

import com.se100.clinic.payment.PaymentDtos.CancelRequest;
import com.se100.clinic.payment.PaymentDtos.CollectRequest;
import com.se100.clinic.payment.PaymentDtos.LedgerPayment;
import com.se100.clinic.payment.PaymentDtos.LedgerRefund;
import com.se100.clinic.payment.PaymentDtos.Receipt;
import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments/appointments/{code}")
@PreAuthorize("hasRole('MEDICAL_STAFF')")
@Validated
@Tag(name = "Thu tiền tại quầy")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class CounterPaymentController {
  private final CounterPaymentService counter;

  @PostMapping("/collections")
  @Operation(
      summary = "Ghi nhận tiền đã thu tại quầy",
      description =
          "Số tiền phải đúng bằng collectNow.amount của GET settlement. Thu đủ cọc thì lịch đang giữ"
              + " chỗ được xác nhận.")
  @ApiResponse(responseCode = "201", description = "Đã ghi nhận", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "403",
      description = "FORBIDDEN — nhân viên không được phân công tại cơ sở của lịch hẹn",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "404",
      description = "APPOINTMENT_NOT_FOUND — không có lịch hẹn mang mã này",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description = "APPOINTMENT_NOT_COLLECTABLE, NOTHING_TO_COLLECT hoặc AMOUNT_MISMATCH",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<Receipt>> collect(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable @NotBlank @Size(max = 40) String code,
      @Valid @RequestBody CollectRequest request) {
    Receipt receipt = counter.collect(code, account(jwt), request);
    return ResponseEntity.created(URI.create("/api/v1/payments/appointments/" + code + "/ledger"))
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(receipt));
  }

  @PostMapping("/collections/{paymentPublicId}/cancel")
  @Operation(
      summary = "Hủy một khoản thu tại quầy ghi nhầm",
      description = "Khoản thu vẫn còn trong sổ với người hủy và lý do; số tiền trở lại phải thu.")
  @ApiResponse(responseCode = "200", description = "Đã hủy", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "403",
      description = "FORBIDDEN — nhân viên không được phân công tại cơ sở của lịch hẹn",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "404",
      description = "APPOINTMENT_NOT_FOUND hoặc PAYMENT_NOT_FOUND",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description = "PAYMENT_NOT_CANCELLABLE — không phải thu tại quầy, đã hủy hoặc đã hoàn tiền",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<LedgerPayment>> cancel(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable @NotBlank @Size(max = 40) String code,
      @PathVariable UUID paymentPublicId,
      @Valid @RequestBody CancelRequest request) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(counter.cancel(code, account(jwt), paymentPublicId, request.reason())));
  }

  @GetMapping("/collections/{paymentPublicId}/receipt")
  @Operation(summary = "Tải phiếu thu (PDF) của một khoản đã thu")
  @ApiResponse(
      responseCode = "200",
      description = "File PDF",
      content = @Content(mediaType = "application/pdf"))
  @ApiResponse(
      responseCode = "409",
      description = "PAYMENT_NOT_RECEIVED — chưa thu được tiền hoặc đã hủy",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<byte[]> receipt(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable @NotBlank @Size(max = 40) String code,
      @PathVariable UUID paymentPublicId) {
    var file = counter.receipt(code, account(jwt), paymentPublicId);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.APPLICATION_PDF)
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(file.fileName()).build().toString())
        .body(file.content());
  }

  @PostMapping("/refunds/{refundPublicId}/confirm")
  @Operation(
      summary = "Xác nhận đã trả tiền hoàn cho bệnh nhân",
      description =
          "Cho khoản hoàn đang chờ mà không đi qua VNPAY (tiền mặt, thẻ, chuyển khoản, SePay). Chỉ"
              + " bấm sau khi đã thực sự trả tiền.")
  @ApiResponse(responseCode = "200", description = "Đã ghi nhận", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "403",
      description = "FORBIDDEN — nhân viên không được phân công tại cơ sở của lịch hẹn",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "404",
      description = "APPOINTMENT_NOT_FOUND hoặc REFUND_NOT_FOUND",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description = "REFUND_NOT_CONFIRMABLE — đã hoàn rồi hoặc là khoản hoàn qua VNPAY",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<LedgerRefund>> confirmRefund(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable @NotBlank @Size(max = 40) String code,
      @PathVariable UUID refundPublicId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(counter.confirmHandedBack(code, account(jwt), refundPublicId)));
  }

  /** The public id of the logged-in account, which is the subject of its token. */
  private static UUID account(Jwt jwt) {
    try {
      return UUID.fromString(jwt.getSubject());
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập");
    }
  }
}
