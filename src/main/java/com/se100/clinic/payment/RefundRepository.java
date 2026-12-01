package com.se100.clinic.payment;

import java.math.BigDecimal;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface RefundRepository extends JpaRepository<Refund, Long> {

  /** The part of the received deposit that was returned or is waiting to be returned. */
  @Query(
      """
      select coalesce(sum(r.amount), 0) from Refund r
      where r.payment.invoice.appointmentId = :appointmentId and r.payment.kind = 'DEPOSIT'
        and r.payment.status = 'SUCCEEDED' and r.status in ('PENDING', 'SUCCEEDED')
      """)
  BigDecimal returnedDeposit(Long appointmentId);

  Optional<Refund> findFirstByPaymentIdOrderByIdDesc(Long paymentId);
}
