package com.se100.clinic.auth;

import com.se100.clinic.auth.AccountDtos.AccountView;
import com.se100.clinic.auth.AccountDtos.ChangeRoleRequest;
import com.se100.clinic.auth.AccountDtos.ChangeStatusRequest;
import com.se100.clinic.auth.AccountDtos.CreateAccountRequest;
import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.auth.enums.UserStatus;
import com.se100.clinic.shared.PageParams;
import com.se100.clinic.shared.annotation.AdminOnly;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
@AdminOnly
@Tag(name = "Quản lý tài khoản", description = "Quản trị viên quản lý tài khoản và vai trò")
@SecurityRequirement(name = "bearerAuth")
@ConditionalOnProperty(name = "app.security.jwt.enabled", havingValue = "true")
class AccountController {
  private static final Set<String> SORTABLE_FIELDS = Set.of("createdAt", "username", "email");
  private static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "createdAt");

  private final AccountService accounts;

  AccountController(AccountService accounts) {
    this.accounts = accounts;
  }

  @GetMapping
  @Operation(summary = "Danh sách tài khoản (phân trang)")
  ResponseEntity<ApiResult<List<AccountView>>> list(
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) UserRole role,
      @RequestParam(required = false) UserStatus status,
      @ParameterObject PageParams page) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            ApiResult.of(
                accounts.list(
                    keyword, role, status, page.toPageable(SORTABLE_FIELDS, DEFAULT_SORT))));
  }

  @GetMapping("/{publicId}")
  @Operation(summary = "Chi tiết tài khoản")
  ResponseEntity<ApiResult<AccountView>> view(@PathVariable UUID publicId) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(accounts.view(publicId)));
  }

  @PostMapping
  @Operation(
      summary = "Tạo tài khoản cho quản trị viên, bác sĩ hoặc nhân viên y tế",
      description =
          "Người được tạo nhận mã qua email và đặt mật khẩu bằng luồng đặt lại mật khẩu. Mã hết hạn"
              + " thì dùng Quên mật khẩu.")
  ResponseEntity<ApiResult<AccountView>> create(@Valid @RequestBody CreateAccountRequest request) {
    AccountView created = accounts.create(request);
    return ResponseEntity.created(URI.create("/api/v1/accounts/" + created.publicId()))
        .body(ApiResult.of(created));
  }

  @PutMapping("/{publicId}/status")
  @Operation(summary = "Khóa hoặc mở khóa tài khoản")
  ResponseEntity<ApiResult<AccountView>> status(
      @PathVariable UUID publicId,
      @Valid @RequestBody ChangeStatusRequest request,
      @AuthenticationPrincipal Jwt jwt) {
    return ResponseEntity.ok(
        ApiResult.of(accounts.changeStatus(publicId, request.status(), jwt.getSubject())));
  }

  @PutMapping("/{publicId}/role")
  @Operation(summary = "Đổi vai trò giữa ADMIN, DOCTOR và MEDICAL_STAFF")
  ResponseEntity<ApiResult<AccountView>> role(
      @PathVariable UUID publicId,
      @Valid @RequestBody ChangeRoleRequest request,
      @AuthenticationPrincipal Jwt jwt) {
    return ResponseEntity.ok(
        ApiResult.of(accounts.changeRole(publicId, request.role(), jwt.getSubject())));
  }
}
