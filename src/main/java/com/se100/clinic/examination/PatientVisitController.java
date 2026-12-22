package com.se100.clinic.examination;

import com.se100.clinic.examination.FeedbackDtos.CreateFeedbackRequest;
import com.se100.clinic.examination.FeedbackDtos.Feedback;
import com.se100.clinic.examination.PatientVisitDtos.MyVisit;
import com.se100.clinic.examination.PatientVisitDtos.MyVisitDetail;
import com.se100.clinic.shared.PageParams;
import com.se100.clinic.shared.annotation.PatientOnly;
import com.se100.clinic.shared.api.ApiDocs;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/medical-visits/me")
@PatientOnly
@Tag(name = "Kết quả khám của tôi", description = "Bệnh nhân xem lại các lượt khám của mình")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class PatientVisitController {

  private final PatientVisitService visits;
  private final VisitFeedbackService feedbacks;
  private final CurrentActor actor;

  @GetMapping
  @Operation(
      summary = "Các lượt khám của tôi",
      description = "Mặc định mới nhất trước. Sắp xếp được theo receivedAt. Không gồm lượt đã hủy.")
  ApiResult<List<MyVisit>> list(
      Authentication authentication, @ParameterObject PageParams pageParams) {
    var pageable =
        pageParams.toPageable(Set.of("receivedAt"), Sort.by(Sort.Order.desc("receivedAt")));
    return ApiResult.of(visits.list(actor.userId(authentication), pageable));
  }

  @GetMapping("/{publicId}")
  @Operation(
      summary = "Kết quả, phiếu tổng kết và đơn thuốc của một lượt khám",
      description =
          "Chỉ trả kết quả đã công bố, phiếu đã lập và đơn đã phát hành; phần chưa có trả null.")
  @ApiResponse(
      responseCode = "404",
      description = "VISIT_NOT_FOUND — không có, hoặc không phải của bạn",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<MyVisitDetail>> detail(
      Authentication authentication, @PathVariable UUID publicId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(visits.detail(actor.userId(authentication), publicId)));
  }

  @PostMapping("/{publicId}/feedback")
  @Operation(
      summary = "Đánh giá bác sĩ và dịch vụ sau khi khám xong",
      description =
          "Chấm 1–5 điểm cho bác sĩ và cho dịch vụ, kèm nhận xét tùy chọn (tối đa 1000 ký tự)."
              + " Chỉ một lần cho mỗi lượt khám và không sửa được.")
  @ApiResponse(
      responseCode = "404",
      description = "VISIT_NOT_FOUND — không có, hoặc không phải của bạn",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  @ApiResponse(
      responseCode = "409",
      description =
          "VISIT_NOT_COMPLETED — lượt khám chưa hoàn tất; FEEDBACK_EXISTS — đã đánh giá rồi",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<ApiResult<Feedback>> feedback(
      Authentication authentication,
      @PathVariable UUID publicId,
      @Valid @RequestBody CreateFeedbackRequest request) {
    Feedback created = feedbacks.create(actor.userId(authentication), publicId, request);
    return ResponseEntity.created(URI.create("/api/v1/medical-visits/me/" + publicId))
        .body(ApiResult.of(created));
  }
}
