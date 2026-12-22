package com.se100.clinic.appointment;

import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.appointment.WaitlistDtos.CreateWaitlistRequest;
import com.se100.clinic.appointment.WaitlistDtos.WaitlistItem;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import com.se100.clinic.auth.AuthDtos.AccountIdentity;
import com.se100.clinic.auth.AuthenticatedUserService;
import com.se100.clinic.shared.PageParams;
import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/waitlists")
@PreAuthorize("hasRole('PATIENT')")
@Tag(
    name = "Danh sách chờ",
    description = "Đăng ký, theo dõi và xác nhận giữ chỗ ưu tiên (WAIT-01–03)")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class WaitlistController {

  private final WaitlistService waitlistService;
  private final AuthenticatedUserService users;

  @PostMapping
  @Operation(
      summary = "Đăng ký danh sách chờ cho ca/khung giờ đã đầy",
      description =
          "Bỏ trống requestedStartAt và requestedEndAt để đăng ký chờ bất kỳ khung giờ nào trong ca; "
              + "hoặc chỉ định khung giờ cụ thể. Từ chối nếu khung giờ vẫn còn chỗ hoặc đăng ký trùng.")
  @ApiResponse(responseCode = "201", description = "Đăng ký danh sách chờ thành công")
  @ApiResponse(
      responseCode = "403",
      description = "ONLINE_BOOKING_RESTRICTED",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "404",
      description = "SCHEDULE_NOT_FOUND, MEDICAL_PACKAGE_NOT_FOUND, MEDICAL_SERVICE_NOT_FOUND",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description =
          "WAITLIST_SLOT_AVAILABLE, WAITLIST_DUPLICATE, PATIENT_PROFILE_REQUIRED, "
              + "SCHEDULE_NOT_OPEN, BOOKING_SPECIALTY_MISMATCH, BOOKING_PRODUCT_INELIGIBLE",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<WaitlistItem>> register(
      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateWaitlistRequest request) {
    WaitlistItem created = waitlistService.register(userId(jwt), request);
    return ResponseEntity.created(URI.create("/api/v1/waitlists/me/" + created.publicId()))
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(created));
  }

  @GetMapping("/me")
  @Operation(
      summary = "Danh sách đăng ký chờ của tôi",
      description =
          "Sắp xếp được theo: createdAt, requestedStartAt, priority. Mặc định ưu tiên mục đang "
              + "được mời giữ chỗ (OFFERED), rồi WAITING, mới nhất trước.")
  ApiResult<List<WaitlistItem>> listMine(
      @AuthenticationPrincipal Jwt jwt,
      @Parameter(
              description = "Lọc theo trạng thái chờ: WAITING, OFFERED, BOOKED, CANCELLED, EXPIRED")
          @RequestParam(required = false)
          WaitlistStatus status,
      @ParameterObject PageParams pageParams) {
    var pageable =
        pageParams.toPageable(WaitlistService.SORTABLE_FIELDS, WaitlistService.DEFAULT_SORT);
    return ApiResult.of(waitlistService.listMine(userId(jwt), status, pageable));
  }

  @GetMapping("/me/{publicId}")
  @Operation(summary = "Chi tiết một mục đăng ký chờ của tôi")
  @ApiResponse(
      responseCode = "404",
      description = "WAITLIST_NOT_FOUND",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<WaitlistItem>> getMine(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID publicId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(waitlistService.getMine(userId(jwt), publicId)));
  }

  @PostMapping("/me/{publicId}/confirm")
  @Operation(
      summary = "Xác nhận lời mời giữ chỗ ưu tiên trong hạn",
      description =
          "Chuyển lịch giữ chỗ HELD thành lịch hẹn chính thức CONFIRMED và trả phiếu kèm mã QR. "
              + "Nếu cấu hình hệ thống yêu cầu tạm ứng (depositRequired > 0), trả 409 WAITLIST_DEPOSIT_REQUIRED.")
  @ApiResponse(
      responseCode = "403",
      description = "ONLINE_BOOKING_RESTRICTED",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "404",
      description = "WAITLIST_NOT_FOUND",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description =
          "WAITLIST_NOT_OFFERED, WAITLIST_OFFER_EXPIRED, WAITLIST_DEPOSIT_REQUIRED, "
              + "APPOINTMENT_OVERLAP, APPOINTMENT_OTHER_CLINIC_SAME_SHIFT",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<Ticket>> confirm(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID publicId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(waitlistService.confirmOffer(userId(jwt), publicId)));
  }

  @DeleteMapping("/me/{publicId}")
  @Operation(
      summary = "Hủy đăng ký danh sách chờ hoặc từ chối lời mời giữ chỗ",
      description = "Hủy mục đang WAITING hoặc từ chối mục đang OFFERED và giải phóng ô giữ chỗ.")
  @ApiResponse(responseCode = "204", description = "Đã hủy thành công")
  @ApiResponse(
      responseCode = "404",
      description = "WAITLIST_NOT_FOUND",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description = "WAITLIST_NOT_CANCELLABLE",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<Void> cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID publicId) {
    waitlistService.cancel(userId(jwt), publicId);
    return ResponseEntity.noContent().build();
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
