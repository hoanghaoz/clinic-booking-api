package com.se100.clinic.payment;

import com.se100.clinic.auth.AuthDtos.AccountIdentity;
import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.payment.PaymentDtos.PaymentView;
import com.se100.clinic.payment.PaymentDtos.StartRequest;
import com.se100.clinic.payment.PaymentDtos.StartedPayment;
import com.se100.clinic.payment.PaymentDtos.StartedTransfer;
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
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payments")
@PreAuthorize("hasRole('PATIENT')")
@Tag(name = "Thanh toán")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class PaymentController {
  private final PaymentService payments;
  private final AuthenticatedUserService users;

  @PostMapping("/vnpay")
  @Operation(summary = "Tạo một lần trả tiền cọc và nhận trang thanh toán VNPAY")
  @ApiResponse(
      responseCode = "201",
      description = "Đã tạo; header Location trỏ tới lần thanh toán",
      useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "404",
      description = "APPOINTMENT_NOT_FOUND — lịch không tồn tại hoặc của người khác",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description = "APPOINTMENT_NOT_PAYABLE, DEPOSIT_ALREADY_PAID hoặc PATIENT_PROFILE_REQUIRED",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "503",
      description = "PAYMENT_GATEWAY_NOT_CONFIGURED — chưa cấu hình VNPAY",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<StartedPayment>> start(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody StartRequest request,
      HttpServletRequest http) {
    StartedPayment started =
        payments.startDeposit(userId(jwt), request.appointmentPublicId(), http.getRemoteAddr());
    return ResponseEntity.created(URI.create("/api/v1/payments/" + started.paymentPublicId()))
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(started));
  }

  @PostMapping("/sepay")
  @Operation(summary = "Tạo một lần trả tiền cọc bằng chuyển khoản và nhận mã VietQR")
  @ApiResponse(
      responseCode = "201",
      description = "Đã tạo; header Location trỏ tới lần thanh toán",
      useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "404",
      description = "APPOINTMENT_NOT_FOUND — lịch không tồn tại hoặc của người khác",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description = "APPOINTMENT_NOT_PAYABLE, DEPOSIT_ALREADY_PAID hoặc PATIENT_PROFILE_REQUIRED",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "503",
      description = "PAYMENT_GATEWAY_NOT_CONFIGURED — chưa cấu hình SePay",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<StartedTransfer>> startSepay(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody StartRequest request) {
    StartedTransfer started =
        payments.startSepayDeposit(userId(jwt), request.appointmentPublicId());
    return ResponseEntity.created(URI.create("/api/v1/payments/" + started.paymentPublicId()))
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(started));
  }

  @GetMapping("/{publicId}")
  @Operation(summary = "Xem trạng thái một lần thanh toán của chính bệnh nhân")
  @ApiResponse(responseCode = "200", description = "Thành công", useReturnTypeSchema = true)
  @ApiResponse(
      responseCode = "404",
      description = "PAYMENT_NOT_FOUND — giao dịch không tồn tại hoặc của người khác",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description = "PATIENT_PROFILE_REQUIRED — chưa liên kết hồ sơ bệnh nhân",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<PaymentView>> view(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID publicId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(payments.view(userId(jwt), publicId)));
  }

  private Long userId(Jwt jwt) {
    if (jwt == null) {
      throw new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập");
    }
    return users
        .identityForSubject(jwt.getSubject())
        .map(AccountIdentity::userId)
        .orElseThrow(() -> new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập"));
  }
}
