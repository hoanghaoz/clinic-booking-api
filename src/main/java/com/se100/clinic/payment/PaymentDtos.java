package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.TransactionStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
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

  @Schema(requiredProperties = {"status", "amount"})
  public record RefundView(TransactionStatus status, BigDecimal amount, Instant refundedAt) {}
}
