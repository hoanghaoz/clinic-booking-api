package com.se100.clinic.payment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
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

  /**
   * The VNPAY refund that has been due longest and was never sent, locked for the caller. A row
   * another transaction holds is passed over, so a run never waits.
   */
  @Query(
      value =
          """
          select r.* from refunds r join payments p on p.id = r.payment_id
          where r.status = 'PENDING' and r.requested_at is null and r.next_attempt_at <= :now
            and r.provider = 'VNPAY' and p.status = 'SUCCEEDED'
          order by r.next_attempt_at
          limit 1
          for no key update of r skip locked
          """,
      nativeQuery = true)
  Optional<Refund> lockNextToSend(Instant now);

  /**
   * Gives a claim back after a failure before anything was sent. Only the claim with this request
   * id is released. A null time means no further attempt is made.
   */
  @Modifying
  @Query(
      """
      update Refund r set r.requestedAt = null, r.providerReference = null, r.nextQueryAt = null,
        r.nextAttemptAt = :nextAttemptAt, r.failureNote = :note
      where r.id = :id and r.providerReference = :requestId and r.status = 'PENDING'
      """)
  int releaseClaim(Long id, String requestId, Instant nextAttemptAt, String note);

  /** Records what happened to the request that was sent with this id; the claim stays. */
  @Modifying
  @Query(
      "update Refund r set r.failureNote = :note where r.id = :id and r.providerReference ="
          + " :requestId")
  int note(Long id, String requestId, String note);
}
