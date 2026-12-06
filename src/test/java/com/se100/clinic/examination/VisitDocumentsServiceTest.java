package com.se100.clinic.examination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.examination.ClinicalDtos.PrescriptionItem;
import com.se100.clinic.examination.ClinicalDtos.SavePrescriptionRequest;
import com.se100.clinic.examination.ClinicalDtos.SaveSummaryRequest;
import com.se100.clinic.examination.ClinicalRepository.VisitDocuments;
import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.examination.enums.MedicalVisitStatus;
import com.se100.clinic.patient.MedicalHistoryDtos.MedicalHistoryResponse;
import com.se100.clinic.patient.MedicalHistoryDtos.MedicalHistorySummaryResponse;
import com.se100.clinic.patient.PatientMedicalHistoryService;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class VisitDocumentsServiceTest {

  private static final long DOCTOR = 7L;
  private static final long USER = 70L;
  private static final Instant NOW = Instant.parse("2026-12-06T03:00:00Z");

  @Mock private MedicalVisitRepository visits;
  @Mock private ExaminationReadRepository reads;
  @Mock private ClinicalRepository clinical;
  @Mock private PatientMedicalHistoryService histories;

  private VisitSummaryService summaries;
  private PrescriptionService prescriptions;
  private MedicalVisit visit;

  @BeforeEach
  void setUp() {
    VisitAccess access = new VisitAccess(visits, reads);
    Clock clock = Clock.fixed(NOW, ZoneId.of("Asia/Ho_Chi_Minh"));
    summaries = new VisitSummaryService(access, clinical, clock);
    prescriptions = new PrescriptionService(access, clinical, histories, clock);
    visit = new MedicalVisit();
    visit.setId(1L);
    visit.setPatientId(20L);
    visit.setPrimaryDoctorId(DOCTOR);
    visit.setStatus(MedicalVisitStatus.IN_PROGRESS);
    when(visits.findByPublicId(visit.getPublicId())).thenReturn(Optional.of(visit));
  }

  private static VisitDocuments documents(
      String diagnosis,
      String conclusion,
      MedicalDocumentStatus summary,
      List<PrescriptionItem> drugs,
      MedicalDocumentStatus prescription) {
    return new VisitDocuments(
        diagnosis, conclusion, null, summary, null, drugs, prescription, null);
  }

  private static PrescriptionItem drug() {
    return new PrescriptionItem("Paracetamol", "1 viên", 3, 5, 15, "viên", "Uống sau ăn");
  }

  private static void assertFailsWith(ErrorCode expected, ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(BusinessException.class)
        .extracting(e -> ((BusinessException) e).getErrorCode())
        .isEqualTo(expected);
  }

  // ---- summary -------------------------------------------------------------------------------

  @Test
  void issueSummary_shouldReleaseVerifiedResultsAndIssueThePaper() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                "Viêm họng",
                "Nghỉ ngơi",
                MedicalDocumentStatus.DRAFT,
                List.of(),
                MedicalDocumentStatus.DRAFT));
    when(clinical.ordersWithoutVerifiedResult(1L)).thenReturn(List.of());

    summaries.issue(visit.getPublicId(), DOCTOR);

    verify(clinical).releaseVerifiedResults(1L, NOW);
    verify(clinical).issueSummary(1L, NOW);
  }

  @Test
  void issueSummary_shouldRefuseWhileOrdersLackAVerifiedResult() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                "Viêm họng",
                "Nghỉ ngơi",
                MedicalDocumentStatus.DRAFT,
                List.of(),
                MedicalDocumentStatus.DRAFT));
    when(clinical.ordersWithoutVerifiedResult(1L)).thenReturn(List.of("ORD-1"));

    assertFailsWith(
        ExaminationErrorCode.RESULTS_PENDING, () -> summaries.issue(visit.getPublicId(), DOCTOR));
    verify(clinical, never()).releaseVerifiedResults(any(), any());
    verify(clinical, never()).issueSummary(any(), any());
  }

  @Test
  void issueSummary_shouldNeedADiagnosisAndAConclusion() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                "Viêm họng",
                null,
                MedicalDocumentStatus.DRAFT,
                List.of(),
                MedicalDocumentStatus.DRAFT));

    assertFailsWith(
        ExaminationErrorCode.SUMMARY_INCOMPLETE,
        () -> summaries.issue(visit.getPublicId(), DOCTOR));
  }

  @Test
  void summary_shouldBeReadOnlyOnceIssued_andOnlyForTheDoctorInCharge() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                "A", "B", MedicalDocumentStatus.ISSUED, List.of(), MedicalDocumentStatus.DRAFT));

    assertFailsWith(
        ExaminationErrorCode.SUMMARY_ISSUED,
        () -> summaries.save(visit.getPublicId(), DOCTOR, new SaveSummaryRequest("A", "B", null)));
    assertFailsWith(
        ExaminationErrorCode.SUMMARY_ISSUED, () -> summaries.issue(visit.getPublicId(), DOCTOR));
    assertFailsWith(
        ExaminationErrorCode.VISIT_NOT_ASSIGNED, () -> summaries.get(visit.getPublicId(), 99L));
  }

  @Test
  void saveSummary_shouldTrimAndKeepBlankAsNull() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                null, null, MedicalDocumentStatus.DRAFT, List.of(), MedicalDocumentStatus.DRAFT));

    summaries.save(
        visit.getPublicId(), DOCTOR, new SaveSummaryRequest("  Viêm họng ", "   ", null));

    verify(clinical).saveSummary(1L, "Viêm họng", null, null);
  }

  // ---- prescription --------------------------------------------------------------------------

  @Test
  void savePrescription_shouldStoreTrimmedDrugs_andShowAllergies() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                null,
                null,
                MedicalDocumentStatus.DRAFT,
                List.of(drug()),
                MedicalDocumentStatus.DRAFT));
    MedicalHistoryResponse allergy = org.mockito.Mockito.mock(MedicalHistoryResponse.class);
    when(histories.getSummaryByPatientId(org.mockito.ArgumentMatchers.eq(20L), any()))
        .thenReturn(new MedicalHistorySummaryResponse(List.of(), List.of(), List.of(allergy)));

    var response =
        prescriptions.save(
            visit.getPublicId(),
            DOCTOR,
            USER,
            new SavePrescriptionRequest(
                List.of(
                    new PrescriptionItem(" Paracetamol ", " 1 viên ", 3, 5, 15, " ", " Sau ăn "))));

    verify(clinical)
        .savePrescription(
            1L,
            List.of(new PrescriptionItem("Paracetamol", "1 viên", 3, 5, 15, null, "Sau ăn")),
            DOCTOR);
    assertThat(response.allergies()).containsExactly(allergy);
  }

  @Test
  void prescription_shouldBeReadOnlyOnceIssued() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                null,
                null,
                MedicalDocumentStatus.DRAFT,
                List.of(drug()),
                MedicalDocumentStatus.ISSUED));

    assertFailsWith(
        ExaminationErrorCode.PRESCRIPTION_ISSUED,
        () ->
            prescriptions.save(
                visit.getPublicId(), DOCTOR, USER, new SavePrescriptionRequest(List.of(drug()))));
    assertFailsWith(
        ExaminationErrorCode.PRESCRIPTION_ISSUED,
        () -> prescriptions.issue(visit.getPublicId(), DOCTOR, USER));
  }

  @Test
  void issuePrescription_shouldNeedAtLeastOneDrug() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                null, null, MedicalDocumentStatus.DRAFT, List.of(), MedicalDocumentStatus.DRAFT));

    assertFailsWith(
        ExaminationErrorCode.PRESCRIPTION_EMPTY,
        () -> prescriptions.issue(visit.getPublicId(), DOCTOR, USER));
  }

  @Test
  void issuePrescription_shouldMarkItIssued() {
    when(clinical.documents(1L))
        .thenReturn(
            documents(
                null,
                null,
                MedicalDocumentStatus.DRAFT,
                List.of(drug()),
                MedicalDocumentStatus.DRAFT));
    when(histories.getSummaryByPatientId(org.mockito.ArgumentMatchers.eq(20L), any()))
        .thenReturn(new MedicalHistorySummaryResponse(List.of(), List.of(), List.of()));

    prescriptions.issue(visit.getPublicId(), DOCTOR, USER);

    verify(clinical).issuePrescription(1L, DOCTOR, NOW);
  }
}
