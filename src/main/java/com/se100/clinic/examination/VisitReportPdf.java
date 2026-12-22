package com.se100.clinic.examination;

import com.se100.clinic.examination.ClinicalDtos.PrescriptionItem;
import com.se100.clinic.examination.ClinicalDtos.ResultValue;
import com.se100.clinic.examination.ExaminationDtos.Followup;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.BaseFont;
import org.openpdf.text.pdf.PdfContentByte;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfPageEventHelper;
import org.openpdf.text.pdf.PdfWriter;

/**
 * Draws the visit report (EXAM-10). The bundled Noto Sans (SIL Open Font License, see {@code
 * fonts/OFL-NotoSans.txt}) is embedded so Vietnamese diacritics render on any machine. A visit that
 * is not closed gets a heading and a diagonal watermark saying the copy is a draft.
 */
final class VisitReportPdf {

  static final String DRAFT_MARK = "BẢN TẠM - CHƯA HOÀN TẤT";

  /** Everything printed on the report; lists are never null. */
  record Report(
      String visitCode,
      boolean closed,
      Instant receivedAt,
      Instant completedAt,
      String patientName,
      LocalDate patientBirthDate,
      String patientGender,
      String patientPhone,
      String doctorName,
      String clinicName,
      String serviceName,
      List<ResultLine> results,
      String finalDiagnosis,
      String conclusion,
      List<PrescriptionItem> prescription,
      Followup followup) {}

  record ResultLine(String itemName, String text, String conclusion, List<ResultValue> values) {}

