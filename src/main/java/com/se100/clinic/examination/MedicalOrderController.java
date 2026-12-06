package com.se100.clinic.examination;

import com.se100.clinic.examination.ClinicalDtos.EnterResultRequest;
import com.se100.clinic.examination.ClinicalDtos.OrderDetail;
import com.se100.clinic.examination.ClinicalOrderService.ResultAuthor;
import com.se100.clinic.shared.annotation.DoctorOnly;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The result of one order (EXAM-05): entered by function room staff or a doctor, verified by one.
 */
@RestController
@RequestMapping("/api/v1/medical-orders/{orderPublicId}/result")
@Tag(name = "Chỉ định, kết quả và đơn thuốc")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class MedicalOrderController {

  private final ClinicalOrderService orders;
  private final CurrentActor actor;

  @PutMapping
  @PreAuthorize("hasAnyRole('DOCTOR', 'MEDICAL_STAFF')")
  @Operation(
      summary = "Nhập hoặc sửa kết quả của một hạng mục",
      description =
          "Nhân viên phòng chức năng (thuộc cơ sở thực hiện hạng mục) hoặc bác sĩ phụ trách. Kết quả"
              + " mới ở trạng thái DRAFT. Rỗng: 400 RESULT_EMPTY; tệp sai loại hoặc địa chỉ:"
              + " 400 INVALID_RESULT_FILE. Kết quả đã công bố: nhân viên bị 409 RESULT_RELEASED,"
              + " bác sĩ phụ trách đính chính và bản cũ được giữ trong `corrections`.")
  ApiResult<OrderDetail> save(
      Authentication authentication,
      @PathVariable UUID orderPublicId,
      @Valid @RequestBody EnterResultRequest request) {
    ResultAuthor author =
        CurrentActor.isDoctor(authentication)
            ? ResultAuthor.doctor(actor.doctor(authentication).doctorId())
            : ResultAuthor.staff(actor.staffId(authentication));
    return ApiResult.of(orders.saveResult(orderPublicId, author, request));
  }

  @PostMapping("/verify")
  @DoctorOnly
  @Operation(
      summary = "Bác sĩ phụ trách xác minh kết quả",
      description = "DRAFT → VERIFIED. Chưa có kết quả: 409 RESULT_MISSING. Gọi lại không đổi.")
  ApiResult<OrderDetail> verify(Authentication authentication, @PathVariable UUID orderPublicId) {
    return ApiResult.of(
        orders.verifyResult(orderPublicId, actor.doctor(authentication).doctorId()));
  }
}
