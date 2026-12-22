package com.se100.clinic.examination;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** DTOs of the patient's feedback on a visit and of the admin's view of them (EXT-13). */
public final class FeedbackDtos {

  private FeedbackDtos() {}

  public record CreateFeedbackRequest(
      @NotNull(message = "Điểm bác sĩ không được để trống")
          @Min(value = 1, message = "Điểm bác sĩ từ 1 đến 5")
          @Max(value = 5, message = "Điểm bác sĩ từ 1 đến 5")
          Integer doctorRating,
      @NotNull(message = "Điểm dịch vụ không được để trống")
          @Min(value = 1, message = "Điểm dịch vụ từ 1 đến 5")
          @Max(value = 5, message = "Điểm dịch vụ từ 1 đến 5")
          Integer serviceRating,
      @Size(max = 1000, message = "Nhận xét tối đa 1000 ký tự") String comment) {}

  @Schema(requiredProperties = {"doctorRating", "serviceRating", "createdAt"})
  public record Feedback(int doctorRating, int serviceRating, String comment, Instant createdAt) {}

  @Schema(
      requiredProperties = {
        "publicId",
        "visitCode",
        "patientName",
        "doctorId",
        "doctorName",
        "clinicId",
        "clinicName",
        "doctorRating",
        "serviceRating",
        "createdAt"
      })
  public record FeedbackItem(
      UUID publicId,
      String visitCode,
      String patientName,
      Long doctorId,
      String doctorName,
      Long clinicId,
      String clinicName,
      int doctorRating,
      int serviceRating,
      String comment,
      Instant createdAt) {}

  @Schema(requiredProperties = {"count"})
  public record FeedbackSummary(
      long count,
      @Schema(description = "null khi chưa có đánh giá nào") Double averageDoctorRating,
      @Schema(description = "null khi chưa có đánh giá nào") Double averageServiceRating) {}
}
