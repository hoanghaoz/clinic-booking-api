package com.se100.clinic.company;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Element;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.pdf.BaseFont;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;

/** The handover record filed with a contract. It never carries a password. */
final class HandoverPdf {

  record Handover(
      String companyName,
      String taxCode,
      String address,
      String contactName,
      String contractCode,
      LocalDate startsOn,
      LocalDate endsOn,
      String username,
      String email,
      String webUrl,
      LocalDate issuedOn) {}

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  private HandoverPdf() {}

  static byte[] render(Handover handover) {
    try {
      BaseFont regular = font("/fonts/NotoSans-Regular.ttf");
      BaseFont bold = font("/fonts/NotoSans-Bold.ttf");
      Font title = new Font(bold, 15);
      Font heading = new Font(bold, 11);
      Font text = new Font(regular, 10);
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      Document document = new Document(PageSize.A4, 50, 50, 50, 50);
      PdfWriter.getInstance(document, out);
      document.open();

      document.add(centered("BIÊN BẢN BÀN GIAO TÀI KHOẢN", title));
      document.add(centered("Ngày " + DATE.format(handover.issuedOn()), text));

      document.add(section("Doanh nghiệp nhận", heading));
      document.add(new Paragraph("Tên: " + handover.companyName(), text));
      document.add(new Paragraph("Mã số thuế: " + handover.taxCode(), text));
      document.add(new Paragraph("Địa chỉ: " + handover.address(), text));
      if (handover.contactName() != null) {
        document.add(new Paragraph("Người liên hệ: " + handover.contactName(), text));
      }

      document.add(section("Hợp đồng", heading));
      document.add(new Paragraph("Số hợp đồng: " + handover.contractCode(), text));
      document.add(
          new Paragraph(
              "Hiệu lực: "
                  + DATE.format(handover.startsOn())
                  + " đến "
                  + DATE.format(handover.endsOn()),
              text));

      document.add(section("Tài khoản bàn giao", heading));
      document.add(new Paragraph("Tên đăng nhập: " + handover.username(), text));
      document.add(new Paragraph("Email: " + handover.email(), text));
      document.add(new Paragraph("Trang đăng nhập: " + handover.webUrl() + "/login", text));

      document.add(section("Cách đặt mật khẩu", heading));
      document.add(
          new Paragraph(
              "1. Mở "
                  + handover.webUrl()
                  + "/forgot-password (mục Quên mật khẩu).\n"
                  + "2. Nhập email ở trên và lấy mã được gửi đến hộp thư.\n"
                  + "3. Đặt mật khẩu mới rồi đăng nhập.",
              text));
      document.add(
          new Paragraph(
              "Biên bản này không ghi mật khẩu. Bên nhận tự đặt mật khẩu, không chia sẻ tài khoản và"
                  + " báo ngay cho phòng khám khi người phụ trách thay đổi.",
              text));

      PdfPTable signatures = new PdfPTable(2);
      signatures.setWidthPercentage(100);
      signatures.setSpacingBefore(30);
      for (String party : new String[] {"BÊN GIAO", "BÊN NHẬN"}) {
        PdfPCell cell = new PdfPCell(centered(party + "\n(Ký, ghi rõ họ tên)", heading));
        cell.setHorizontalAlignment(Element.ALIGN_CENTER);
        cell.setBorder(0);
        cell.setFixedHeight(100);
        signatures.addCell(cell);
      }
      document.add(signatures);
      document.close();
      return out.toByteArray();
    } catch (DocumentException e) {
      throw new IllegalStateException("Cannot draw the handover record", e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Paragraph centered(String value, Font font) {
    Paragraph paragraph = new Paragraph(value, font);
    paragraph.setAlignment(Element.ALIGN_CENTER);
    return paragraph;
  }

  private static Paragraph section(String value, Font font) {
    Paragraph paragraph = new Paragraph(value, font);
    paragraph.setSpacingBefore(14);
    paragraph.setSpacingAfter(4);
    return paragraph;
  }

  private static BaseFont font(String path) throws IOException, DocumentException {
    try (InputStream in = HandoverPdf.class.getResourceAsStream(path)) {
      if (in == null) {
        throw new IOException("Missing font " + path);
      }
      return BaseFont.createFont(
          path, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, in.readAllBytes(), null);
    }
  }
}
