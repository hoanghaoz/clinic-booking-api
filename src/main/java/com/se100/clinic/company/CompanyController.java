package com.se100.clinic.company;

import com.se100.clinic.company.CompanyDtos.Actor;
import com.se100.clinic.company.CompanyDtos.BatchScheduleRequest;
import com.se100.clinic.company.CompanyDtos.CompanyRequest;
import com.se100.clinic.company.CompanyDtos.CompanyResponse;
import com.se100.clinic.company.CompanyDtos.ContractRequest;
import com.se100.clinic.company.CompanyDtos.ContractResponse;
import com.se100.clinic.company.CompanyDtos.ImportRequest;
import com.se100.clinic.company.CompanyDtos.ImportResponse;
import com.se100.clinic.company.CompanyDtos.MemberResponse;
import com.se100.clinic.company.CompanyDtos.PackageRequest;
import com.se100.clinic.company.CompanyDtos.PackageResponse;
import com.se100.clinic.company.CompanyDtos.QuoteResponse;
import com.se100.clinic.company.CompanyDtos.RepresentativeRequest;
import com.se100.clinic.company.CompanyDtos.RepresentativeResponse;
import com.se100.clinic.company.CompanyDtos.ScheduleResult;
import com.se100.clinic.company.enums.CompanyStatus;
import com.se100.clinic.company.enums.ContractMemberStatus;
import com.se100.clinic.shared.PageParams;
import com.se100.clinic.shared.api.ApiResult;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/companies")
@PreAuthorize("hasAnyRole('ADMIN', 'COMPANY')")
@Tag(
    name = "Doanh nghiệp",
    description = "CORP-01/02/03; ADMIN quản lý, HR chỉ truy cập doanh nghiệp được liên kết")
@ApiResponse(responseCode = "403", description = "FORBIDDEN — sai role hoặc doanh nghiệp")
@ApiResponse(
    responseCode = "404",
    description =
        "COMPANY_NOT_FOUND / CORPORATE_CONTRACT_NOT_FOUND / CONTRACT_PACKAGE_NOT_FOUND / CONTRACT_MEMBER_NOT_FOUND")
@ApiResponse(
    responseCode = "409",
    description =
        "Hợp đồng không hiệu lực, trùng mã, vượt hạn mức hoặc xung đột đặt lịch; xem docs/company-api.md")
@RequiredArgsConstructor
class CompanyController {
  private final CompanyService companies;
  private final CompanySchedulingService scheduling;
  private final CompanyCsv csv;
  private final CompanyExcel excel;
  private final CompanyAvailabilityService availability;

  @ModelAttribute
  void noStore(HttpServletResponse response) {
    response.setHeader("Cache-Control", "no-store");
  }

  private Actor actor(Authentication auth) {
    if (auth == null) {
      throw new BusinessException(CommonErrorCode.AUTH_REQUIRED, "Cần đăng nhập");
    }
    return companies.actor(auth.getName());
  }

  @GetMapping
  @Operation(summary = "Danh sách doanh nghiệp trong phạm vi tài khoản")
  ApiResult<List<CompanyResponse>> list(
      @RequestParam(required = false) String keyword,
      @RequestParam(required = false) CompanyStatus status,
      @ParameterObject PageParams page,
      Authentication auth) {
    return ApiResult.of(
        companies.list(
            keyword,
            status,
            actor(auth),
            page.toPageable(CompanyService.COMPANY_SORT, Sort.by("name"))));
  }

