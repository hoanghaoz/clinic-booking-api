package com.se100.clinic.payment;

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
  private final Clock clock;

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
