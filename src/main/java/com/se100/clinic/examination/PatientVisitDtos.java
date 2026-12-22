package com.se100.clinic.examination;

import com.se100.clinic.examination.ClinicalDtos.PrescriptionItem;
import com.se100.clinic.examination.ClinicalDtos.ResultFile;
import com.se100.clinic.examination.ClinicalDtos.ResultValue;
import com.se100.clinic.examination.ExaminationDtos.Followup;
import com.se100.clinic.examination.FeedbackDtos.Feedback;
import com.se100.clinic.examination.enums.MedicalOrderStatus;
import com.se100.clinic.examination.enums.MedicalVisitStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What a patient reads about their own visits. Kept apart from the doctor's shapes, so that a field
 * added for the doctor (internal notes, drafts, corrections) never reaches the patient by itself.
 */
public final class PatientVisitDtos {

  private PatientVisitDtos() {}

  @Schema(
      requiredProperties = {
        "publicId",
        "code",
        "status",
        "receivedAt",
        "doctorName",
        "clinicName",
        "summaryIssued"
      })
  public record MyVisit(
      UUID publicId,
      String code,
      MedicalVisitStatus status,
      Instant receivedAt,
      String doctorName,
      String clinicName,
      String packageName,
      String serviceName,
      @Schema(description = "Đã có phiếu tổng kết") boolean summaryIssued) {}

  public record MyResult(
      String text,
      String conclusion,
      List<ResultValue> values,
      List<ResultFile> files,
      Instant releasedAt) {}

  @Schema(requiredProperties = {"publicId", "itemName", "status"})
  public record MyOrder(
      UUID publicId,
      String itemName,
      MedicalOrderStatus status,
      @Schema(description = "null khi kết quả chưa được công bố") MyResult result) {}

  public record MySummary(
      String finalDiagnosis, String conclusion, Instant followupRecommendedAt, Instant issuedAt) {}

  public record MyPrescription(List<PrescriptionItem> items, Instant prescribedAt) {}

  @Schema(requiredProperties = {"visit", "orders"})
  public record MyVisitDetail(
      MyVisit visit,
      List<MyOrder> orders,
      @Schema(description = "null khi bác sĩ chưa lập phiếu") MySummary summary,
      @Schema(description = "null khi bác sĩ chưa phát hành đơn") MyPrescription prescription,
      @Schema(description = "Lịch tái khám bác sĩ đã hẹn; null khi chưa có") Followup followup,
      @Schema(description = "Đánh giá của bệnh nhân; null khi chưa đánh giá") Feedback feedback) {}
}
