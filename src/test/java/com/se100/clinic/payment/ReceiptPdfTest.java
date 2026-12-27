package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.payment.enums.PaymentMethod;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class ReceiptPdfTest {

  @Test
  void render_shouldPrintTheReceiptWithVietnameseText() throws IOException {
    byte[] pdf =
        ReceiptPdf.render(
            new ReceiptPdf.Receipt(
                "PT-ABC",
                "HD-XYZ",
                "AP-123",
                "Cơ sở Quận 1",
                "Nguyễn Thị Đào",
                PaymentMethod.CASH,
                new BigDecimal("1250000.00"),
                Instant.parse("2026-12-27T02:15:00Z"),
                "Trần Văn Lễ"));

    try (var document = Loader.loadPDF(pdf)) {
      String text = new PDFTextStripper().getText(document);
      assertThat(text)
          .contains(
              "PHIẾU THU",
              "PT-ABC",
              "HD-XYZ",
              "AP-123",
              "Cơ sở Quận 1",
              "Nguyễn Thị Đào",
              "Tiền mặt",
              "1.250.000 đ",
              "09:15 27/12/2026",
              "Trần Văn Lễ");
    }
  }
}
