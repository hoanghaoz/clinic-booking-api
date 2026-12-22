package com.se100.clinic.reporting;

import static com.se100.clinic.reporting.Report.*;
import static org.assertj.core.api.Assertions.*;

import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class ReportExportServiceTest {
  ReportExportService exporter = new ReportExportService();

  Report report(List<Map<String, Object>> rows) {
    var filter =
        new ReportFilter(
            LocalDate.of(2026, 12, 1),
            LocalDate.of(2026, 12, 16),
            7L,
            null,
            null,
            null,
            null,
            null);
    var columns = List.of(text("name", "Cơ sở"), money("netRevenue", "Doanh thu thuần"));
    return new Report(
        ReportCode.REP_06,
        "Báo cáo doanh thu",
        filter,
        Instant.parse("2026-12-16T04:00:00Z"),
        columns,
        rows,
        sums(columns, rows));
  }

  @Test
  void excelPreservesVietnameseNumericMoneyFiltersTotalsAndLiteralText() throws Exception {
    Report data =
        report(
            List.of(
                row("name", "=HYPERLINK(\"bad\")", "netRevenue", new BigDecimal("1234567.89"))));
    byte[] bytes = exporter.export(data, ReportExportService.Format.XLSX);
    try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
      Sheet sheet = book.getSheetAt(0);
      assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Báo cáo doanh thu");
      assertThat(sheet.getRow(1).getCell(0).getStringCellValue())
          .contains("2026-12-01", "2026-12-16");
      assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).contains("Cơ sở: 7");
      assertThat(sheet.getRow(6).getCell(0).getCellType()).isEqualTo(CellType.STRING);
      assertThat(sheet.getRow(6).getCell(1).getCellType()).isEqualTo(CellType.NUMERIC);
      assertThat(sheet.getRow(6).getCell(1).getNumericCellValue()).isEqualTo(1234567.89);
      assertThat(sheet.getRow(8).getCell(1).getNumericCellValue()).isEqualTo(1234567.89);
    }
  }

  @Test
  void pdfEmbedsVietnameseFontRepeatsHeadersAndPreservesAllRows() throws Exception {
    List<Map<String, Object>> rows = new ArrayList<>();
    for (int i = 0; i < 90; i++)
      rows.add(
          row(
              "name",
              "Phòng khám Nguyễn Trãi — dòng " + i,
              "netRevenue",
              new BigDecimal("200000")));
    byte[] bytes = exporter.export(report(rows), ReportExportService.Format.PDF);
    try (var document = Loader.loadPDF(bytes)) {
      Files.createDirectories(Path.of("build/reports/sprint5"));
      javax.imageio.ImageIO.write(
          new org.apache.pdfbox.rendering.PDFRenderer(document).renderImageWithDPI(0, 100),
          "png",
          Path.of("build/reports/sprint5/revenue-preview.png").toFile());
      String text = new PDFTextStripper().getText(document);
      assertThat(document.getNumberOfPages()).isGreaterThan(1);
      assertThat(text)
          .contains(
              "Báo cáo doanh thu",
              "Nguyễn Trãi",
              "dòng 89",
              "Cơ sở: 7",
              "Doanh thu thuần",
              "2026-12-01");
      assertThat(text.split("Báo cáo doanh thu", -1).length - 1)
          .isEqualTo(document.getNumberOfPages());
      assertThat(
              document
                  .getPage(0)
                  .getResources()
                  .getFont(document.getPage(0).getResources().getFontNames().iterator().next())
                  .isEmbedded())
          .isTrue();
    }
    // Reviewable synthetic fixtures, no real patient data.
    Files.createDirectories(Path.of("build/reports/sprint5"));
    Files.write(Path.of("build/reports/sprint5/revenue.pdf"), bytes);
    Files.write(
        Path.of("build/reports/sprint5/revenue.xlsx"),
        exporter.export(report(rows), ReportExportService.Format.XLSX));
  }

  @Test
  void emptyExportsStillContainColumnsAndNoDataMessage() throws Exception {
    var empty = report(List.of());
    try (var pdf = Loader.loadPDF(exporter.export(empty, ReportExportService.Format.PDF))) {
      assertThat(new PDFTextStripper().getText(pdf))
          .contains("Không có dữ liệu", "Doanh thu thuần");
    }
    try (var xlsx =
        new XSSFWorkbook(
            new ByteArrayInputStream(exporter.export(empty, ReportExportService.Format.XLSX)))) {
      assertThat(xlsx.getSheetAt(0).getRow(5).getCell(1).getStringCellValue())
          .isEqualTo("Doanh thu thuần");
      assertThat(xlsx.getSheetAt(0).getRow(6).getCell(0).getStringCellValue())
          .isEqualTo("Không có dữ liệu");
    }
  }
}
