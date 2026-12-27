package com.se100.clinic.company;

import com.se100.clinic.appointment.BookingDtos.CorporateAppointment;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.company.enums.CompanyStatus;
import com.se100.clinic.company.enums.ContractMemberStatus;
import com.se100.clinic.company.enums.CorporateContractStatus;
import com.se100.clinic.patient.PatientDtos.PatientCreateRequest;
import com.se100.clinic.patient.enums.PatientClass;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class CompanyDtos {
  private CompanyDtos() {}

  public record Actor(Long userId, UserRole role) {}

  public record CompanyRequest(
      @NotBlank @Size(max = 40) String code,
      @NotBlank @Size(max = 200) String name,
      @NotBlank @Size(max = 30) String taxCode,
      @NotBlank @Size(max = 1000) String address,
      @Size(max = 150) String contactName,
      @Email @Size(max = 254) String contactEmail,
      @Pattern(regexp = "^\\+?[0-9][0-9 .\\-]{6,23}$") String contactPhone,
      @NotNull CompanyStatus status) {}

  public record CompanyResponse(
      UUID publicId,
      String code,
      String name,
      String taxCode,
      String address,
      String contactName,
      String contactEmail,
      String contactPhone,
      CompanyStatus status) {
    static CompanyResponse from(Company c) {
      return new CompanyResponse(
          c.getPublicId(),
          c.getCode(),
          c.getName(),
          c.getTaxCode(),
          c.getAddress(),
          c.getContactName(),
          c.getContactEmail(),
          c.getContactPhone(),
          c.getStatus());
    }
  }

  public record RepresentativeRequest(
      @NotBlank @Size(max = 254) String principal, boolean active) {}

  public record RepresentativeResponse(String principal, boolean active) {}

  @Schema(requiredProperties = {"email"})
  public record HrAccountRequest(
      @NotBlank(message = "Email không được để trống")
          @Email(message = "Email không đúng định dạng")
          @Size(max = 254, message = "Email tối đa 254 ký tự")
          String email) {}

  @Schema(requiredProperties = {"userId", "username", "email", "emailVerified", "active"})
  public record HrAccount(
      Long userId,
      String username,
      String email,
      @Schema(description = "false: chưa đặt mật khẩu hoặc chưa xác minh email")
          boolean emailVerified,
      @Schema(description = "false: đã ngừng liên kết") boolean active) {}

  public record ContractRequest(
      @NotBlank @Size(max = 50) String code,
      @NotNull LocalDate startsOn,
      @NotNull LocalDate endsOn,
      @Min(0) @Max(1000) int bookingPriority,
      @Size(max = 4000) String paymentTerms,
      @Size(max = 4000) String note,
      @NotNull CorporateContractStatus status,
      @Schema(
              description =
                  "`version` của lần đọc gần nhất; khác bản hiện tại thì trả 409"
                      + " CORPORATE_CONTRACT_CHANGED. Bỏ trống = không kiểm tra. Khi tạo mới thì bỏ qua")
          Long version) {}

  public record ContractResponse(
      UUID publicId,
      UUID companyPublicId,
      String code,
      LocalDate startsOn,
      LocalDate endsOn,
      int bookingPriority,
      String paymentTerms,
      String note,
      CorporateContractStatus status,
      Long version) {
    static ContractResponse from(CorporateContract c) {
      return new ContractResponse(
          c.getPublicId(),
          c.getCompany().getPublicId(),
          c.getCode(),
          c.getStartsOn(),
          c.getEndsOn(),
          c.getBookingPriority(),
          c.getPaymentTerms(),
          c.getNote(),
          c.getStatus(),
          c.getVersion());
    }
  }

  public record PackageRequest(
      @NotNull UUID packagePublicId,
      @NotBlank @Size(max = 30) String packageVersion,
      @NotNull @DecimalMin("0.00") @Digits(integer = 13, fraction = 2) BigDecimal agreedPrice,
      @NotNull @DecimalMin("0.00") @Digits(integer = 13, fraction = 2) BigDecimal depositRequired,
      @NotNull @Min(1) @Max(1000000) Integer maxParticipants) {}

  public record PackageResponse(
      Long id,
      UUID packagePublicId,
      String packageVersion,
      BigDecimal agreedPrice,
      BigDecimal depositRequired,
      Integer maxParticipants,
      long enrolled) {}

  public record EmployeeRow(
      @NotBlank @Size(max = 50) String employeeCode,
      @NotNull @Valid PatientCreateRequest patient) {}

  public record ImportRequest(
      @NotEmpty @Size(max = 500) List<@NotNull @Valid EmployeeRow> employees) {}

  public record ImportResponse(
      int created,
      int unchanged,
      @Schema(description = "Số hồ sơ được cập nhật số điện thoại, email hoặc địa chỉ") int updated,
      @Schema(
              description =
                  "Mã nhân viên có thông tin khác nhưng được giữ nguyên vì người đó có tài khoản"
                      + " riêng")
          List<String> keptOwnAccount,
      List<MemberResponse> members) {}

  public record MemberResponse(
      Long id,
      String employeeCode,
      UUID patientPublicId,
      String fullName,
      PatientClass patientClass,
      ContractMemberStatus status,
      @Schema(
              description =
                  "Lịch khám của suất ghi danh này; null khi chưa xếp hoặc lịch đã hủy/hết hạn")
          CorporateAppointment appointment) {}

  public record ScheduleRequest(
      @NotNull UUID schedulePublicId,
      @NotNull @Positive Long clinicId,
      @NotNull @Positive Long doctorId,
      @NotNull Instant startAt) {}

  public record ScheduleRow(
      @NotNull @Positive Long memberId, @NotNull @Valid ScheduleRequest booking) {}

  public record BatchScheduleRequest(
      @NotEmpty @Size(max = 100) List<@NotNull @Valid ScheduleRow> employees) {}

  public record ScheduleResult(
      Long memberId,
      com.se100.clinic.appointment.BookingDtos.Ticket ticket,
      String errorCode,
      String message) {}

  /** Internal, server-issued terms. Never bind these values from an HTTP request. */
  public record BookingTerms(
      Long memberId,
      Long patientId,
      Long packageVersionId,
      BigDecimal agreedPrice,
      BigDecimal depositRequired,
      int priority,
      LocalDate startsOn,
      LocalDate endsOn) {}

  public record QuoteResponse(
      BigDecimal price,
      BigDecimal depositRequired,
      int priority,
      LocalDate startsOn,
      LocalDate endsOn,
      UUID packagePublicId,
      String packageVersion,
      int durationMinutes) {}
}
