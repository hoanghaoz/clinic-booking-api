package com.se100.clinic.examination;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.examination.ClinicalDtos.PrescriptionItem;
import com.se100.clinic.examination.ClinicalDtos.ResultValue;
import com.se100.clinic.examination.VisitReportPdf.Report;
import com.se100.clinic.examination.VisitReportPdf.ResultLine;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;

class VisitReportPdfTest {

  private static Report report(boolean closed) {
    return new Report(
        "PTN-001",
        closed,
        Instant.parse("2026-12-20T02:00:00Z"),
        closed ? Instant.parse("2026-12-20T03:00:00Z") : null,
        "Nguyễn Thị Hương",
        LocalDate.of(1990, 5, 17),
        "FEMALE",
        "0900000000",
        "BS. Trần Quốc Đạt",
        "Phòng khám Đa khoa Sài Gòn",
        "Khám tổng quát",
        List.of(
            new ResultLine(
                "Công thức máu",
                "Không thấy bất thường",
                "Bình thường",
                List.of(new ResultValue("Hồng cầu", "4.5", "T/L", "3.8–5.5")))),
        "Viêm họng cấp",
        "Nghỉ ngơi, uống nhiều nước",
        List.of(new PrescriptionItem("Paracetamol 500mg", "1 viên", 3, 3, 9, "viên", "Sau ăn")),
        null);
  }

  private static String text(byte[] pdf) throws Exception {
    PdfReader reader = new PdfReader(new ByteArrayInputStream(pdf));
    return new PdfTextExtractor(reader).getTextFromPage(1);
  }

  @Test
  void render_shouldKeepVietnameseDiacritics_andMarkADraft() throws Exception {
    byte[] pdf = VisitReportPdf.render(report(false));

    assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");
    assertThat(text(pdf))
        .contains("Nguyễn Thị Hương", "Trần Quốc Đạt", "Hồng cầu", "Viêm họng cấp")
        .contains(VisitReportPdf.DRAFT_MARK);
  }

  @Test
  void render_shouldNotMarkAClosedVisit() throws Exception {
    byte[] pdf = VisitReportPdf.render(report(true));

    assertThat(text(pdf)).contains("PHIẾU KẾT QUẢ KHÁM BỆNH").doesNotContain("CHƯA HOÀN TẤT");
  }
}
