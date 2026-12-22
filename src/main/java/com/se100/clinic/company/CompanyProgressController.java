package com.se100.clinic.company;

import com.se100.clinic.company.CompanyProgressDtos.*;
import com.se100.clinic.shared.PageParams;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Sort;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/companies/{companyId}/contracts/{contractId}/progress")
@PreAuthorize("hasAnyRole('ADMIN', 'COMPANY')")
@RequiredArgsConstructor
class CompanyProgressController {
  private final CompanyProgressService progress;
  private final CompanyService companies;

  @GetMapping
  @Operation(summary = "CORP-04: Tiến độ và phần đã xuất hóa đơn doanh nghiệp")
  ResponseEntity<ApiResult<Progress>> get(
      @PathVariable UUID companyId, @PathVariable UUID contractId, Authentication auth) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            ApiResult.of(
                progress.progress(companyId, contractId, companies.actor(auth.getName()))));
  }

  @GetMapping("/members")
  @Operation(summary = "Tiến độ từng nhân viên; không bao gồm kết quả hoặc chẩn đoán")
  ResponseEntity<ApiResult<List<MemberProgress>>> members(
      @PathVariable UUID companyId,
      @PathVariable UUID contractId,
      @ParameterObject PageParams page,
      Authentication auth) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            ApiResult.of(
                progress.members(
                    companyId,
                    contractId,
                    companies.actor(auth.getName()),
                    page.toPageable(Set.of(), Sort.unsorted()))));
  }
}
