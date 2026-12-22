package com.se100.clinic.examination;

import com.se100.clinic.examination.FeedbackDtos.FeedbackItem;
import com.se100.clinic.examination.FeedbackDtos.FeedbackSummary;
import com.se100.clinic.shared.PageParams;
import com.se100.clinic.shared.annotation.AdminOnly;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The admin reads the patients' feedback (EXT-13). */
@RestController
@RequestMapping("/api/v1/visit-feedbacks")
@AdminOnly
@Tag(name = "Đánh giá lượt khám", description = "Quản trị: xem đánh giá bác sĩ và dịch vụ")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class VisitFeedbackAdminController {

  private final VisitFeedbackService feedbacks;

  @GetMapping
  @Operation(
      summary = "Danh sách đánh giá",
      description =
          "Lọc theo bác sĩ và cơ sở (đều tùy chọn). Mặc định mới nhất trước; sắp xếp được theo"
              + " createdAt, doctorRating, serviceRating.")
  ApiResult<List<FeedbackItem>> list(
      @Parameter(description = "Id bác sĩ") @RequestParam(required = false) Long doctorId,
      @Parameter(description = "Id cơ sở") @RequestParam(required = false) Long clinicId,
      @ParameterObject PageParams pageParams) {
    var pageable =
        pageParams.toPageable(
            Set.of("createdAt", "doctorRating", "serviceRating"),
            Sort.by(Sort.Order.desc("createdAt")));
    return ApiResult.of(feedbacks.list(doctorId, clinicId, pageable));
  }

  @GetMapping("/summary")
  @Operation(
      summary = "Số lượng và điểm trung bình",
      description = "Cùng bộ lọc với danh sách. Điểm trung bình là null khi chưa có đánh giá nào.")
  ApiResult<FeedbackSummary> summary(
      @Parameter(description = "Id bác sĩ") @RequestParam(required = false) Long doctorId,
      @Parameter(description = "Id cơ sở") @RequestParam(required = false) Long clinicId) {
    return ApiResult.of(feedbacks.summary(doctorId, clinicId));
  }
}
