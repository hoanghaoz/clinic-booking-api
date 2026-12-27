package com.se100.clinic.company;

import com.se100.clinic.auth.AuthDtos.ProvisionedAccount;
import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.company.CompanyDtos.HrAccount;
import com.se100.clinic.company.CompanyDtos.HrAccountRequest;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/companies/{companyId}")
@Tag(name = "Tài khoản doanh nghiệp", description = "Cấp và bàn giao tài khoản HR (quản trị viên)")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class CompanyHrController {
  private final CompanyHrService hr;
  private final CompanyService companies;

  private Actor actor(Authentication auth) {
    if (auth == null) {
      throw new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập");
    }
    return companies.actor(auth.getName());
  }

  @GetMapping("/representatives")
  @Operation(summary = "Tài khoản HR đã liên kết với doanh nghiệp")
  ResponseEntity<ApiResult<List<HrAccount>>> list(
      @PathVariable UUID companyId, Authentication auth) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(hr.list(companyId, actor(auth))));
  }

  @PostMapping("/contracts/{contractId}/hr-account")
  @Operation(
      summary = "Cấp tài khoản HR cho hợp đồng đang hiệu lực và liên kết với doanh nghiệp",
      description =
          "Không trả mật khẩu. Người nhận được email hướng dẫn tự đặt mật khẩu ở trang Quên mật"
              + " khẩu. Email đã là tài khoản doanh nghiệp thì dùng lại tài khoản đó.")
  ResponseEntity<ApiResult<ProvisionedAccount>> open(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @Valid @RequestBody HrAccountRequest request,
      Authentication auth) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(hr.open(companyId, contractId, request.email(), actor(auth))));
  }

  @GetMapping("/contracts/{contractId}/handover")
  @Operation(summary = "Tải biên bản bàn giao tài khoản HR (PDF, không ghi mật khẩu)")
  ResponseEntity<byte[]> handover(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @RequestParam Long userId,
      Authentication auth) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=ban-giao-tai-khoan.pdf")
        .contentType(MediaType.APPLICATION_PDF)
        .body(hr.handover(companyId, contractId, userId, actor(auth)));
  }
}
