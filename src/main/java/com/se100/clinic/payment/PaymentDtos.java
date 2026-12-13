package com.se100.clinic.payment;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.se100.clinic.payment.SettlementDtos.Outcome;
import com.se100.clinic.payment.enums.PaymentMethod;
import com.se100.clinic.payment.enums.TransactionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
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

  @Schema(requiredProperties = {"publicId", "appointmentPublicId", "status", "amount"})
  public record PaymentView(
      UUID publicId,
      UUID appointmentPublicId,
      @Schema(description = "Chỉ đổi khi VNPAY xác nhận với máy chủ") TransactionStatus status,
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
      Outcome outcome) {}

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
}
