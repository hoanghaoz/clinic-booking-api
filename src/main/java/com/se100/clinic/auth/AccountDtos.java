package com.se100.clinic.auth;

import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

/** <b>PUBLIC</b> — what an admin sends and sees about accounts. */
public final class AccountDtos {

  private AccountDtos() {}

  @Schema(
      requiredProperties = {
        "publicId",
        "userId",
        "username",
        "email",
        "role",
        "status",
        "emailVerified",
        "createdAt"
      })
  public record AccountView(
      UUID publicId,
      @Schema(description = "Id nội bộ, dùng khi gắn hồ sơ bác sĩ hoặc nhân viên") Long userId,
      String username,
      String email,
      UserRole role,
      UserStatus status,
      @Schema(
              description =
                  "false: chưa đặt mật khẩu hoặc chưa xác minh email, chưa đăng nhập được")
          boolean emailVerified,
      Instant createdAt) {

    static AccountView from(User user) {
      return new AccountView(
          user.getPublicId(),
          user.getId(),
          user.getUsername(),
          user.getEmail(),
          user.getRole(),
          user.getStatus(),
          user.getEmailVerifiedAt() != null,
          user.getCreatedAt());
    }
  }

  public record CreateAccountRequest(
      @NotBlank(message = "Email không được để trống")
          @Email(message = "Email không đúng định dạng")
          @Size(max = 254, message = "Email tối đa 254 ký tự")
          String email,
      @Schema(description = "Bỏ trống thì lấy email làm tên đăng nhập")
          @Size(min = 3, max = 100, message = "Tên đăng nhập phải từ 3 đến 100 ký tự")
          String username,
      @NotNull(message = "Hãy chọn vai trò")
          @Schema(description = "ADMIN, DOCTOR hoặc MEDICAL_STAFF")
          UserRole role) {}

  public record ChangeStatusRequest(@NotNull(message = "Hãy chọn trạng thái") UserStatus status) {}

  public record ChangeRoleRequest(
      @NotNull(message = "Hãy chọn vai trò")
          @Schema(description = "ADMIN, DOCTOR hoặc MEDICAL_STAFF")
          UserRole role) {}
}
