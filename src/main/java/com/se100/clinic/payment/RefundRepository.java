package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.TransactionStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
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

  /** VNPAY refunds that have not been sent yet. */
  @Query(
      """
      select count(r) from Refund r
      where r.provider = 'VNPAY' and r.status = 'PENDING' and r.requestedAt is null
        and r.payment.status = 'SUCCEEDED'
      """)
  long countWaitingToBeSent();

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

  /**
   * The VNPAY refund whose outcome has been due longest, locked for the caller. A row another
   * transaction holds is passed over, so a run never waits.
   */
  @Query(
      value =
          """
          select * from refunds
          where provider = 'VNPAY' and status = 'PENDING' and requested_at is not null
            and next_query_at <= :now
          order by next_query_at
          limit 1
          for no key update skip locked
          """,
      nativeQuery = true)
  Optional<Refund> lockNextDueForQuery(Instant now);

  /** Writes the outcome VNPAY reported, unless the refund has been settled in the meantime. */
  @Modifying
  @Query(
      """
      update Refund r set r.status = :status, r.refundedAt = :refundedAt, r.nextQueryAt = null,
        r.failureNote = :note
      where r.id = :id and r.status = 'PENDING'
      """)
  int settle(Long id, TransactionStatus status, Instant refundedAt, String note);

  /** Every refund taken off a payment of an appointment, oldest first. */
  @Query(
      """
      select r from Refund r join fetch r.payment p join fetch p.invoice i
      where i.appointmentId = :appointmentId
      order by r.id
      """)
  List<Refund> findAllOfAppointment(Long appointmentId);

  /** A refund of this appointment, empty when the refund belongs to another one. */
  @Query(
      """
      select r from Refund r join fetch r.payment p
      where r.publicId = :publicId and p.invoice.appointmentId = :appointmentId
      """)
  Optional<Refund> findOfAppointment(UUID publicId, Long appointmentId);

  /**
   * Records money a staff member gave back. Returns 0 when the refund is no longer waiting for
   * that, so two confirmations record it once.
   */
  @Modifying(flushAutomatically = true, clearAutomatically = true)
  @Query(
      """
      update Refund r set r.status = 'SUCCEEDED', r.refundedAt = :at,
        r.processedByStaffId = :staffId
      where r.id = :id and r.status = 'PENDING' and (r.provider is null or r.provider <> 'VNPAY')
      """)
  int confirmHandedBack(Long id, Long staffId, Instant at);

  boolean existsByPaymentIdAndStatusIn(Long paymentId, Collection<TransactionStatus> statuses);
}
