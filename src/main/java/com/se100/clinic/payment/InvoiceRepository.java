package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.InvoiceKind;
import com.se100.clinic.payment.enums.InvoicePayer;
import com.se100.clinic.payment.enums.InvoiceStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface InvoiceRepository extends JpaRepository<Invoice, Long> {

  /** The payer's invoice of the visit itself, whatever state it is in short of voided. */
  Optional<Invoice> findFirstByAppointmentIdAndPayerAndKindAndStatusNotOrderById(
      Long appointmentId, InvoicePayer payer, InvoiceKind kind, InvoiceStatus status);

  /** The invoice still open for new lines; an ISSUED invoice is never changed. */
  Optional<Invoice> findFirstByAppointmentIdAndStatusOrderById(
      Long appointmentId, InvoiceStatus status);

  List<Invoice> findByAppointmentIdAndStatusOrderById(Long appointmentId, InvoiceStatus status);

  List<Invoice> findByAppointmentIdOrderById(Long appointmentId);
}
