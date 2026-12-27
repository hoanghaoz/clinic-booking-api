package com.se100.clinic.payment;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** <b>PUBLIC</b> — what the company module passes on about the invoices a company pays. */
public final class CompanyInvoiceDtos {

  private CompanyInvoiceDtos() {}

  @Schema(requiredProperties = {"publicId", "code", "amount", "issuedAt"})
  public record UnpaidInvoice(UUID publicId, String code, BigDecimal amount, Instant issuedAt) {}

  public record CompanyTransferRequest(
      @NotEmpty(message = "Hãy chọn ít nhất một hóa đơn")
          @Size(max = 500, message = "Mỗi lần ghi nhận tối đa 500 hóa đơn")
          Set<@NotNull(message = "Mã hóa đơn không được để trống") UUID> invoicePublicIds,
      @NotNull(message = "Hãy nhập số tiền đã nhận")
          @Positive(message = "Số tiền phải lớn hơn 0")
          @Schema(description = "Phải đúng bằng tổng các hóa đơn đã chọn")
          BigDecimal amount,
      @NotBlank(message = "Hãy nhập mã giao dịch ngân hàng")
          @Size(max = 150, message = "Mã giao dịch tối đa 150 ký tự")
          String bankReference) {}

  public record CancelTransferRequest(
      @NotBlank(message = "Hãy nhập mã giao dịch ngân hàng")
          @Size(max = 150, message = "Mã giao dịch tối đa 150 ký tự")
          String bankReference,
      @NotBlank(message = "Hãy nhập lý do hủy") @Size(max = 500, message = "Lý do tối đa 500 ký tự")
          String reason) {}

  @Schema(requiredProperties = {"amount", "receiptCodes"})
  public record CompanyTransfer(
      BigDecimal amount,
      @Schema(description = "Mã phiếu thu, mỗi hóa đơn một mã") List<String> receiptCodes) {}
}
