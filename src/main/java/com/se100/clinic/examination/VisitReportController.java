package com.se100.clinic.examination;

import com.se100.clinic.shared.api.ApiDocs;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Download of the visit report (EXAM-10). */
@RestController
@RequestMapping("/api/v1/medical-visits")
@PreAuthorize("hasAnyRole('DOCTOR', 'MEDICAL_STAFF')")
@Tag(name = "Phiếu kết quả", description = "Bác sĩ và nhân viên y tế tải phiếu kết quả PDF")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
class VisitReportController {

  private final VisitReportService reports;
  private final CurrentActor actor;

  @GetMapping("/{visitPublicId}/report.pdf")
  @Operation(
      summary = "Tải phiếu kết quả khám (PDF)",
      description =
          "Gồm bệnh nhân, lượt khám, kết quả đã công bố (bản mới nhất), phiếu kết quả và tư vấn,"
              + " đơn thuốc và lịch tái khám. Lượt khám chưa đóng hồ sơ vẫn in được, đóng dấu"
              + " 'BẢN TẠM - CHƯA HOÀN TẤT'. Bác sĩ phụ trách, hoặc nhân viên y tế của cơ sở.")
  @ApiResponse(
      responseCode = "403",
      description = "VISIT_NOT_ASSIGNED / REPORT_NOT_PERMITTED",
      content =
          @Content(mediaType = ApiDocs.PROBLEM_JSON, schema = @Schema(ref = ApiDocs.ERROR_SCHEMA)))
  ResponseEntity<byte[]> report(Authentication authentication, @PathVariable UUID visitPublicId) {
    boolean doctor = CurrentActor.isDoctor(authentication);
    var pdf =
        reports.report(
            visitPublicId,
            doctor ? actor.doctor(authentication).doctorId() : null,
            doctor ? null : actor.staffId(authentication));
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.APPLICATION_PDF)
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(pdf.fileName()).build().toString())
        .body(pdf.content());
  }
}
