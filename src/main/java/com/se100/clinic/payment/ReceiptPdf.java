package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.PaymentMethod;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Phrase;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.BaseFont;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;

/** Draws the receipt for one payment, with the bundled Noto Sans so Vietnamese renders anywhere. */
final class ReceiptPdf {

  /** Everything printed; {@code staffName} is null for money paid online. */
  record Receipt(
      String receiptCode,
      String invoiceCode,
      String appointmentCode,
      String clinicName,
      String payerName,
      PaymentMethod method,
      BigDecimal amount,
      Instant paidAt,
      String staffName) {}

  private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(ZONE);

  private ReceiptPdf() {}

  static byte[] render(Receipt receipt) {
    try {
      Font title = new Font(font("/fonts/NotoSans-Bold.ttf"), 16);
      Font strong = new Font(font("/fonts/NotoSans-Bold.ttf"), 10);
      Font text = new Font(font("/fonts/NotoSans-Regular.ttf"), 10);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      Document document = new Document(PageSize.A5, 36, 36, 36, 36);
      PdfWriter.getInstance(document, out);
      document.open();
      Paragraph heading = new Paragraph("PHIẾU THU", title);
      heading.setAlignment(Element.ALIGN_CENTER);
      heading.setSpacingAfter(12);
      document.add(heading);

      PdfPTable table = new PdfPTable(new float[] {2, 3});
      table.setWidthPercentage(100);
      row(table, "Số phiếu", receipt.receiptCode(), strong, text);
      row(table, "Hóa đơn", receipt.invoiceCode(), strong, text);
      row(table, "Mã lịch hẹn", receipt.appointmentCode(), strong, text);
      row(table, "Cơ sở", receipt.clinicName(), strong, text);
      row(table, "Người nộp", receipt.payerName(), strong, text);
      row(table, "Hình thức", method(receipt.method()), strong, text);
      row(table, "Số tiền", money(receipt.amount()), strong, strong);
      row(table, "Thời gian", TIME.format(receipt.paidAt()), strong, text);
      row(
          table,
          "Người thu",
          receipt.staffName() == null ? "Thanh toán trực tuyến" : receipt.staffName(),
          strong,
          text);
      document.add(table);
      document.close();
      return out.toByteArray();
    } catch (DocumentException e) {
      throw new IllegalStateException("Cannot draw the receipt", e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String method(PaymentMethod method) {
    return switch (method) {
      case CASH -> "Tiền mặt";
      case BANK_CARD -> "Thẻ ngân hàng";
      case BANK_TRANSFER -> "Chuyển khoản";
      case PRIVATE_INSURANCE -> "Bảo hiểm tư nhân";
      case COMPANY_TRANSFER -> "Doanh nghiệp chuyển khoản";
    };
  }

  private static String money(BigDecimal amount) {
    return NumberFormat.getIntegerInstance(Locale.of("vi", "VN")).format(amount) + " đ";
  }

  private static void row(PdfPTable table, String label, String value, Font key, Font font) {
    for (PdfPCell cell :
        new PdfPCell[] {
          new PdfPCell(new Phrase(label, key)), new PdfPCell(new Phrase(value, font))
        }) {
      cell.setBorder(Rectangle.NO_BORDER);
      cell.setPadding(4);
      table.addCell(cell);
    }
  }

  private static BaseFont font(String resource) throws DocumentException, IOException {
    try (InputStream in = ReceiptPdf.class.getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("Missing font " + resource);
      }
      return BaseFont.createFont(
          resource, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, in.readAllBytes(), null);
    }
  }
}
