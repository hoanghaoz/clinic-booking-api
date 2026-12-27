package com.se100.clinic.employee;

import com.se100.clinic.auth.AuthDtos.AccountSummary;
import com.se100.clinic.employee.StaffDtos.CreateStaffRequest;
import com.se100.clinic.employee.StaffDtos.StaffView;
import com.se100.clinic.employee.StaffDtos.UpdateStaffRequest;
import com.se100.clinic.employee.enums.EmployeeStatus;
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
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/staffs")
@AdminOnly
@Tag(name = "Quản lý nhân viên", description = "Hồ sơ nhân viên y tế và cơ sở được phân công")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class StaffController {
  private static final Set<String> SORTABLE_FIELDS = Set.of("name", "createdAt");
  private static final Sort DEFAULT_SORT = Sort.by("name");

  private final StaffAdminService staffs;

  @GetMapping
  @Operation(summary = "Danh sách nhân viên (phân trang)")
  ApiResult<List<StaffView>> list(
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) EmployeeStatus status,
      @RequestParam(required = false) UUID clinicPublicId,
      @ParameterObject PageParams page) {
    return ApiResult.of(
        staffs.list(
            keyword, status, clinicPublicId, page.toPageable(SORTABLE_FIELDS, DEFAULT_SORT)));
  }

  @GetMapping("/available-accounts")
  @Operation(summary = "Tài khoản nhân viên y tế chưa có hồ sơ (phân trang)")
  ApiResult<List<AccountSummary>> availableAccounts(
      @RequestParam(required = false) String keyword, @ParameterObject PageParams page) {
    return ApiResult.of(
        staffs.availableAccounts(keyword, page.toPageable(Set.of(), Sort.unsorted())));
  }

  @GetMapping("/{publicId}")
  @Operation(summary = "Chi tiết nhân viên")
  ApiResult<StaffView> view(@PathVariable UUID publicId) {
    return ApiResult.of(staffs.view(publicId));
  }

  @PostMapping
  @Operation(summary = "Tạo hồ sơ nhân viên và phân công cơ sở")
  ResponseEntity<ApiResult<StaffView>> create(@Valid @RequestBody CreateStaffRequest request) {
    StaffView created = staffs.create(request);
    return ResponseEntity.created(URI.create("/api/v1/staffs/" + created.publicId()))
        .body(ApiResult.of(created));
  }

  @PutMapping("/{publicId}")
  @Operation(summary = "Sửa họ tên, trạng thái và cơ sở được phân công")
  ApiResult<StaffView> update(
      @PathVariable UUID publicId, @Valid @RequestBody UpdateStaffRequest request) {
    return ApiResult.of(staffs.update(publicId, request));
  }
}
