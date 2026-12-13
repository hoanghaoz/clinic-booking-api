package com.se100.clinic.examination;

import com.se100.clinic.appointment.AppointmentVisitService;
import com.se100.clinic.examination.ExaminationDtos.CloseResponse;
import com.se100.clinic.examination.ExaminationDtos.SettlementView;
import com.se100.clinic.payment.InvoiceIssueService;
import com.se100.clinic.payment.SettlementDtos.Outcome;
import com.se100.clinic.payment.SettlementDtos.Settlement;
import com.se100.clinic.payment.SettlementService;
import com.se100.clinic.shared.error.ConflictException;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The end of a visit (EXAM-09): the doctor reads what the visit costs and closes the record. A
 * visit is not closed while the patient still owes money; when the clinic holds more than the total
 * it closes and the excess is reported, because giving it back is the counter's job.
 */
@Service
@RequiredArgsConstructor
public class VisitClosingService {

  private final VisitAccess access;
  private final MedicalVisitRepository visits;
  private final SettlementService settlements;
  private final InvoiceIssueService invoiceIssuer;
  private final AppointmentVisitService appointments;
  private final Clock clock;

  /** The final amount of the visit so far; also readable after the visit is closed. */
  @Transactional(readOnly = true)
  public SettlementView settlement(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    return view(settlements.settle(visit.getAppointmentId()));
  }

  /**
   * Closes the visit, completes its appointment and issues its invoices. The visit row is locked
   * first: ordering one more service takes the same lock, so no fee is added between the settlement
   * check and the close.
   */
  @Transactional
  public CloseResponse close(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit = access.requireOwnedForUpdate(visitPublicId, doctorId);
    VisitAccess.requireOpen(visit);

    Settlement settlement = settlements.settle(visit.getAppointmentId());
    if (settlement.outcome() == Outcome.DUE) {
      throw new ConflictException(
          ExaminationErrorCode.VISIT_UNSETTLED,
          "Còn phải thu "
              + NumberFormat.getIntegerInstance(Locale.of("vi", "VN"))
                  .format(settlement.amountDue())
              + " đ trước khi đóng hồ sơ khám");
    }

    Instant now = clock.instant();
    visit.complete(now);
    visits.save(visit);
    appointments.complete(visit.getAppointmentId());
    // From here the charges are fixed: a later change goes on an adjustment invoice.
    invoiceIssuer.issueAll(visit.getAppointmentId());
    return new CloseResponse(visit.getStatus(), now, view(settlement));
  }

  private static SettlementView view(Settlement settlement) {
    return new SettlementView(
        settlement.baseFee(),
        settlement.additionalFees(),
        settlement.totalFee(),
        settlement.collected(),
        settlement.amountDue(),
        settlement.amountToReturn(),
        settlement.outcome());
  }
}
