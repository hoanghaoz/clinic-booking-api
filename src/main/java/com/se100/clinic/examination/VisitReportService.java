package com.se100.clinic.examination;

import com.se100.clinic.appointment.AppointmentFollowupService;
import com.se100.clinic.examination.ClinicalDtos.OrderDetail;
import com.se100.clinic.examination.ClinicalDtos.OrderResult;
import com.se100.clinic.examination.ClinicalRepository.VisitDocuments;
import com.se100.clinic.examination.ExaminationReadRepository.VisitContext;
import com.se100.clinic.examination.PatientVisitDtos.MyVisit;
import com.se100.clinic.examination.VisitReportPdf.Report;
import com.se100.clinic.examination.VisitReportPdf.ResultLine;
import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.examination.enums.MedicalOrderStatus;
import com.se100.clinic.examination.enums.MedicalResultStatus;
import com.se100.clinic.examination.enums.MedicalVisitStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The printable report of a visit (EXAM-10) for the doctor in charge and the clinic's staff. It
 * holds what the patient may read — released results, issued summary and prescription — so a draft
 * never leaves the clinic on paper.
 */
@Service
@RequiredArgsConstructor
class VisitReportService {

  /** The PDF with the file name it should be saved under. */
  record Pdf(String fileName, byte[] content) {}

  private final VisitAccess access;
  private final MedicalVisitRepository visits;
  private final ExaminationReadRepository reads;
  private final ClinicalRepository clinical;
  private final AppointmentFollowupService followups;

  /** Exactly one of {@code doctorId} and {@code staffId} is set: the caller's role decides. */
  @Transactional(readOnly = true)
  public Pdf report(UUID visitPublicId, Long doctorId, Long staffId) {
    MedicalVisit visit;
    if (doctorId != null) {
      visit = access.requireOwned(visitPublicId, doctorId);
    } else {
      visit =
          visits
              .findByPublicId(visitPublicId)
              .orElseThrow(
                  () ->
                      new NotFoundException(
                          ExaminationErrorCode.VISIT_NOT_FOUND, "Không tìm thấy lượt khám"));
      if (!reads.staffWorksAtVisitClinic(staffId, visit.getId())) {
        throw new BusinessException(
            ExaminationErrorCode.REPORT_NOT_PERMITTED,
            "Bạn không làm việc tại cơ sở của lượt khám");
      }
    }
    VisitContext context = reads.context(visit.getId()).orElseThrow();
    MyVisit summary = reads.myVisits(List.of(visit.getId())).get(visit.getId());
    VisitDocuments documents = clinical.documents(visit.getId());
    boolean summaryIssued = documents.summaryStatus() == MedicalDocumentStatus.ISSUED;
    boolean prescriptionIssued = documents.prescriptionStatus() == MedicalDocumentStatus.ISSUED;
    List<ResultLine> results =
        clinical.orderDetails(visit.getId()).stream()
            .filter(order -> order.status() != MedicalOrderStatus.CANCELLED)
            .filter(VisitReportService::released)
            .map(VisitReportService::line)
            .toList();
    Report report =
        new Report(
            visit.getCode(),
            visit.getStatus() == MedicalVisitStatus.COMPLETED,
            visit.getReceivedAt(),
            visit.getCompletedAt(),
            context.patient().fullName(),
            context.patient().dateOfBirth(),
            context.patient().gender(),
            context.patient().phone(),
            summary.doctorName(),
            summary.clinicName(),
            summary.packageName() != null ? summary.packageName() : summary.serviceName(),
            results,
            summaryIssued ? documents.finalDiagnosis() : null,
            summaryIssued ? documents.conclusion() : null,
            prescriptionIssued ? documents.prescription() : List.of(),
            followups.find(visit.getId()).map(FollowupService::view).orElse(null));
    String safeCode = visit.getCode().replaceAll("[^A-Za-z0-9_-]", "-");
    return new Pdf("phieu-ket-qua-" + safeCode + ".pdf", VisitReportPdf.render(report));
  }

  private static boolean released(OrderDetail order) {
    return order.result() != null && order.result().status() == MedicalResultStatus.RELEASED;
  }

  private static ResultLine line(OrderDetail order) {
    OrderResult result = order.result();
    return new ResultLine(order.itemName(), result.text(), result.conclusion(), result.values());
  }
}
