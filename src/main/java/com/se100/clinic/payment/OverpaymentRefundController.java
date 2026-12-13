package com.se100.clinic.payment;

import com.se100.clinic.payment.PaymentDtos.CounterSettlement;
import com.se100.clinic.payment.PaymentDtos.OverpaymentRefundView;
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
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments/appointments/{code}")
@PreAuthorize("hasRole('MEDICAL_STAFF')")
@Validated
@Tag(name = "Hoàn tiền thu dư")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class OverpaymentRefundController {
  private final OverpaymentRefundService overpayments;

  @GetMapping("/settlement")
  @Operation(summary = "Xem số bệnh nhân còn phải trả hoặc phòng khám phải trả lại")
  @ApiResponse(responseCode = "200", description = "Thành công", useReturnTypeSchema = true)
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
  ResponseEntity<ApiResult<CounterSettlement>> settlement(
      @AuthenticationPrincipal Jwt jwt, @PathVariable @NotBlank @Size(max = 40) String code) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(overpayments.settlementOf(code, account(jwt))));
  }

  @PostMapping("/refund")
  @Operation(
      summary = "Xác nhận hoàn tiền thu dư",
      description =
          "Hoàn đủ phần phòng khám đang giữ dư. Khoản thu qua VNPAY được xếp hàng hoàn về tài"
              + " khoản đã trả; khoản thu tại quầy được ghi là đã trả lại bệnh nhân.")
  @ApiResponse(responseCode = "200", description = "Đã ghi hoàn", useReturnTypeSchema = true)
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
      description = "NO_OVERPAYMENT — không có tiền thu dư, hoặc đã hoàn rồi",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<OverpaymentRefundView>> refund(
      @AuthenticationPrincipal Jwt jwt, @PathVariable @NotBlank @Size(max = 40) String code) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(overpayments.refundOverpayment(code, account(jwt))));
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
