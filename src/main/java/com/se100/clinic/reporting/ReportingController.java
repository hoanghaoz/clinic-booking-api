package com.se100.clinic.reporting;

import com.se100.clinic.shared.annotation.AdminOnly;
import com.se100.clinic.shared.api.ApiResult;
import io.swagger.v3.oas.annotations.Operation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reports")
@AdminOnly
@RequiredArgsConstructor
class ReportingController {
  private final ReportingService reports;
  private final ReportExportService exports;

  @GetMapping("/{code}")
  @Operation(summary = "Báo cáo REP_01–REP_06; dùng chung bộ lọc, cột, dòng và tổng")
  ResponseEntity<ApiResult<Report>> get(
      @PathVariable ReportCode code, @ParameterObject @ModelAttribute ReportFilter filters) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResult.of(reports.get(code, filters)));
  }

  @GetMapping("/{code}/export")
  @Operation(summary = "EXT-09: Xuất đúng dữ liệu/bộ lọc đang xem thành Excel hoặc PDF")
  ResponseEntity<byte[]> export(
      @PathVariable ReportCode code,
      @ParameterObject @ModelAttribute ReportFilter filters,
      @RequestParam ReportExportService.Format format)
      throws IOException {
    Report report = reports.get(code, filters);
    String extension = format == ReportExportService.Format.XLSX ? "xlsx" : "pdf";
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(
            MediaType.parseMediaType(
                extension.equals("pdf")
                    ? "application/pdf"
                    : "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment()
                .filename(
                    code.name()
                        + "-"
                        + report.filters().fromDate()
                        + "-"
                        + report.filters().toDate()
                        + "."
                        + extension,
                    StandardCharsets.UTF_8)
                .build()
                .toString())
        .body(exports.export(report, format));
  }
}
