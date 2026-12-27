package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.TransactionStatus;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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
   * The pending VNPAY payment that has been due longest for a query, locked for the caller. A row
   * another transaction holds is passed over, so a run never waits.
   */
  @Query(
      value =
          """
          select * from payments
          where provider = 'VNPAY' and status = 'PENDING' and next_query_at <= :now
          order by next_query_at
          limit 1
          for no key update skip locked
          """,
      nativeQuery = true)
  Optional<Payment> lockNextDueForQuery(Instant now);

  /**
   * Writes a result that brought no money onto a payment that is still pending: it may fail it,
   * cancel it, or leave it pending with the result's codes. A code or number the result does not
   * carry keeps its recorded value. Returns the number of rows changed: 0 means the payment was
   * decided in the meantime.
   */
  @Modifying
  @Query(
      """
      update Payment p set p.status = :next,
        p.providerResponseCode = coalesce(:responseCode, p.providerResponseCode),
        p.providerTransactionNo = coalesce(:transactionNo, p.providerTransactionNo)
      where p.id = :id and p.status = 'PENDING'
      """)
  int updatePending(Long id, TransactionStatus next, String responseCode, String transactionNo);

  /**
   * Records money that arrived, whichever unpaid status the payment has by now: a failure or a
   * cancellation written a moment ago does not hide it. Returns the number of rows changed: 0 means
   * the payment already succeeded.
   */
  @Modifying
  @Query(
      """
      update Payment p set p.status = 'SUCCEEDED', p.providerResponseCode = :responseCode,
        p.providerTransactionNo = :transactionNo, p.paidAt = :paidAt
      where p.id = :id and p.status in ('PENDING', 'FAILED', 'CANCELLED')
      """)
  int succeed(Long id, String responseCode, String transactionNo, Instant paidAt);

  /** The provider's transaction number as the database holds it now. */
  @Query("select p.providerTransactionNo from Payment p where p.id = :id")
  String transactionNo(Long id);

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

  /**
   * The patient's payments of an appointment that arrived, each with the refunds taken off it.
   * Payments that went through VNPAY come first: their money goes back to the payer's account, the
   * rest is handed back at the desk.
   */
  @Query(
      """
      select new com.se100.clinic.payment.RefundablePayment(p,
        (select coalesce(sum(r.amount), 0) from Refund r
          where r.payment = p and r.status in ('PENDING', 'SUCCEEDED')))
      from Payment p
      where p.invoice.appointmentId = :appointmentId and p.status = 'SUCCEEDED'
        and p.invoice.payer = com.se100.clinic.payment.enums.InvoicePayer.PATIENT
      order by case when p.provider = 'VNPAY' then 0 else 1 end, p.id
      """)
  List<RefundablePayment> receivedWithReturned(Long appointmentId);

  /** Every payment of an appointment whatever its status, oldest first. */
  @Query(
      """
      select p from Payment p join fetch p.invoice i
      where i.appointmentId = :appointmentId
      order by p.id
      """)
  List<Payment> findAllOfAppointment(Long appointmentId);

  boolean existsByInvoiceInAndStatus(Collection<Invoice> invoices, TransactionStatus status);

  /**
   * The payments one company transfer paid for a contract, locked so two cancellations cannot both
   * count them.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
      select p from Payment p
      where p.invoice.contractId = :contractId
        and p.invoice.payer = com.se100.clinic.payment.enums.InvoicePayer.COMPANY
        and p.providerReference = :bankReference and p.provider is null
        and p.status = 'SUCCEEDED'
      order by p.id
      """)
  List<Payment> lockTransfer(Long contractId, String bankReference);

  boolean existsByInvoiceContractIdAndProviderReferenceAndProviderIsNullAndStatus(
      Long contractId, String providerReference, TransactionStatus status);
}
