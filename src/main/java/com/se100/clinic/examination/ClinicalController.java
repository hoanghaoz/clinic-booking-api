package com.se100.clinic.examination;

import com.se100.clinic.examination.ClinicalDtos.CreateOrderRequest;
import com.se100.clinic.examination.ClinicalDtos.OrderDetail;
import com.se100.clinic.examination.ClinicalDtos.PrescriptionResponse;
import com.se100.clinic.examination.ClinicalDtos.SavePrescriptionRequest;
import com.se100.clinic.examination.ClinicalDtos.SaveSummaryRequest;
import com.se100.clinic.examination.ClinicalDtos.SummaryResponse;
import com.se100.clinic.shared.annotation.DoctorOnly;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the doctor in charge does on a visit after the examination (EXAM-04, EXAM-06, EXAM-07):
 * order extra services, read all results, write the result summary and the prescription. Thin: it
 * only resolves the doctor; the rules are in the services.
 */
@RestController
@RequestMapping("/api/v1/medical-visits/{publicId}")
@DoctorOnly
@Tag(
    name = "Chỉ định, kết quả và đơn thuốc",
    description = "Bác sĩ: chỉ định thêm, xem kết quả, phiếu kết quả và tư vấn, đơn thuốc")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class ClinicalController {

  private final ClinicalOrderService orders;
  private final VisitSummaryService summaries;
  private final PrescriptionService prescriptions;
  private final CurrentActor actor;

  @PostMapping("/orders")
  @Operation(
      summary = "Chỉ định thêm hạng mục ngoài gói",
      description =
          "Tạo chỉ định (source ADDITIONAL) và ghi phí vào hóa đơn trong cùng một giao dịch. Hạng mục"
              + " đã có trong lượt khám (từ gói hoặc bấm lặp) trả 409 ORDER_ITEM_DUPLICATED, không"
              + " tính phí lần hai. Lượt khám đã đóng: 409 VISIT_CLOSED.")
  ResponseEntity<ApiResult<OrderDetail>> addOrder(
      Authentication authentication,
      @PathVariable UUID publicId,
      @Valid @RequestBody CreateOrderRequest request) {
    OrderDetail created =
        orders.addOrder(publicId, actor.doctor(authentication).doctorId(), request);
    return ResponseEntity.created(URI.create("/api/v1/medical-visits/" + publicId + "/orders"))
        .body(ApiResult.of(created));
  }

  @GetMapping("/orders")
  @Operation(
      summary = "Các chỉ định của lượt khám kèm kết quả",
      description = "Gồm hạng mục theo gói, dịch vụ và phát sinh; kết quả null nếu chưa nhập.")
  ApiResult<List<OrderDetail>> orders(Authentication authentication, @PathVariable UUID publicId) {
    return ApiResult.of(orders.orders(publicId, actor.doctor(authentication).doctorId()));
  }

  @GetMapping("/summary")
  @Operation(
      summary = "Xem phiếu kết quả và tư vấn",
      description = "`pendingOrders` là mã các hạng mục còn chặn việc lập phiếu.")
  ApiResult<SummaryResponse> summary(Authentication authentication, @PathVariable UUID publicId) {
    return ApiResult.of(summaries.get(publicId, actor.doctor(authentication).doctorId()));
  }

  @PutMapping("/summary")
  @Operation(
      summary = "Lưu nháp phiếu kết quả và tư vấn",
      description = "Thay toàn bộ nội dung nháp. Phiếu đã lập: 409 SUMMARY_ISSUED.")
  ApiResult<SummaryResponse> saveSummary(
      Authentication authentication,
      @PathVariable UUID publicId,
      @Valid @RequestBody SaveSummaryRequest request) {
    return ApiResult.of(summaries.save(publicId, actor.doctor(authentication).doctorId(), request));
  }

  @PostMapping("/summary/issue")
  @Operation(
      summary = "Lập phiếu kết quả và tư vấn, công bố kết quả",
      description =
          "Cần chẩn đoán xác định và kết luận (400 SUMMARY_INCOMPLETE); mọi hạng mục (trừ đã hủy"
              + " hoặc hoãn) phải có kết quả đã xác minh (409 RESULTS_PENDING). Các kết quả đã"
              + " xác minh chuyển sang RELEASED.")
  ApiResult<SummaryResponse> issueSummary(
      Authentication authentication, @PathVariable UUID publicId) {
    return ApiResult.of(summaries.issue(publicId, actor.doctor(authentication).doctorId()));
  }

  @GetMapping("/prescription")
  @Operation(
      summary = "Xem đơn thuốc",
      description = "Kèm `allergies`: tiền sử dị ứng của bệnh nhân để bác sĩ cân nhắc khi kê.")
  ApiResult<PrescriptionResponse> prescription(
      Authentication authentication, @PathVariable UUID publicId) {
    CurrentActor.Doctor doctor = actor.doctor(authentication);
    return ApiResult.of(prescriptions.get(publicId, doctor.doctorId(), doctor.userId()));
  }

  @PutMapping("/prescription")
  @Operation(
      summary = "Lưu đơn thuốc (nháp)",
      description =
          "Thay toàn bộ danh sách thuốc. Rỗng, thiếu liều dùng hoặc số lượng ≤ 0: 400. Đơn đã"
              + " phát hành: 409 PRESCRIPTION_ISSUED.")
  ApiResult<PrescriptionResponse> savePrescription(
      Authentication authentication,
      @PathVariable UUID publicId,
      @Valid @RequestBody SavePrescriptionRequest request) {
    CurrentActor.Doctor doctor = actor.doctor(authentication);
    return ApiResult.of(prescriptions.save(publicId, doctor.doctorId(), doctor.userId(), request));
  }

  @PostMapping("/prescription/issue")
  @Operation(
      summary = "Phát hành đơn thuốc",
      description = "Sau khi phát hành đơn chỉ đọc. Chưa có thuốc: 409 PRESCRIPTION_EMPTY.")
  ApiResult<PrescriptionResponse> issuePrescription(
      Authentication authentication, @PathVariable UUID publicId) {
    CurrentActor.Doctor doctor = actor.doctor(authentication);
    return ApiResult.of(prescriptions.issue(publicId, doctor.doctorId(), doctor.userId()));
  }
}
