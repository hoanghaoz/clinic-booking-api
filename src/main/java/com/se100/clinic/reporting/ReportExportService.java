package com.se100.clinic.reporting;

import com.se100.clinic.reporting.Report.*;
import java.io.*;
import java.text.NumberFormat;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

/** Renders an already-authorized report, without running a second, potentially different query. */
@Service
public class ReportExportService {
  public enum Format {
    XLSX,
    PDF
  }

  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ReportFilter.ZONE);
  private static final Locale VI = Locale.of("vi", "VN");

  public byte[] export(Report report, Format format) throws IOException {
    ReportFilter.checkSize(report.rows().size());
    return format == Format.XLSX ? excel(report) : pdf(report);
  }

  private byte[] excel(Report report) throws IOException {
    try (var book = new XSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      var sheet = book.createSheet(report.code().name());
      var font = book.createFont();
      font.setFontName("Arial");
      font.setFontHeightInPoints((short) 10);
      var body = book.createCellStyle();
      body.setFont(font);
      body.setWrapText(true);
      var number = book.createCellStyle();
      number.cloneStyleFrom(body);
      number.setDataFormat(book.createDataFormat().getFormat("#,##0.00;[Red]-#,##0.00"));
      var boldFont = book.createFont();
      boldFont.setFontName("Arial");
      boldFont.setFontHeightInPoints((short) 11);
      boldFont.setBold(true);
      var header = book.createCellStyle();
      header.setFont(boldFont);
      header.setWrapText(true);
      header.setFillForegroundColor(IndexedColors.LIGHT_CORNFLOWER_BLUE.getIndex());
      header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
      int row = 0;
      sheet.createRow(row++).createCell(0).setCellValue(report.title());
      sheet.createRow(row++).createCell(0).setCellValue(period(report));
      sheet
          .createRow(row++)
          .createCell(0)
          .setCellValue("Thời điểm xuất: " + TIME.format(report.generatedAt()));
      sheet.createRow(row++).createCell(0).setCellValue(filters(report));
      for (int i = 0; i < row; i++) {
        sheet.getRow(i).getCell(0).setCellStyle(i == 0 ? header : body);
        if (report.columns().size() > 1)
          sheet.addMergedRegion(new CellRangeAddress(i, i, 0, report.columns().size() - 1));
        sheet.getRow(i).setHeightInPoints(i == 3 ? 34 : 24);
      }
      row++;
      int headerIndex = row;
      Row heads = sheet.createRow(row++);
      for (int i = 0; i < report.columns().size(); i++) {
        Cell cell = heads.createCell(i);
        cell.setCellValue(report.columns().get(i).label());
        cell.setCellStyle(header);
        sheet.setColumnWidth(i, 26 * 256);
      }
      heads.setHeightInPoints(30);
      for (Map<String, Object> values : report.rows()) {
        Row line = sheet.createRow(row++);
        for (int i = 0; i < report.columns().size(); i++) {
          Column column = report.columns().get(i);
          Object value = values.get(column.key());
          Cell cell = line.createCell(i);
          if (column.type() != Type.TEXT && value instanceof Number n) {
            cell.setCellValue(n.doubleValue());
            cell.setCellStyle(number);
          } else {
            cell.setCellValue(display(value));
            cell.setCellStyle(body);
          }
        }
      }
      if (report.rows().isEmpty())
        sheet.createRow(row++).createCell(0).setCellValue("Không có dữ liệu");
      row++;
      for (var total : report.totals().entrySet()) {
        Row line = sheet.createRow(row++);
        line.createCell(0).setCellValue("Tổng " + label(report, total.getKey()));
        Cell cell = line.createCell(1);
        if (total.getValue() instanceof Number n) {
          cell.setCellValue(n.doubleValue());
          cell.setCellStyle(number);
        } else cell.setCellValue(display(total.getValue()));
      }
      sheet.createFreezePane(0, headerIndex + 1);
      sheet.setAutoFilter(
          new CellRangeAddress(
              headerIndex,
              Math.max(headerIndex, headerIndex + report.rows().size()),
              0,
              report.columns().size() - 1));
      sheet.getPrintSetup().setLandscape(true);
      sheet.setFitToPage(true);
      sheet.getPrintSetup().setFitWidth((short) 1);
      sheet.getPrintSetup().setFitHeight((short) 0);
      sheet.setRepeatingRows(new CellRangeAddress(headerIndex, headerIndex, -1, -1));
      book.write(out);
      return out.toByteArray();
    }
  }

  private byte[] pdf(Report report) throws IOException {
    try (var document = new PDDocument();
        var out = new ByteArrayOutputStream();
        InputStream source =
            Objects.requireNonNull(
                getClass().getResourceAsStream("/fonts/NotoSans-Regular.ttf"),
                "Missing report font")) {
      var font = PDType0Font.load(document, source);
      try (var table = new PdfTable(document, font, report)) {
        table.newPage();
        for (var row : report.rows())
          table.row(report.columns().stream().map(c -> display(row.get(c.key()))).toList());
        if (report.rows().isEmpty()) table.note("Không có dữ liệu");
        for (var total : report.totals().entrySet())
          table.note("Tổng " + label(report, total.getKey()) + ": " + display(total.getValue()));
      }
      document.getDocumentInformation().setTitle(report.title());
      document.save(out);
      return out.toByteArray();
    }
  }

  static String display(Object value) {
    if (value == null) return "";
    if (value instanceof Instant instant) return TIME.format(instant);
    if (value instanceof java.sql.Timestamp timestamp) return TIME.format(timestamp.toInstant());
    if (value instanceof Number) return NumberFormat.getNumberInstance(VI).format(value);
    if (value instanceof Boolean bool) return bool ? "Có" : "Không";
    return value.toString();
  }

  private static String label(Report report, String key) {
    return report.columns().stream()
        .filter(c -> c.key().equals(key))
        .map(Column::label)
        .findFirst()
        .orElse(
            switch (key) {
              case "expired" -> "thẻ đã hết hạn";
              case "expiringSoon" -> "thẻ sắp hết hạn";
              case "lateCancelled" -> "hủy trễ";
              case "noShow" -> "no-show";
              case "restrictedPatients" -> "bệnh nhân đang hạn chế";
              case "packagePercent" -> "tỷ trọng gói khám (%)";
              case "servicePercent" -> "tỷ trọng dịch vụ đặt lẻ (%)";
              case "additionalPercent" -> "tỷ trọng dịch vụ phát sinh (%)";
              default -> key;
            });
  }

  private static String period(Report r) {
    return "Khoảng thời gian: " + r.filters().fromDate() + " đến " + r.filters().toDate();
  }

  private static String filters(Report r) {
    ReportFilter f = r.filters();
    List<String> parts = new ArrayList<>();
    if (f.clinicId() != null) parts.add("Cơ sở: " + f.clinicId());
    if (f.specialtyId() != null) parts.add("Chuyên khoa: " + f.specialtyId());
    if (f.doctorId() != null) parts.add("Bác sĩ: " + f.doctorId());
    if (f.groupBy() != null) parts.add("Nhóm kỳ: " + f.groupBy());
    if (f.companyId() != null) parts.add("Doanh nghiệp: " + f.companyId());
    if (f.contractId() != null) parts.add("Hợp đồng: " + f.contractId());
    return parts.isEmpty() ? "Bộ lọc: Tất cả" : "Bộ lọc: " + String.join("; ", parts);
  }

  private static class PdfTable implements AutoCloseable {
    private static final float MARGIN = 28, SIZE = 9, LINE = 13;
    private final PDDocument document;
    private final PDType0Font font;
    private final Report report;
    private final float width = PDRectangle.A4.getHeight() - MARGIN * 2;
    private PDPageContentStream stream;
    private float y;

    PdfTable(PDDocument document, PDType0Font font, Report report) {
      this.document = document;
      this.font = font;
      this.report = report;
    }

    void newPage() throws IOException {
      if (stream != null) stream.close();
      var page = new PDPage(new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()));
      document.addPage(page);
      stream = new PDPageContentStream(document, page);
      y = page.getMediaBox().getHeight() - MARGIN;
      text(report.title(), MARGIN, y, 14);
      y -= 22;
      text(period(report), MARGIN, y, SIZE);
      y -= LINE;
      text(
          "Thời điểm xuất: "
              + TIME.format(report.generatedAt())
              + " — Trang "
              + document.getNumberOfPages(),
          MARGIN,
          y,
          SIZE);
      y -= LINE;
      for (String line : wrap(filters(report), width)) {
        text(line, MARGIN, y, SIZE);
        y -= LINE;
      }
      y -= 8;
      List<List<String>> headers = new ArrayList<>();
      for (Column column : report.columns())
        headers.add(wrap(column.label(), width / report.columns().size() - 8));
      draw(headers, 0, headers.stream().mapToInt(List::size).max().orElse(1));
    }

    void row(List<String> cells) throws IOException {
      List<List<String>> lines = new ArrayList<>();
      for (String cell : cells) lines.add(wrap(cell, width / cells.size() - 8));
      int count = lines.stream().mapToInt(List::size).max().orElse(1), offset = 0;
      while (offset < count) {
        int fits = (int) ((y - MARGIN - 8) / LINE);
        if (fits < 1) {
          newPage();
          continue;
        }
        int slice = Math.min(fits, count - offset);
        draw(lines, offset, slice);
        offset += slice;
      }
    }

    void note(String note) throws IOException {
      for (String line : wrap(note, width)) {
        if (y < MARGIN + LINE) newPage();
        text(line, MARGIN, y - 10, SIZE);
        y -= LINE + 3;
      }
    }

    private void draw(List<List<String>> cells, int offset, int count) throws IOException {
      float colWidth = width / cells.size(), height = count * LINE + 8;
      for (int i = 0; i < cells.size(); i++) {
        stream.setLineWidth(0.3f);
        stream.addRect(MARGIN + i * colWidth, y - height, colWidth, height);
        stream.stroke();
        for (int n = 0; n < count; n++)
          if (offset + n < cells.get(i).size())
            text(cells.get(i).get(offset + n), MARGIN + i * colWidth + 4, y - 12 - n * LINE, SIZE);
      }
      y -= height;
    }

    private String safe(String value) throws IOException {
      StringBuilder out = new StringBuilder();
      for (int cp : value.codePoints().toArray()) {
        if (Character.isISOControl(cp)) {
          out.append(' ');
          continue;
        }
        String character = new String(Character.toChars(cp));
        try {
          font.encode(character);
          out.append(character);
        } catch (IllegalArgumentException unsupported) {
          out.append('?');
        }
      }
      return out.toString();
    }

    private List<String> wrap(String value, float maxWidth) throws IOException {
      String clean = safe(value);
      List<String> result = new ArrayList<>();
      StringBuilder current = new StringBuilder();
      for (int cp : clean.codePoints().toArray()) {
        String next = current.toString() + new String(Character.toChars(cp));
        if (!current.isEmpty() && font.getStringWidth(next) / 1000 * SIZE > maxWidth) {
          result.add(current.toString());
          current.setLength(0);
        }
        current.appendCodePoint(cp);
      }
      result.add(current.toString());
      return result;
    }

    private void text(String text, float x, float y, float size) throws IOException {
      stream.beginText();
      stream.setFont(font, size);
      stream.newLineAtOffset(x, y);
      stream.showText(safe(text));
      stream.endText();
    }

    @Override
    public void close() throws IOException {
      if (stream != null) stream.close();
    }
  }
}
