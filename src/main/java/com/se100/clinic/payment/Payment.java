package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.PaymentKind;
import com.se100.clinic.payment.enums.PaymentMethod;
import com.se100.clinic.payment.enums.TransactionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(
    name = "payments",
    uniqueConstraints =
        @UniqueConstraint(
            name = "uq_payments_provider_reference",
            columnNames = {"provider", "provider_reference"}),
    indexes = @Index(name = "idx_payments_invoice_status", columnList = "invoice_id, status"))
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class Payment {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "public_id", nullable = false, unique = true)
  private UUID publicId = UUID.randomUUID();

  @Column(name = "receipt_code", nullable = false, unique = true, length = 50)
  private String receiptCode;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "invoice_id", nullable = false)
  private Invoice invoice;

  @Enumerated(EnumType.STRING)
  @Column(name = "kind", nullable = false)
  private PaymentKind kind;

  @Enumerated(EnumType.STRING)
  @Column(name = "method", nullable = false)
  private PaymentMethod method;

  @Column(name = "amount", nullable = false, precision = 15, scale = 2)
  private BigDecimal amount;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  @ColumnDefault("'PENDING'")
  private TransactionStatus status = TransactionStatus.PENDING;

  @Column(name = "provider", length = 80)
  private String provider;

  @Column(name = "provider_reference", length = 150)
  private String providerReference;

  @Column(name = "idempotency_key", nullable = false, unique = true, length = 150)
  private String idempotencyKey;

  @Column(name = "received_by_staff_id")
  private Long receivedByStaffId;

  @Column(name = "paid_at", columnDefinition = "timestamptz")
  private Instant paidAt;

  /** The account that recorded this by hand, when it is not desk staff. */
  @Column(name = "recorded_by_user_id")
  private Long recordedByUserId;

  @Column(name = "cancelled_at", columnDefinition = "timestamptz")
  private Instant cancelledAt;

  @Column(name = "cancelled_by_user_id")
  private Long cancelledByUserId;

  @Column(name = "cancel_reason", columnDefinition = "text")
  private String cancelReason;

  /** The exact text sent as {@code vnp_CreateDate}; the query and refund APIs need it again. */
  @Column(name = "vnp_create_date", length = 14, updatable = false)
  private String vnpCreateDate;

  /** When the payment page closes. */
  @Column(name = "expires_at", columnDefinition = "timestamptz")
  private Instant expiresAt;

  @Column(name = "provider_transaction_no", length = 20)
  private String providerTransactionNo;

  @Column(name = "provider_response_code", length = 10)
  private String providerResponseCode;

  @Column(name = "query_attempts", nullable = false)
  @ColumnDefault("0")
  private int queryAttempts;

  @Column(name = "next_query_at", columnDefinition = "timestamptz")
  private Instant nextQueryAt;

  @CreationTimestamp
  @Column(
      name = "created_at",
      nullable = false,
      updatable = false,
      columnDefinition = "timestamptz")
  private Instant createdAt;

  /** Money a staff member recorded at the desk; a gateway's payment is never one. */
  boolean takenAtDesk() {
    return provider == null && receivedByStaffId != null;
  }

  /** Cancels money recorded by mistake. The row stays, with who did it and why. */
  void cancel(Long userId, String reason, Instant at) {
    if (status != TransactionStatus.SUCCEEDED || provider != null) {
      throw new IllegalStateException("Only money recorded by hand can be cancelled");
    }
    status = TransactionStatus.CANCELLED;
    cancelledByUserId = userId;
    cancelReason = reason;
    cancelledAt = at;
  }

  /** Whether {@code sent}, an amount as VNPAY writes it (times 100), is this payment's amount. */
  boolean matchesVnpayAmount(String sent) {
    return sent != null
        && sent.matches("[0-9]{1,18}")
        && new BigDecimal(sent).compareTo(amount.movePointRight(2)) == 0;
  }
}
