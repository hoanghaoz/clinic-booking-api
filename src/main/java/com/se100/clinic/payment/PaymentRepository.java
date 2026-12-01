package com.se100.clinic.payment;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface PaymentRepository extends JpaRepository<Payment, Long> {

  Optional<Payment> findByPublicId(UUID publicId);

  /** Deposit money that arrived for an appointment, before any refund is taken off. */
  @Query(
      """
      select coalesce(sum(p.amount), 0) from Payment p
      where p.invoice.appointmentId = :appointmentId and p.kind = 'DEPOSIT'
        and p.status = 'SUCCEEDED'
      """)
  BigDecimal receivedDeposit(Long appointmentId);
}