  private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZONE);
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  private VisitReportPdf() {}

  static byte[] render(Report report) {
    try {
      BaseFont regular = font("/fonts/NotoSans-Regular.ttf");
      BaseFont bold = font("/fonts/NotoSans-Bold.ttf");
      Fonts fonts =
          new Fonts(
              new Font(bold, 16),
              new Font(bold, 11),
              new Font(regular, 10),
              new Font(bold, 10),
              new Font(regular, 9));
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      Document document = new Document(PageSize.A4, 40, 40, 40, 40);
      PdfWriter writer = PdfWriter.getInstance(document, out);
      if (!report.closed()) {
        writer.setPageEvent(new Watermark(bold));
      }
      document.open();
      body(document, report, fonts);
      document.close();
      return out.toByteArray();
    } catch (DocumentException e) {
      throw new IllegalStateException("Cannot draw the visit report", e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private record Fonts(Font title, Font heading, Font text, Font strong, Font small) {}

  private static void body(Document document, Report report, Fonts fonts) throws DocumentException {
    Paragraph title = new Paragraph("PHIẾU KẾT QUẢ KHÁM BỆNH", fonts.title());
    title.setAlignment(Element.ALIGN_CENTER);
    document.add(title);
    if (!report.closed()) {
      Paragraph draft = new Paragraph(DRAFT_MARK, fonts.strong());
      draft.setAlignment(Element.ALIGN_CENTER);
      document.add(draft);
    }
    document.add(new Paragraph(" ", fonts.small()));

    section(document, "Thông tin lượt khám", fonts);
    PdfPTable info = new PdfPTable(new float[] {1, 2});
    info.setWidthPercentage(100);
    row(info, "Mã lượt khám", report.visitCode(), fonts);
    row(info, "Cơ sở", report.clinicName(), fonts);
    row(info, "Bác sĩ", report.doctorName(), fonts);
    row(info, "Dịch vụ / gói khám", report.serviceName(), fonts);
    row(info, "Tiếp nhận", time(report.receivedAt()), fonts);
    row(info, "Hoàn tất", time(report.completedAt()), fonts);
    document.add(info);

    section(document, "Bệnh nhân", fonts);
    PdfPTable patient = new PdfPTable(new float[] {1, 2});
    patient.setWidthPercentage(100);
    row(patient, "Họ tên", report.patientName(), fonts);
    row(
        patient,
        "Ngày sinh",
        report.patientBirthDate() == null ? null : DATE.format(report.patientBirthDate()),
        fonts);
    row(patient, "Giới tính", report.patientGender(), fonts);
    row(patient, "Điện thoại", report.patientPhone(), fonts);
    document.add(patient);

    section(document, "Kết quả cận lâm sàng", fonts);
    if (report.results().isEmpty()) {
      document.add(new Paragraph("Chưa có kết quả được công bố.", fonts.text()));
    }
    for (ResultLine result : report.results()) {
      document.add(new Paragraph(result.itemName(), fonts.strong()));
      if (result.text() != null) {
        document.add(new Paragraph(result.text(), fonts.text()));
      }
      if (!result.values().isEmpty()) {
        PdfPTable values = new PdfPTable(new float[] {3, 2, 1, 2});
        values.setWidthPercentage(100);
        for (String head : List.of("Chỉ số", "Giá trị", "Đơn vị", "Tham chiếu")) {
          values.addCell(cell(head, fonts.strong()));
        }
        for (ResultValue value : result.values()) {
          values.addCell(cell(value.name(), fonts.text()));
          values.addCell(cell(value.value(), fonts.text()));
          values.addCell(cell(value.unit(), fonts.text()));
          values.addCell(cell(value.referenceRange(), fonts.text()));
        }
        document.add(values);
      }
      if (result.conclusion() != null) {
        document.add(new Paragraph("Kết luận: " + result.conclusion(), fonts.text()));
      }
      document.add(new Paragraph(" ", fonts.small()));
    }

    section(document, "Chẩn đoán và tư vấn", fonts);
    if (report.finalDiagnosis() == null && report.conclusion() == null) {
      document.add(new Paragraph("Chưa phát hành phiếu kết quả và tư vấn.", fonts.text()));
    } else {
      if (report.finalDiagnosis() != null) {
        document.add(new Paragraph("Chẩn đoán: " + report.finalDiagnosis(), fonts.text()));
      }
      if (report.conclusion() != null) {
        document.add(new Paragraph("Kết luận và tư vấn: " + report.conclusion(), fonts.text()));
      }
    }

    section(document, "Đơn thuốc", fonts);
    if (report.prescription().isEmpty()) {
      document.add(new Paragraph("Không có đơn thuốc được phát hành.", fonts.text()));
    } else {
      PdfPTable drugs = new PdfPTable(new float[] {3, 2, 1, 1, 3});
      drugs.setWidthPercentage(100);
      for (String head : List.of("Thuốc", "Liều dùng", "Lần/ngày", "Số ngày", "Lời dặn")) {
        drugs.addCell(cell(head, fonts.strong()));
      }
      for (PrescriptionItem drug : report.prescription()) {
        drugs.addCell(cell(drug.drugName(), fonts.text()));
        drugs.addCell(cell(drug.dosage(), fonts.text()));
        drugs.addCell(cell(String.valueOf(drug.timesPerDay()), fonts.text()));
        drugs.addCell(cell(String.valueOf(drug.days()), fonts.text()));
        drugs.addCell(cell(drug.instruction(), fonts.text()));
      }
      document.add(drugs);
    }

    section(document, "Lịch tái khám", fonts);
    if (report.followup() == null) {
      document.add(new Paragraph("Không có lịch tái khám.", fonts.text()));
    } else {
      Followup followup = report.followup();
      document.add(
          new Paragraph(
              "Hẹn lúc "
                  + time(followup.startAt())
                  + " với "
                  + followup.doctorName()
                  + " tại "
                  + followup.clinicName()
                  + " (mã "
                  + followup.code()
                  + ")",
              fonts.text()));
      if (followup.note() != null) {
        document.add(new Paragraph("Ghi chú: " + followup.note(), fonts.text()));
      }
    }
  }

  private static void section(Document document, String name, Fonts fonts)
      throws DocumentException {
    Paragraph heading = new Paragraph(name, fonts.heading());
    heading.setSpacingBefore(10);
    heading.setSpacingAfter(4);
    document.add(heading);
  }

  private static void row(PdfPTable table, String label, String value, Fonts fonts) {
    PdfPCell key = cell(label, fonts.strong());
    key.setBorder(Rectangle.NO_BORDER);
    PdfPCell content = cell(value == null ? "—" : value, fonts.text());
    content.setBorder(Rectangle.NO_BORDER);
    table.addCell(key);
    table.addCell(content);
  }

  private static PdfPCell cell(String value, Font font) {
    PdfPCell cell = new PdfPCell(new Phrase(value == null ? "" : value, font));
    cell.setPadding(3);
    return cell;
  }

  private static String time(Instant instant) {
    return instant == null ? null : TIME.format(instant);
  }

  private static BaseFont font(String resource) throws DocumentException, IOException {
    try (InputStream in = VisitReportPdf.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("Missing font " + resource);
      }
      return BaseFont.createFont(
          resource, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, in.readAllBytes(), null);
    }
  }

  /** The diagonal "draft" mark under the text of every page. */
  private static final class Watermark extends PdfPageEventHelper {
    private final BaseFont font;

    Watermark(BaseFont font) {
      this.font = font;
    }

    @Override
    public void onEndPage(PdfWriter writer, Document document) {
      PdfContentByte canvas = writer.getDirectContentUnder();
      canvas.saveState();
      canvas.setColorFill(new java.awt.Color(215, 215, 215));
      canvas.beginText();
      canvas.setFontAndSize(font, 44);
      canvas.showTextAligned(
          Element.ALIGN_CENTER,
          DRAFT_MARK,
          document.getPageSize().getWidth() / 2,
          document.getPageSize().getHeight() / 2,
          40);
      canvas.endText();
      canvas.restoreState();
    }
  }
}
