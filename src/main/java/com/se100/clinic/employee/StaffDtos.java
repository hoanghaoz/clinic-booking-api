package com.se100.clinic.employee;

import com.se100.clinic.auth.AuthDtos.AccountSummary;
import com.se100.clinic.employee.enums.EmployeeStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** <b>PUBLIC</b> — what an admin sends and sees about medical staff. */
public final class StaffDtos {

  private StaffDtos() {}

  @Schema(requiredProperties = {"publicId", "name", "status", "account", "clinics"})
  public record StaffView(
      UUID publicId,
      String name,
      EmployeeStatus status,
      AccountSummary account,
      @Schema(description = "Cơ sở được phân công") List<StaffClinic> clinics) {}

  @Schema(requiredProperties = {"publicId", "name"})
  public record StaffClinic(UUID publicId, String name) {}

  public record CreateStaffRequest(
      @NotNull(message = "Hãy chọn tài khoản")
          @Schema(description = "userId của một tài khoản MEDICAL_STAFF chưa có hồ sơ")
          Long userId,
      @NotBlank(message = "Họ tên không được để trống")
          @Size(max = 150, message = "Họ tên tối đa 150 ký tự")
          String name,
      @NotNull(message = "Hãy gửi danh sách cơ sở, có thể rỗng")
          Set<@NotNull(message = "Mã cơ sở không được để trống") UUID> clinicPublicIds) {}

  public record UpdateStaffRequest(
      @NotBlank(message = "Họ tên không được để trống")
          @Size(max = 150, message = "Họ tên tối đa 150 ký tự")
          String name,
      @NotNull(message = "Hãy chọn trạng thái") EmployeeStatus status,
      @NotNull(message = "Hãy gửi danh sách cơ sở, có thể rỗng")
          @Schema(description = "Thay toàn bộ danh sách cơ sở đang có")
          Set<@NotNull(message = "Mã cơ sở không được để trống") UUID> clinicPublicIds) {}
}
