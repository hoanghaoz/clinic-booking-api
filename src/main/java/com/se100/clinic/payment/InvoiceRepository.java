package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.InvoiceKind;
import com.se100.clinic.payment.enums.InvoicePayer;
import com.se100.clinic.payment.enums.InvoiceStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface InvoiceRepository extends JpaRepository<Invoice, Long> {

  /** The payer's invoice of the visit itself, whatever state it is in short of voided. */
  Optional<Invoice> findFirstByAppointmentIdAndPayerAndKindAndStatusNotOrderById(
      Long appointmentId, InvoicePayer payer, InvoiceKind kind, InvoiceStatus status);

  /** The invoice still open for new lines; an ISSUED invoice is never changed. */
  Optional<Invoice> findFirstByAppointmentIdAndStatusOrderById(
      Long appointmentId, InvoiceStatus status);

  List<Invoice> findByAppointmentIdAndStatusOrderById(Long appointmentId, InvoiceStatus status);

  List<Invoice> findByAppointmentIdOrderById(Long appointmentId);

  /** Issued invoices of a contract that the company has not paid, oldest first. */
  @Query(
      """
      select i from Invoice i
      where i.contractId = :contractId
        and i.payer = com.se100.clinic.payment.enums.InvoicePayer.COMPANY
        and i.status = com.se100.clinic.payment.enums.InvoiceStatus.ISSUED
        and not exists (select p.id from Payment p where p.invoice = i and p.status = 'SUCCEEDED')
      order by i.id
      """)
  Page<Invoice> findUnpaidOfContract(Long contractId, Pageable pageable);

  /**
   * The issued company invoices of a contract among these, locked so two confirmations cannot both
   * record money for one. Ordered by id, so two callers never wait for each other in a circle.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
      select i from Invoice i
      where i.publicId in :publicIds and i.contractId = :contractId
        and i.payer = com.se100.clinic.payment.enums.InvoicePayer.COMPANY
        and i.status = com.se100.clinic.payment.enums.InvoiceStatus.ISSUED
      order by i.id
      """)
  List<Invoice> lockOfContract(Long contractId, Collection<UUID> publicIds);
}
