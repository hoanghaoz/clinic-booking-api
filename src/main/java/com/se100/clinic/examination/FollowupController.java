package com.se100.clinic.examination;

import com.se100.clinic.examination.ExaminationDtos.Followup;
import com.se100.clinic.examination.ExaminationDtos.FollowupRequest;
import com.se100.clinic.examination.ExaminationDtos.FollowupWindow;
import com.se100.clinic.shared.annotation.DoctorOnly;
import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The doctor books the follow-up of a visit (EXAM-08). */
@RestController
@RequestMapping("/api/v1/medical-visits/{visitPublicId}/followup")
@DoctorOnly
@Tag(name = "Tái khám", description = "Bác sĩ hẹn lịch tái khám cho lượt khám của mình")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class FollowupController {

  private final FollowupService followups;
  private final CurrentActor actor;

  @GetMapping("/availability")
  @Operation(
      summary = "Khung giờ trống của bác sĩ trong một ngày",
      description =
          "Cùng bác sĩ và cơ sở với lượt khám, thời lượng như lượt khám gốc. Ngày không có ca"
              + " làm việc thì trả danh sách rỗng.")
  @ApiResponse(
      responseCode = "403",
      description = "VISIT_NOT_ASSIGNED — lượt khám của bác sĩ khác",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ApiResult<List<FollowupWindow>> availability(
      Authentication authentication,
      @PathVariable UUID visitPublicId,
      @Parameter(description = "Ngày tái khám (yyyy-MM-dd)", required = true)
          @RequestParam
          @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          LocalDate date) {
    return ApiResult.of(
        followups.availability(visitPublicId, actor.doctor(authentication).doctorId(), date));
  }

  @GetMapping
  @Operation(
      summary = "Lịch tái khám đã hẹn của lượt khám",
      description = "`data` là null khi chưa hẹn.")
  ApiResult<Followup> get(Authentication authentication, @PathVariable UUID visitPublicId) {
    return ApiResult.of(
        followups.get(visitPublicId, actor.doctor(authentication).doctorId()).orElse(null));
  }

  @PostMapping
  @Operation(
      summary = "Hẹn tái khám",
      description =
          "Đặt qua luồng đặt lịch thường: cùng bác sĩ, cơ sở và gói/dịch vụ của lượt khám gốc,"
              + " không đặt cọc, tối đa 90 ngày. Bệnh nhân nhận phiếu hẹn và thông báo. Gọi lại"
              + " khi đã có lịch tái khám thì trả 200 với lịch đó, không tạo thêm.")
  @ApiResponse(
      responseCode = "400",
      description =
          "FOLLOWUP_TOO_FAR — quá 90 ngày; BOOKING_START_IN_PAST — giờ đã qua; VALIDATION_ERROR",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "403",
      description = "VISIT_NOT_ASSIGNED — lượt khám của bác sĩ khác",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description =
          "FOLLOWUP_SLOT_UNAVAILABLE — không có ca hoặc khung giờ đã hết chỗ;"
              + " cùng các mã đặt lịch như APPOINTMENT_OVERLAP",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<Followup>> create(
      Authentication authentication,
      @PathVariable UUID visitPublicId,
      @Valid @RequestBody FollowupRequest request) {
    var result = followups.create(visitPublicId, actor.doctor(authentication).doctorId(), request);
    if (!result.created()) {
      return ResponseEntity.ok(ApiResult.of(result.followup()));
    }
    return ResponseEntity.created(
            URI.create("/api/v1/medical-visits/" + visitPublicId + "/followup"))
        .body(ApiResult.of(result.followup()));
  }
}
