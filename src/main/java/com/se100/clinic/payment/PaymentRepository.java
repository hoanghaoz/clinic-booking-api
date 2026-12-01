package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface PaymentRepository extends JpaRepository<Payment, Long> {

  Optional<Payment> findByPublicId(UUID publicId);

  Optional<Payment> findByProviderAndProviderReference(String provider, String providerReference);

  /**
   * Moves a payment on only if it still has the expected status. Returns the number of rows
   * changed: 0 means another caller got there first.
   */
  @Modifying
  @Query(
      """
      update Payment p set p.status = :next, p.providerResponseCode = :responseCode,
        p.providerTransactionNo = :transactionNo, p.paidAt = :paidAt
      where p.id = :id and p.status = :expected
      """)
  int move(
      Long id,
      TransactionStatus expected,
      TransactionStatus next,
      String responseCode,
      String transactionNo,
      Instant paidAt);

  /** Deposit money that arrived for an appointment, before any refund is taken off. */
  @Query(
      """
      select coalesce(sum(p.amount), 0) from Payment p
      where p.invoice.appointmentId = :appointmentId and p.kind = 'DEPOSIT'
        and p.status = 'SUCCEEDED'
      """)
  BigDecimal receivedDeposit(Long appointmentId);
}
