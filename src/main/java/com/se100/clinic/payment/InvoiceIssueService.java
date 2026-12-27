package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.appointment.AppointmentDepositService.VisitCharge;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.payment.enums.InvoiceStatus;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>PUBLIC</b> — turns the draft invoices of an appointment into issued ones. The examination flow
 * calls it when a visit is closed, so what the patient was charged is fixed from then on: later
 * changes become adjustment invoices instead of edits.
 */
@Service
@RequiredArgsConstructor
public class InvoiceIssueService {

  private final InvoiceRepository invoices;
  private final PatientInvoices patientInvoices;
  private final AppointmentDepositService appointments;
  private final PatientBookingService patients;
  private final Clock clock;

  /**
   * Issues the invoices of a visit that is being closed. The patient's invoice is created, or given
   * the price of the visit, first: a visit that took no deposit has no invoice yet.
   */
  @Transactional
  public void issueForVisit(Long appointmentId) {
    VisitCharge charge = appointments.chargeOf(appointmentId);
    if (charge.price().signum() > 0) {
      patientInvoices.ensureFor(
          appointmentId, charge.price(), () -> patients.fullName(charge.patientId()));
    }
    issueAll(appointmentId);
  }

  /**
   * Issues every draft invoice of the appointment, the invoice of the visit before its adjustments.
   * Joins the caller's transaction. Calling it again changes nothing, and an appointment with no
   * invoice has nothing to issue.
   */
  @Transactional
  public void issueAll(Long appointmentId) {
    List<Invoice> drafts =
        invoices.findByAppointmentIdAndStatusOrderById(appointmentId, InvoiceStatus.DRAFT);
    for (Invoice draft : drafts) {
      draft.issue(clock.instant());
    }
    invoices.saveAll(drafts);
  }
}
