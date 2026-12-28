package com.se100.clinic.doctor;

import com.se100.clinic.employee.enums.EmployeeStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/** DTOs of the Doctor API ({@code /api/v1/doctors}). Same conventions as {@link SpecialtyDtos}. */
public final class DoctorDtos {

  private DoctorDtos() {}

  private static final int PROFILE_TEXT_MAX = 2000;

  public record CreateDoctorRequest(
      @Schema(description = "id tài khoản (module auth) đã được Admin cấp cho bác sĩ")
          @NotNull(message = "Tài khoản của bác sĩ không được để trống")
          Long userId,
      @NotBlank(message = "Mã bác sĩ không được để trống") @Size(max = 50) String code,
      @NotBlank(message = "Họ tên bác sĩ không được để trống") @Size(max = 150) String name,
      @NotBlank(message = "Học vị không được để trống") @Size(max = 100) String degree,
      @NotEmpty(message = "Bác sĩ phải có ít nhất một chuyên khoa")
          List<@NotNull(message = "id chuyên khoa không được để trống") Long> specialtyIds,
      @Schema(description = "Kinh nghiệm làm việc, có thể bỏ trống")
          @Size(max = PROFILE_TEXT_MAX, message = "Kinh nghiệm tối đa 2000 ký tự")
          String experience,
      @Schema(description = "Giới thiệu bác sĩ, có thể bỏ trống")
          @Size(max = PROFILE_TEXT_MAX, message = "Giới thiệu tối đa 2000 ký tự")
          String bio) {}

  /**
   * Replaces name, degree, profile texts and the WHOLE specialty list. Code and account cannot be
   * changed.
   */
  public record UpdateDoctorRequest(
      @NotBlank(message = "Họ tên bác sĩ không được để trống") @Size(max = 150) String name,
      @NotBlank(message = "Học vị không được để trống") @Size(max = 100) String degree,
      @NotEmpty(message = "Bác sĩ phải có ít nhất một chuyên khoa")
          List<@NotNull(message = "id chuyên khoa không được để trống") Long> specialtyIds,
      @Schema(description = "Kinh nghiệm làm việc; bỏ trống = xoá")
          @Size(max = PROFILE_TEXT_MAX, message = "Kinh nghiệm tối đa 2000 ký tự")
          String experience,
      @Schema(description = "Giới thiệu bác sĩ; bỏ trống = xoá")
          @Size(max = PROFILE_TEXT_MAX, message = "Giới thiệu tối đa 2000 ký tự")
          String bio) {}

  public record UpdateDoctorStatusRequest(
      @NotNull(message = "Trạng thái không được để trống") EmployeeStatus status) {}

  /** Short specialty info embedded in a doctor. */
  @Schema(requiredProperties = {"id", "code", "name", "active"})
  public record DoctorSpecialtyResponse(Long id, String code, String name, boolean active) {

    static DoctorSpecialtyResponse from(Specialty specialty) {
      return new DoctorSpecialtyResponse(
          specialty.getId(), specialty.getCode(), specialty.getName(), specialty.isActive());
    }
  }

  @Schema(
      requiredProperties = {
        "id",
        "userId",
        "code",
        "name",
        "degree",
        "status",
        "specialties",
        "createdAt",
        "updatedAt"
      })
  public record DoctorResponse(
      Long id,
      Long userId,
      String code,
      String name,
      String degree,
      @Schema(description = "Kinh nghiệm làm việc, null nếu chưa nhập") String experience,
      @Schema(description = "Giới thiệu, null nếu chưa nhập") String bio,
      @Schema(description = "URL ảnh đại diện, null nếu chưa tải lên") String photoUrl,
      EmployeeStatus status,
      @Schema(description = "Chuyên khoa của bác sĩ, sắp xếp theo tên")
          List<DoctorSpecialtyResponse> specialties,
      Instant createdAt,
      Instant updatedAt) {

    static DoctorResponse from(Doctor doctor, String photoUrl) {
      return new DoctorResponse(
          doctor.getId(),
          doctor.getUserId(),
          doctor.getCode(),
          doctor.getName(),
          doctor.getDegree(),
          doctor.getExperience(),
          doctor.getBio(),
          photoUrl,
          doctor.getStatus(),
          doctor.getSpecialities().stream()
              .map(link -> DoctorSpecialtyResponse.from(link.getSpecialty()))
              .sorted(Comparator.comparing(DoctorSpecialtyResponse::name))
              .toList(),
          doctor.getCreatedAt(),
          doctor.getUpdatedAt());
    }
  }
}
