package com.se100.clinic.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.se100.clinic.payment.SettlementDtos.Outcome;
import com.se100.clinic.payment.enums.InvoiceItemType;
import com.se100.clinic.payment.enums.InvoiceKind;
import com.se100.clinic.payment.enums.InvoicePayer;
import com.se100.clinic.payment.enums.InvoiceStatus;
import com.se100.clinic.payment.enums.PaymentKind;
import com.se100.clinic.payment.enums.PaymentMethod;
import com.se100.clinic.payment.enums.RefundReason;
import com.se100.clinic.payment.enums.TransactionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class PaymentDtos {
  private PaymentDtos() {}

  public record StartRequest(@NotNull UUID appointmentPublicId) {}

  @Schema(requiredProperties = {"paymentPublicId", "paymentUrl", "amount", "expiresAt"})
  public record StartedPayment(
      UUID paymentPublicId,
      @Schema(description = "Trang thanh toán VNPAY để chuyển trình duyệt tới") String paymentUrl,
      @Schema(description = "Số tiền cọc còn phải trả, đơn vị đồng") BigDecimal amount,
      @Schema(description = "Hạn của trang thanh toán") Instant expiresAt) {}

  @Schema(
      requiredProperties = {
        "paymentPublicId",
        "qrUrl",
        "bank",
        "accountNumber",
        "transferContent",
        "amount",
        "expiresAt"
      })
  public record StartedTransfer(
      UUID paymentPublicId,
      @Schema(description = "Ảnh VietQR đã điền sẵn số tài khoản, số tiền và nội dung")
          String qrUrl,
      @Schema(description = "Ngân hàng nhận tiền") String bank,
      @Schema(description = "Số tài khoản nhận tiền") String accountNumber,
      @Schema(description = "Nội dung chuyển khoản, phải giữ nguyên") String transferContent,
      @Schema(description = "Số tiền cọc còn phải trả, đơn vị đồng") BigDecimal amount,
      @Schema(description = "Hạn chuyển khoản") Instant expiresAt) {}

  @Schema(requiredProperties = {"publicId", "appointmentPublicId", "status", "amount"})
  public record PaymentView(
      UUID publicId,
      UUID appointmentPublicId,
      @Schema(description = "Chỉ đổi khi cổng thanh toán xác nhận với máy chủ")
          TransactionStatus status,
      BigDecimal amount,
      Instant expiresAt,
      Instant paidAt,
      @Schema(description = "Yêu cầu hoàn tiền mới nhất, null khi không có") RefundView refund) {}

  /**
   * What the page the browser comes back to may show. It needs no login, so it names the payment
   * and nothing about the patient or the visit.
   */
  @Schema(requiredProperties = {"paymentPublicId", "status", "amount"})
  public record ReturnView(
      UUID paymentPublicId,
      @Schema(description = "Trạng thái máy chủ đã ghi, không lấy từ tham số trên địa chỉ")
          TransactionStatus status,
      BigDecimal amount,
      @Schema(description = "Yêu cầu hoàn tiền mới nhất, null khi không có") RefundView refund) {}

  @Schema(requiredProperties = {"status", "amount"})
  public record RefundView(TransactionStatus status, BigDecimal amount, Instant refundedAt) {}

  /** The answer VNPAY expects to its notification. The messages are those of VNPAY's samples. */
  public record IpnResponse(
      @JsonProperty("RspCode") String rspCode, @JsonProperty("Message") String message) {
    static final IpnResponse CONFIRMED = new IpnResponse("00", "Confirm Success");
    static final IpnResponse ORDER_NOT_FOUND = new IpnResponse("01", "Order not found");
    static final IpnResponse ALREADY_CONFIRMED = new IpnResponse("02", "Order already confirmed");
    static final IpnResponse INVALID_AMOUNT = new IpnResponse("04", "invalid amount");
    static final IpnResponse INVALID_SIGNATURE = new IpnResponse("97", "Invalid signature");
    static final IpnResponse UNKNOWN_ERROR = new IpnResponse("99", "Unknow error");
  }

  @Schema(
      requiredProperties = {
        "baseFee",
        "additionalFees",
        "totalFee",
        "collected",
        "amountDue",
        "amountToReturn",
        "outcome"
      })
  public record CounterSettlement(
      @Schema(description = "Giá chốt lúc đặt lịch, đơn vị đồng") BigDecimal baseFee,
      @Schema(description = "Phí các dịch vụ phát sinh khi khám") BigDecimal additionalFees,
      BigDecimal totalFee,
      @Schema(description = "Tiền đã thu, trừ phần đã hoàn hoặc đang hoàn") BigDecimal collected,
      @Schema(description = "Số bệnh nhân còn phải trả") BigDecimal amountDue,
      @Schema(description = "Số phòng khám phải trả lại") BigDecimal amountToReturn,
      Outcome outcome,
      @Schema(description = "Khoản quầy thu được ngay bây giờ, null khi không có gì để thu")
          CollectNow collectNow) {}

  @Schema(requiredProperties = {"kind", "amount"})
  public record CollectNow(
      @Schema(description = "DEPOSIT: thu cọc trước khi tiếp nhận. SETTLEMENT: thu số còn lại")
          PaymentKind kind,
      BigDecimal amount) {}

  public record CollectRequest(
      @NotNull(message = "Hãy chọn hình thức thanh toán")
          @Schema(description = "CASH, BANK_CARD, BANK_TRANSFER hoặc PRIVATE_INSURANCE")
          PaymentMethod method,
      @NotNull(message = "Hãy nhập số tiền đã nhận")
          @Positive(message = "Số tiền phải lớn hơn 0")
          @Schema(description = "Phải đúng bằng collectNow.amount")
          BigDecimal amount) {}

  public record CancelRequest(
      @NotBlank(message = "Hãy nhập lý do hủy") @Size(max = 500, message = "Lý do tối đa 500 ký tự")
          String reason) {}

  @Schema(
      requiredProperties = {
        "paymentPublicId",
        "receiptCode",
        "invoiceCode",
        "kind",
        "method",
        "amount",
        "paidAt"
      })
  public record Receipt(
      UUID paymentPublicId,
      @Schema(description = "Mã phiếu thu") String receiptCode,
      String invoiceCode,
      PaymentKind kind,
      PaymentMethod method,
      BigDecimal amount,
      Instant paidAt) {}

  @Schema(requiredProperties = {"method", "amount", "status"})
  public record RefundedPart(
      @Schema(description = "Cách bệnh nhân đã trả khoản này") PaymentMethod method,
      BigDecimal amount,
      @Schema(
              description =
                  "SUCCEEDED: đã trả xong tại quầy. PENDING: đang hoàn qua VNPAY, theo dõi ở"
                      + " lần thanh toán")
          TransactionStatus status) {}

  @Schema(requiredProperties = {"amount", "parts"})
  public record OverpaymentRefundView(
      @Schema(description = "Tổng số tiền đã ghi hoàn") BigDecimal amount,
      List<RefundedPart> parts) {}

  @Schema(requiredProperties = {"invoices", "payments", "refunds"})
  public record Ledger(
      @Schema(description = "Hóa đơn của lịch hẹn: hóa đơn chính rồi các hóa đơn điều chỉnh")
          List<LedgerInvoice> invoices,
      @Schema(description = "Mọi lần thu, kể cả chưa thành công") List<LedgerPayment> payments,
      @Schema(description = "Mọi lần hoàn, kể cả đang chờ hoặc thất bại")
          List<LedgerRefund> refunds) {}

  @Schema(
      requiredProperties = {"publicId", "code", "kind", "payer", "status", "totalAmount", "lines"})
  public record LedgerInvoice(
      UUID publicId,
      String code,
      InvoiceKind kind,
      @Schema(description = "PATIENT: bệnh nhân trả, COMPANY: doanh nghiệp trả theo hợp đồng")
          InvoicePayer payer,
      @Schema(description = "Mã hóa đơn được điều chỉnh, null khi là hóa đơn chính")
          String adjustsInvoiceCode,
      @Schema(description = "DRAFT chưa phát hành, ISSUED đã phát hành và không sửa nữa")
          InvoiceStatus status,
      BigDecimal totalAmount,
      Instant issuedAt,
      List<LedgerLine> lines) {}

  @Schema(requiredProperties = {"type", "description", "quantity", "unitPrice", "lineTotal"})
  public record LedgerLine(
      InvoiceItemType type,
      String description,
      BigDecimal quantity,
      BigDecimal unitPrice,
      BigDecimal lineTotal,
      @Schema(description = "Dòng đã hủy, không tính vào số phải trả") boolean voided) {}

  @Schema(requiredProperties = {"publicId", "receiptCode", "invoiceCode", "kind", "method"})
  public record LedgerPayment(
      UUID publicId,
      String receiptCode,
      String invoiceCode,
      PaymentKind kind,
      PaymentMethod method,
      BigDecimal amount,
      TransactionStatus status,
      Instant paidAt,
      @Schema(description = "Khoản thu tại quầy có thể hủy nếu ghi nhầm") boolean cancellable,
      @Schema(description = "Lý do hủy, null nếu chưa bị hủy tay") String cancelReason) {}

  @Schema(requiredProperties = {"publicId", "code", "receiptCode", "reason", "amount"})
  public record LedgerRefund(
      UUID publicId,
      String code,
      @Schema(description = "Phiếu thu của khoản được hoàn") String receiptCode,
      RefundReason reason,
      BigDecimal amount,
      TransactionStatus status,
      Instant refundedAt,
      @Schema(description = "Nhân viên phải trả tay và xác nhận bằng nút riêng")
          boolean confirmable) {}
}
