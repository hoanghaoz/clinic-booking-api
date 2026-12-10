package com.se100.clinic.appointment;

import com.se100.clinic.appointment.enums.WaitlistStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class WaitlistDtos {
  private WaitlistDtos() {}

  public record CreateWaitlistRequest(
      @NotNull UUID schedulePublicId,
      @NotNull @Positive Long clinicId,
      @NotNull @Positive Long doctorId,
      @Schema(description = "Giờ bắt đầu mong muốn (UTC). Bỏ trống cả start/end để chờ cả ca")
          Instant requestedStartAt,
      @Schema(
              description =
                  "Giờ kết thúc mong muốn (UTC). Nếu chỉ gửi requestedStartAt thì tự tính theo thời lượng gói/dịch vụ")
          Instant requestedEndAt,
      UUID packagePublicId,
      @Size(max = 30) String packageVersion,
      UUID servicePublicId) {}

  @Schema(
      requiredProperties = {
        "publicId",
        "schedulePublicId",
        "clinicId",
        "clinicName",
        "doctorId",
        "doctorName",
        "specialtyId",
        "specialtyName",
        "shiftCode",
        "workDate",
        "requestedStartAt",
        "requestedEndAt",
        "durationMinutes",
        "priority",
        "status",
        "createdAt"
      })
  public record WaitlistItem(
      UUID publicId,
      UUID schedulePublicId,
      Long clinicId,
      String clinicName,
      Long doctorId,
      String doctorName,
      Long specialtyId,
      String specialtyName,
      String shiftCode,
      LocalDate workDate,
      Instant requestedStartAt,
      Instant requestedEndAt,
      int durationMinutes,
      UUID packagePublicId,
      String packageName,
      String packageVersion,
      UUID servicePublicId,
      String serviceName,
      int priority,
      WaitlistStatus status,
      @Schema(
              description =
                  "Vị trí chờ hiện tại trong ca (1 là đứng đầu); null khi không còn WAITING")
          Integer queuePosition,
      UUID offeredAppointmentPublicId,
      String offeredAppointmentCode,
      Instant offeredStartAt,
      Instant offeredEndAt,
      BigDecimal offeredDepositRequired,
      Instant offerExpiresAt,
      Instant notifiedAt,
      Instant createdAt) {}
}
