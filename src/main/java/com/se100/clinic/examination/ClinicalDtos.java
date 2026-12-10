package com.se100.clinic.examination;

import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.examination.enums.MedicalOrderSource;
import com.se100.clinic.examination.enums.MedicalOrderStatus;
import com.se100.clinic.examination.enums.MedicalResultStatus;
import com.se100.clinic.patient.MedicalHistoryDtos.MedicalHistoryResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * DTOs of the orders, results, summary and prescription of a visit (EXAM-04..07). Every record is
 * an immutable JSON shape.
 */
public final class ClinicalDtos {

  private ClinicalDtos() {}

  // ---- orders (EXAM-04) ----------------------------------------------------------------------

  public record CreateOrderRequest(
      @Schema(description = "publicId của hạng mục y tế trong danh mục")
          @NotNull(message = "Hạng mục không được để trống")
          UUID itemPublicId) {}

  // ---- results (EXAM-05) ---------------------------------------------------------------------

  /** One measured value of a result, for example "Hồng cầu 4.5 T/L (3.8–5.5)". */
  public record ResultValue(
      @NotBlank(message = "Tên chỉ số không được để trống")
          @Size(max = 100, message = "Tên chỉ số tối đa 100 ký tự")
          String name,
      @NotBlank(message = "Giá trị chỉ số không được để trống")
          @Size(max = 200, message = "Giá trị chỉ số tối đa 200 ký tự")
          String value,
      @Size(max = 30, message = "Đơn vị tối đa 30 ký tự") String unit,
      @Size(max = 100, message = "Khoảng tham chiếu tối đa 100 ký tự") String referenceRange) {}

  /** A file attached to a result (image, report). Only its name and address are kept. */
  public record ResultFile(
      @NotBlank(message = "Tên tệp không được để trống")
          @Size(max = 200, message = "Tên tệp tối đa 200 ký tự")
          String name,
      @NotBlank(message = "Địa chỉ tệp không được để trống")
          @Size(max = 1000, message = "Địa chỉ tệp tối đa 1000 ký tự")
          String url) {}

  /** Replaces the whole result of an order; at least one of the four parts must be filled. */
  public record EnterResultRequest(
      @Size(max = 5000, message = "Mô tả kết quả tối đa 5000 ký tự") String resultText,
      @Size(max = 5000, message = "Kết luận tối đa 5000 ký tự") String resultConclusion,
      @Size(max = 100, message = "Tối đa 100 chỉ số") List<@Valid @NotNull ResultValue> values,
      @Size(max = 20, message = "Tối đa 20 tệp") List<@Valid @NotNull ResultFile> files) {}

  /** What a result looked like before the doctor in charge corrected it after release. */
  public record ResultCorrection(
      Instant correctedAt,
      Long correctedByDoctorId,
      String previousText,
      String previousConclusion,
      List<ResultValue> previousValues,
      List<ResultFile> previousFiles) {}

  public record OrderResult(
      MedicalResultStatus status,
      String text,
      String conclusion,
      List<ResultValue> values,
      List<ResultFile> files,
      Instant performedAt,
      Instant verifiedAt,
      Instant releasedAt,
      List<ResultCorrection> corrections) {}

  /** An order of the visit with its result (null until someone enters one). */
  @Schema(
      requiredProperties = {
        "publicId",
        "code",
        "itemName",
        "source",
        "status",
        "unitPrice",
        "orderedAt"
      })
  public record OrderDetail(
      UUID publicId,
      String code,
      String itemName,
      MedicalOrderSource source,
      MedicalOrderStatus status,
      BigDecimal unitPrice,
      Instant orderedAt,
      OrderResult result,
      String deferredReason) {}

  // ---- summary (EXAM-06) ---------------------------------------------------------------------

  /** The doctor's final diagnosis and advice: the "Phiếu Kết Quả & Tư Vấn". */
  public record SaveSummaryRequest(
      @Size(max = 5000, message = "Chẩn đoán xác định tối đa 5000 ký tự") String finalDiagnosis,
      @Size(max = 5000, message = "Kết luận và tư vấn tối đa 5000 ký tự") String conclusion,
      @Schema(description = "Ngày hẹn tái khám (nếu có)") Instant followupRecommendedAt) {}

  @Schema(requiredProperties = {"status", "pendingOrders"})
  public record SummaryResponse(
      String finalDiagnosis,
      String conclusion,
      Instant followupRecommendedAt,
      MedicalDocumentStatus status,
      Instant issuedAt,
      @Schema(description = "Mã các hạng mục chưa có kết quả đã duyệt, đang chặn việc lập phiếu")
          List<String> pendingOrders) {}

  // ---- prescription (EXAM-07) ----------------------------------------------------------------

  public record PrescriptionItem(
      @NotBlank(message = "Tên thuốc không được để trống")
          @Size(max = 200, message = "Tên thuốc tối đa 200 ký tự")
          String drugName,
      @Schema(description = "Liều dùng mỗi lần, ví dụ \"1 viên\"")
          @NotBlank(message = "Liều dùng không được để trống")
          @Size(max = 100, message = "Liều dùng tối đa 100 ký tự")
          String dosage,
      @NotNull(message = "Số lần mỗi ngày không được để trống")
          @Min(value = 1, message = "Số lần mỗi ngày phải từ 1")
          @Max(value = 24, message = "Số lần mỗi ngày tối đa 24")
          Integer timesPerDay,
      @NotNull(message = "Số ngày không được để trống")
          @Min(value = 1, message = "Số ngày phải từ 1")
          @Max(value = 365, message = "Số ngày tối đa 365")
          Integer days,
      @NotNull(message = "Số lượng không được để trống")
          @Positive(message = "Số lượng phải lớn hơn 0")
          @Max(value = 10000, message = "Số lượng tối đa 10000")
          Integer quantity,
      @Size(max = 30, message = "Đơn vị tối đa 30 ký tự") String unit,
      @Schema(description = "Lời dặn, ví dụ \"uống sau ăn\"")
          @Size(max = 500, message = "Lời dặn tối đa 500 ký tự")
          String instruction) {}

  /** Replaces the whole list of drugs of the visit's prescription. */
  public record SavePrescriptionRequest(
      @NotEmpty(message = "Đơn thuốc phải có ít nhất một thuốc")
          @Size(max = 50, message = "Đơn thuốc tối đa 50 thuốc")
          List<@Valid @NotNull PrescriptionItem> items) {}

  @Schema(requiredProperties = {"items", "status", "allergies"})
  public record PrescriptionResponse(
      List<PrescriptionItem> items,
      MedicalDocumentStatus status,
      Instant prescribedAt,
      @Schema(description = "Tiền sử dị ứng của bệnh nhân, để bác sĩ cân nhắc khi kê đơn")
          List<MedicalHistoryResponse> allergies) {}
}
