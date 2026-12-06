package com.se100.clinic.payment;

import com.se100.clinic.payment.enums.InvoiceStatus;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface InvoiceRepository extends JpaRepository<Invoice, Long> {

  Optional<Invoice> findFirstByAppointmentIdAndStatusNotOrderById(
      Long appointmentId, InvoiceStatus status);

  /** The invoice still open for new lines; an ISSUED invoice is never changed. */
  Optional<Invoice> findFirstByAppointmentIdAndStatusOrderById(
      Long appointmentId, InvoiceStatus status);
}
