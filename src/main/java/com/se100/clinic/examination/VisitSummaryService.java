package com.se100.clinic.examination;

import com.se100.clinic.examination.ClinicalDtos.SaveSummaryRequest;
import com.se100.clinic.examination.ClinicalDtos.SummaryResponse;
import com.se100.clinic.examination.ClinicalRepository.VisitDocuments;
import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The "Phiếu Kết Quả &amp; Tư Vấn" of a visit (EXAM-06): the doctor writes the final diagnosis and
 * advice, then issues it. Issuing publishes (RELEASED) every verified result in one step, which is
 * the point where the patient is allowed to see them.
 */
@Service
@RequiredArgsConstructor
public class VisitSummaryService {

  private final VisitAccess access;
  private final ClinicalRepository clinical;
  private final Clock clock;

  @Transactional(readOnly = true)
  public SummaryResponse get(UUID visitPublicId, Long doctorId) {
    return describe(access.requireOwned(visitPublicId, doctorId));
  }

  /** Saves the draft; a summary already issued cannot be changed. */
  @Transactional
  public SummaryResponse save(UUID visitPublicId, Long doctorId, SaveSummaryRequest request) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    VisitAccess.requireOpen(visit);
    requireNotIssued(visit);
    clinical.saveSummary(
        visit.getId(),
        blankToNull(request.finalDiagnosis()),
        blankToNull(request.conclusion()),
        request.followupRecommendedAt());
    return describe(visit);
  }

  /**
   * Issues the summary. Needs a final diagnosis and a conclusion, and every order (except cancelled
   * or deferred ones) must already have a verified result. Then the verified results are released.
   */
  @Transactional
  public SummaryResponse issue(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    VisitAccess.requireOpen(visit);
    requireNotIssued(visit);

    VisitDocuments documents = clinical.documents(visit.getId());
    if (documents.finalDiagnosis() == null || documents.conclusion() == null) {
      throw new BusinessException(
          ExaminationErrorCode.SUMMARY_INCOMPLETE,
          "Cần có chẩn đoán xác định và kết luận trước khi lập phiếu");
    }
    List<String> pending = clinical.ordersWithoutVerifiedResult(visit.getId());
    if (!pending.isEmpty()) {
      throw new ConflictException(
          ExaminationErrorCode.RESULTS_PENDING,
          "Còn hạng mục chưa có kết quả đã xác minh: " + String.join(", ", pending));
    }
    var now = clock.instant();
    clinical.releaseVerifiedResults(visit.getId(), now);
    clinical.issueSummary(visit.getId(), now);
    return describe(visit);
  }

  private SummaryResponse describe(MedicalVisit visit) {
    VisitDocuments documents = clinical.documents(visit.getId());
    return new SummaryResponse(
        documents.finalDiagnosis(),
        documents.conclusion(),
        documents.followupRecommendedAt(),
        documents.summaryStatus(),
        documents.summaryIssuedAt(),
        clinical.ordersWithoutVerifiedResult(visit.getId()));
  }

  private void requireNotIssued(MedicalVisit visit) {
    if (clinical.documents(visit.getId()).summaryStatus() == MedicalDocumentStatus.ISSUED) {
      throw new ConflictException(
          ExaminationErrorCode.SUMMARY_ISSUED, "Phiếu kết quả và tư vấn đã lập, không thể sửa");
    }
  }

  private static String blankToNull(String text) {
    return text == null || text.isBlank() ? null : text.trim();
  }
}
