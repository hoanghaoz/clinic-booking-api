package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface PaymentRepository extends JpaRepository<Payment, Long> {

  Optional<Payment> findByPublicId(UUID publicId);

  Optional<Payment> findByProviderAndProviderReference(String provider, String providerReference);

  /** The payment a VNPAY call is about: none when the call names another merchant's terminal. */
  default Optional<Payment> findForCallback(Map<String, String> params, String tmnCode) {
    return Optional.ofNullable(params.get("vnp_TxnRef"))
        .filter(reference -> tmnCode.equals(params.get("vnp_TmnCode")))
        .flatMap(
            reference -> findByProviderAndProviderReference(PaymentService.PROVIDER, reference));
  }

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

  /** The received deposits of an appointment that have no refund waiting or done. */
  @Query(
      """
      select p from Payment p
      where p.invoice.appointmentId = :appointmentId and p.kind = 'DEPOSIT'
        and p.status = 'SUCCEEDED'
        and not exists (select r.id from Refund r
          where r.payment = p and r.status in ('PENDING', 'SUCCEEDED'))
      """)
  List<Payment> keptDeposits(Long appointmentId);

  /** Deposit money that arrived for an appointment, before any refund is taken off. */
  @Query(
      """
      select coalesce(sum(p.amount), 0) from Payment p
      where p.invoice.appointmentId = :appointmentId and p.kind = 'DEPOSIT'
        and p.status = 'SUCCEEDED'
      """)
  BigDecimal receivedDeposit(Long appointmentId);
}
