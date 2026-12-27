package com.se100.clinic.examination;

import com.se100.clinic.appointment.AppointmentVisitService;
import com.se100.clinic.examination.ExaminationDtos.CloseCheck;
import com.se100.clinic.examination.ExaminationDtos.CloseResponse;
import com.se100.clinic.examination.ExaminationDtos.MissingItem;
import com.se100.clinic.examination.ExaminationDtos.SettlementView;
import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.payment.InvoiceIssueService;
import com.se100.clinic.payment.SettlementDtos.Outcome;
import com.se100.clinic.payment.SettlementDtos.Settlement;
import com.se100.clinic.payment.SettlementService;
import com.se100.clinic.shared.error.BusinessException;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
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
  private final ClinicalRepository clinical;
  private final ExaminationReadRepository reads;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  /** The final amount of the visit so far; also readable after the visit is closed. */
  @Transactional(readOnly = true)
  public SettlementView settlement(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    return view(settlements.settle(visit.getAppointmentId()));
  }

  /** What stops the doctor from closing the visit, without changing anything (EXAM-09). */
  @Transactional(readOnly = true)
  public CloseCheck closeCheck(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    VisitAccess.requireOpen(visit);
    List<MissingItem> missing = missing(visit, settlements.settle(visit.getAppointmentId()));
    return new CloseCheck(missing.isEmpty(), missing);
  }

  private List<MissingItem> missing(MedicalVisit visit, Settlement settlement) {
    List<MissingItem> missing = new ArrayList<>();
    List<String> pending = clinical.pendingOrderNames(visit.getId());
    if (!pending.isEmpty()) {
      missing.add(
          new MissingItem(
              "ORDERS_PENDING", "Còn chỉ định chưa có kết quả đã duyệt và chưa hoãn", pending));
    }
    if (clinical.documents(visit.getId()).summaryStatus() != MedicalDocumentStatus.ISSUED) {
      missing.add(
          new MissingItem(
              "SUMMARY_NOT_ISSUED", "Chưa phát hành phiếu kết quả và tư vấn", List.of()));
    }
    if (settlement.outcome() == Outcome.DUE) {
      missing.add(
          new MissingItem(
              "UNSETTLED",
              "Còn phải thu "
                  + NumberFormat.getIntegerInstance(Locale.of("vi", "VN"))
                      .format(settlement.amountDue())
                  + " đ",
              List.of()));
    }
    return missing;
  }

  private static String summary(List<MissingItem> missing) {
    return String.join("; ", missing.stream().map(MissingItem::message).toList());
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
    List<MissingItem> missing = missing(visit, settlement);
    if (!missing.isEmpty()) {
      throw new BusinessException(
          ExaminationErrorCode.VISIT_NOT_READY,
          "Chưa thể đóng hồ sơ khám: " + summary(missing),
          List.of(),
          Map.of("missing", missing));
    }

    Instant now = clock.instant();
    visit.complete(now);
    visits.save(visit);
    appointments.complete(visit.getAppointmentId());
    // From here the charges are fixed: a later change goes on an adjustment invoice.
    invoiceIssuer.issueForVisit(visit.getAppointmentId());
    var where = reads.doctorClinic(visit.getId()).orElseThrow();
    events.publishEvent(
        new VisitCompleted(
            visit.getId(),
            visit.getPublicId(),
            visit.getAppointmentId(),
            visit.getPatientId(),
            where.doctorId(),
            where.clinicId(),
            now));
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
