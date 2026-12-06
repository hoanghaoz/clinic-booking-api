package com.se100.clinic.examination;

import com.se100.clinic.auth.enums.UserRole;
import com.se100.clinic.examination.ClinicalDtos.PrescriptionItem;
import com.se100.clinic.examination.ClinicalDtos.PrescriptionResponse;
import com.se100.clinic.examination.ClinicalDtos.SavePrescriptionRequest;
import com.se100.clinic.examination.ClinicalRepository.VisitDocuments;
import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.patient.PatientActor;
import com.se100.clinic.patient.PatientMedicalHistoryService;
import com.se100.clinic.shared.error.ConflictException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The electronic prescription of a visit (EXAM-07): a list of drugs kept in the visit's {@code
 * prescription} column. It is saved as a draft, then issued; an issued prescription is read-only.
 * Every answer carries the patient's drug allergies so the doctor sees them while writing it.
 */
@Service
@RequiredArgsConstructor
public class PrescriptionService {

  private final VisitAccess access;
  private final ClinicalRepository clinical;
  private final PatientMedicalHistoryService histories;
  private final Clock clock;

  @Transactional(readOnly = true)
  public PrescriptionResponse get(UUID visitPublicId, Long doctorId, Long userId) {
    return describe(access.requireOwned(visitPublicId, doctorId), userId);
  }

  /** Replaces the whole list of drugs and keeps the prescription a draft. */
  @Transactional
  public PrescriptionResponse save(
      UUID visitPublicId, Long doctorId, Long userId, SavePrescriptionRequest request) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    VisitAccess.requireOpen(visit);
    requireNotIssued(visit);
    List<PrescriptionItem> items =
        request.items().stream()
            .map(
                item ->
                    new PrescriptionItem(
                        item.drugName().trim(),
                        item.dosage().trim(),
                        item.timesPerDay(),
                        item.days(),
                        item.quantity(),
                        blankToNull(item.unit()),
                        blankToNull(item.instruction())))
            .toList();
    clinical.savePrescription(visit.getId(), items, doctorId);
    return describe(visit, userId);
  }

  @Transactional
  public PrescriptionResponse issue(UUID visitPublicId, Long doctorId, Long userId) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    VisitAccess.requireOpen(visit);
    requireNotIssued(visit);
    if (clinical.documents(visit.getId()).prescription().isEmpty()) {
      throw new ConflictException(
          ExaminationErrorCode.PRESCRIPTION_EMPTY, "Chưa có thuốc nào để phát hành đơn");
    }
    clinical.issuePrescription(visit.getId(), doctorId, clock.instant());
    return describe(visit, userId);
  }

  private PrescriptionResponse describe(MedicalVisit visit, Long userId) {
    VisitDocuments documents = clinical.documents(visit.getId());
    return new PrescriptionResponse(
        documents.prescription(),
        documents.prescriptionStatus(),
        documents.prescribedAt(),
        histories
            .getSummaryByPatientId(visit.getPatientId(), new PatientActor(userId, UserRole.DOCTOR))
            .allergies());
  }

  private void requireNotIssued(MedicalVisit visit) {
    if (clinical.documents(visit.getId()).prescriptionStatus() == MedicalDocumentStatus.ISSUED) {
      throw new ConflictException(
          ExaminationErrorCode.PRESCRIPTION_ISSUED, "Đơn thuốc đã phát hành, không thể sửa");
    }
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text.trim();
  }
}