  @PostMapping
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "Tạo doanh nghiệp")
  @ApiResponse(responseCode = "201", description = "Đã tạo doanh nghiệp")
  ResponseEntity<ApiResult<CompanyResponse>> create(
      @Valid @RequestBody CompanyRequest request, Authentication auth) {
    var result = companies.create(request, actor(auth));
    return ResponseEntity.created(URI.create("/api/v1/companies/" + result.publicId()))
        .body(ApiResult.of(result));
  }

  @GetMapping("/{companyId}")
  @Operation(summary = "Chi tiết doanh nghiệp")
  ApiResult<CompanyResponse> get(@PathVariable UUID companyId, Authentication auth) {
    return ApiResult.of(companies.get(companyId, actor(auth)));
  }

  @PutMapping("/{companyId}")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "Cập nhật doanh nghiệp và trạng thái hoạt động")
  ApiResult<CompanyResponse> update(
      @PathVariable UUID companyId,
      @Valid @RequestBody CompanyRequest request,
      Authentication auth) {
    return ApiResult.of(companies.update(companyId, request, actor(auth)));
  }

  @PutMapping("/{companyId}/representatives")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "Liên kết hoặc ngừng liên kết tài khoản COMPANY đại diện/HR")
  ApiResult<RepresentativeResponse> representative(
      @PathVariable UUID companyId,
      @Valid @RequestBody RepresentativeRequest request,
      Authentication auth) {
    return ApiResult.of(companies.representative(companyId, request, actor(auth)));
  }

  @GetMapping("/{companyId}/contracts")
  @Operation(summary = "Danh sách hợp đồng doanh nghiệp")
  ApiResult<List<ContractResponse>> contracts(
      @PathVariable UUID companyId, @ParameterObject PageParams page, Authentication auth) {
    return ApiResult.of(
        companies.contracts(
            companyId,
            actor(auth),
            page.toPageable(CompanyService.CONTRACT_SORT, Sort.by("code"))));
  }

  @PostMapping("/{companyId}/contracts")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "Tạo hợp đồng khám")
  @ApiResponse(responseCode = "201", description = "Đã tạo hợp đồng")
  ResponseEntity<ApiResult<ContractResponse>> createContract(
      @PathVariable UUID companyId,
      @Valid @RequestBody ContractRequest request,
      Authentication auth) {
    var result = companies.createContract(companyId, request, actor(auth));
    return ResponseEntity.created(
            URI.create("/api/v1/companies/" + companyId + "/contracts/" + result.publicId()))
        .body(ApiResult.of(result));
  }

  @GetMapping("/{companyId}/contracts/{contractId}")
  @Operation(summary = "Chi tiết hợp đồng")
  ApiResult<ContractResponse> contract(
      @PathVariable UUID companyId, @PathVariable UUID contractId, Authentication auth) {
    return ApiResult.of(companies.contract(companyId, contractId, actor(auth)));
  }

  @PutMapping("/{companyId}/contracts/{contractId}")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "Cập nhật hoặc đóng hợp đồng")
  ApiResult<ContractResponse> updateContract(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @Valid @RequestBody ContractRequest request,
      Authentication auth) {
    return ApiResult.of(companies.updateContract(companyId, contractId, request, actor(auth)));
  }

  @GetMapping("/{companyId}/contracts/{contractId}/packages")
  @Operation(summary = "Gói, giá thỏa thuận và hạn mức của hợp đồng")
  ApiResult<List<PackageResponse>> packages(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @ParameterObject PageParams page,
      Authentication auth) {
    return ApiResult.of(
        companies.packages(
            companyId,
            contractId,
            actor(auth),
            page.toPageable(Set.of("id", "createdAt"), Sort.by("id"))));
  }

  @PostMapping("/{companyId}/contracts/{contractId}/packages")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "Thêm gói và chốt phiên bản, giá, hạn mức")
  @ApiResponse(responseCode = "201", description = "Đã thêm gói")
  ResponseEntity<ApiResult<PackageResponse>> addPackage(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @Valid @RequestBody PackageRequest request,
      Authentication auth) {
    var result = companies.addPackage(companyId, contractId, request, actor(auth));
    return ResponseEntity.created(
            URI.create(
                "/api/v1/companies/"
                    + companyId
                    + "/contracts/"
                    + contractId
                    + "/packages/"
                    + result.id()))
        .body(ApiResult.of(result));
  }

  @GetMapping("/{companyId}/contracts/{contractId}/packages/{packageId}")
  @Operation(summary = "Chi tiết gói hợp đồng")
  ApiResult<PackageResponse> getPackage(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      Authentication auth) {
    return ApiResult.of(companies.getPackage(companyId, contractId, packageId, actor(auth)));
  }

  @PutMapping("/{companyId}/contracts/{contractId}/packages/{packageId}")
  @PreAuthorize("hasRole('ADMIN')")
  @Operation(summary = "Sửa gói, giá và hạn mức khi hợp đồng còn nháp")
  ApiResult<PackageResponse> updatePackage(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @Valid @RequestBody PackageRequest request,
      Authentication auth) {
    return ApiResult.of(
        companies.updatePackage(companyId, contractId, packageId, request, actor(auth)));
  }

  @GetMapping("/employee-import-template")
  @Operation(summary = "Tải mẫu nhập nhân viên: CSV UTF-8 (mặc định) hoặc Excel")
  ResponseEntity<byte[]> template(
      @Parameter(description = "csv hoặc xlsx") @RequestParam(defaultValue = "csv") String format,
      Authentication auth) {
    actor(auth);
    boolean xlsx = "xlsx".equalsIgnoreCase(format);
    if (!xlsx && !"csv".equalsIgnoreCase(format)) {
      throw CompanyService.invalid("format", "Chỉ hỗ trợ csv hoặc xlsx");
    }
    return ResponseEntity.ok()
        .contentType(
            MediaType.parseMediaType(
                xlsx
                    ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    : "text/csv;charset=UTF-8"))
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=corporate-employees." + (xlsx ? "xlsx" : "csv"))
        .body(xlsx ? excel.template() : csv.template().getBytes(StandardCharsets.UTF_8));
  }

  @GetMapping("/{companyId}/contracts/{contractId}/packages/{packageId}/members")
  @Operation(summary = "Danh sách nhân viên ghi danh, không trả giấy tờ hoặc bệnh án")
  ApiResult<List<MemberResponse>> members(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @Parameter(
              description = "Tìm theo họ tên hoặc mã nhân viên (chứa, không phân biệt hoa thường)")
          @RequestParam(required = false)
          String keyword,
      @Parameter(description = "Trạng thái ghi danh; bỏ trống = tất cả")
          @RequestParam(required = false)
          ContractMemberStatus status,
      @Parameter(description = "true = đã có lịch khám, false = chưa có; bỏ trống = tất cả")
          @RequestParam(required = false)
          Boolean scheduled,
      @ParameterObject PageParams page,
      Authentication auth) {
    return ApiResult.of(
        companies.members(
            companyId,
            contractId,
            packageId,
            keyword,
            status,
            scheduled,
            actor(auth),
            page.toPageable(CompanyService.MEMBER_SORT, Sort.by("employeeCode"))));
  }

  @PostMapping("/{companyId}/contracts/{contractId}/packages/{packageId}/members")
  @Operation(summary = "Ghi danh JSON; toàn bộ danh sách hợp lệ mới ghi")
  ApiResult<ImportResponse> enroll(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @Valid @RequestBody ImportRequest request,
      Authentication auth) {
    return ApiResult.of(companies.enroll(companyId, contractId, packageId, request, actor(auth)));
  }

  @PostMapping(
      value = "/{companyId}/contracts/{contractId}/packages/{packageId}/members/import",
      consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  @Operation(
      summary = "Nhập CSV hoặc Excel (.xlsx) tối đa 500 nhân viên / 2 MiB, báo lỗi theo dòng")
  ApiResult<ImportResponse> upload(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @RequestPart("file") MultipartFile file,
      Authentication auth) {
    Actor actor = actor(auth);
    companies.authorizePackage(companyId, contractId, packageId, actor);
    var rows = CompanyExcel.looksLikeExcel(file) ? excel.read(file) : csv.read(file);
    return ApiResult.of(companies.enroll(companyId, contractId, packageId, rows, actor));
  }

  @DeleteMapping("/{companyId}/contracts/{contractId}/packages/{packageId}/members/{memberId}")
  @Operation(summary = "Hủy ghi danh; cần hủy lịch hiện tại trước")
  @ApiResponse(responseCode = "204", description = "Đã hủy ghi danh")
  ResponseEntity<Void> cancel(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @PathVariable Long memberId,
      Authentication auth) {
    companies.cancelMember(companyId, contractId, packageId, memberId, actor(auth));
    return ResponseEntity.noContent().build();
  }

  @PostMapping("/{companyId}/contracts/{contractId}/packages/{packageId}/schedule")
  @Operation(summary = "Xếp lịch HR chọn, tối đa 100 người; mỗi người có ticket hoặc mã lỗi riêng")
  ApiResult<List<ScheduleResult>> schedule(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @Valid @RequestBody BatchScheduleRequest request,
      Authentication auth) {
    return ApiResult.of(
        scheduling.schedule(companyId, contractId, packageId, request, actor(auth)));
  }

  @GetMapping("/{companyId}/contracts/{contractId}/packages/{packageId}/members/{memberId}/quote")
  @Operation(summary = "Giá hợp đồng, tạm ứng và mức ưu tiên của nhân viên")
  ApiResult<QuoteResponse> quote(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @PathVariable Long memberId,
      Authentication auth) {
    return ApiResult.of(
        availability.quote(companyId, contractId, packageId, memberId, actor(auth)));
  }

  @GetMapping(
      "/{companyId}/contracts/{contractId}/packages/{packageId}/members/{memberId}/availability")
  @Operation(summary = "Tìm ca hợp lệ theo gói, tuổi, giới tính và thời hạn hợp đồng")
  ApiResult<List<com.se100.clinic.appointment.BookingDtos.Availability>> available(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @PathVariable Long packageId,
      @PathVariable Long memberId,
      @RequestParam(required = false) Long clinicId,
      @RequestParam(required = false) Long doctorId,
      @RequestParam java.time.LocalDate fromDate,
      @RequestParam java.time.LocalDate toDate,
      @ParameterObject PageParams page,
      Authentication auth) {
    return ApiResult.of(
        availability.available(
            companyId,
            contractId,
            packageId,
            memberId,
            actor(auth),
            clinicId,
            doctorId,
            fromDate,
            toDate,
            page.toPageable(Set.of("workDate", "startAt", "createdAt"), Sort.by("startAt"))));
  }
}
