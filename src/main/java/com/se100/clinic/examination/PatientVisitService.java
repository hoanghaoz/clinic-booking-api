package com.se100.clinic.examination;

import com.se100.clinic.appointment.AppointmentFollowupService;
import com.se100.clinic.examination.ClinicalDtos.OrderDetail;
import com.se100.clinic.examination.ClinicalDtos.OrderResult;
import com.se100.clinic.examination.ClinicalRepository.VisitDocuments;
import com.se100.clinic.examination.FeedbackDtos.Feedback;
import com.se100.clinic.examination.PatientVisitDtos.MyOrder;
import com.se100.clinic.examination.PatientVisitDtos.MyPrescription;
import com.se100.clinic.examination.PatientVisitDtos.MyResult;
import com.se100.clinic.examination.PatientVisitDtos.MySummary;
import com.se100.clinic.examination.PatientVisitDtos.MyVisit;
import com.se100.clinic.examination.PatientVisitDtos.MyVisitDetail;
import com.se100.clinic.examination.enums.MedicalDocumentStatus;
import com.se100.clinic.examination.enums.MedicalOrderStatus;
import com.se100.clinic.examination.enums.MedicalResultStatus;
import com.se100.clinic.examination.enums.MedicalVisitStatus;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.patient.PatientBookingService.BookingProfile;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Reads a patient's own visits. Nothing the doctor has not released or issued is returned. */
@Service
@RequiredArgsConstructor
class PatientVisitService {

  private final PatientBookingService patients;
  private final MedicalVisitRepository visits;
  private final ExaminationReadRepository reads;
  private final ClinicalRepository clinical;
  private final AppointmentFollowupService followups;
  private final VisitFeedbackRepository feedbacks;

  /** An account without a patient profile has no visits. */
  @Transactional(readOnly = true)
  public Page<MyVisit> list(Long userId, Pageable pageable) {
    Optional<Long> patientId = patientId(userId);
    if (patientId.isEmpty()) {
      return Page.empty(pageable);
    }
    Page<MedicalVisit> page =
        visits.findByPatientIdAndStatusNot(patientId.get(), MedicalVisitStatus.CANCELLED, pageable);
    Map<Long, MyVisit> found =
        reads.myVisits(page.getContent().stream().map(MedicalVisit::getId).toList());
    return page.map(visit -> found.get(visit.getId()));
  }

  @Transactional(readOnly = true)
  public MyVisitDetail detail(Long userId, UUID visitPublicId) {
    Long patientId = patientId(userId).orElse(null);
    // Somebody else's visit answers like one that does not exist.
    MedicalVisit visit =
        visits
            .findByPublicId(visitPublicId)
            .filter(found -> found.getPatientId().equals(patientId))
            .filter(found -> found.getStatus() != MedicalVisitStatus.CANCELLED)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        ExaminationErrorCode.VISIT_NOT_FOUND, "Không tìm thấy lượt khám"));
    List<MyOrder> orders =
        clinical.orderDetails(visit.getId()).stream()
            .filter(order -> order.status() != MedicalOrderStatus.CANCELLED)
            .map(PatientVisitService::forPatient)
            .toList();
    VisitDocuments documents = clinical.documents(visit.getId());
    return new MyVisitDetail(
        reads.myVisits(List.of(visit.getId())).get(visit.getId()),
        orders,
        summary(documents),
        prescription(documents),
        followups.find(visit.getId()).map(FollowupService::view).orElse(null),
        feedbacks.findByVisitId(visit.getId()).map(PatientVisitService::feedback).orElse(null));
  }

  private Optional<Long> patientId(Long userId) {
    return patients.forUser(userId).map(BookingProfile::id);
  }

  private static Feedback feedback(VisitFeedback found) {
    return new Feedback(
        found.getDoctorRating(),
        found.getServiceRating(),
        found.getComment(),
        found.getCreatedAt());
  }

  private static MyOrder forPatient(OrderDetail order) {
    OrderResult result = order.result();
    boolean released = result != null && result.status() == MedicalResultStatus.RELEASED;
    return new MyOrder(
        order.publicId(),
        order.itemName(),
        order.status(),
        released
            ? new MyResult(
                result.text(),
                result.conclusion(),
                result.values(),
                result.files(),
                result.releasedAt())
            : null);
  }

  private static MySummary summary(VisitDocuments documents) {
    if (documents.summaryStatus() != MedicalDocumentStatus.ISSUED) {
      return null;
    }
    return new MySummary(
        documents.finalDiagnosis(),
        documents.conclusion(),
        documents.followupRecommendedAt(),
        documents.summaryIssuedAt());
  }

  private static MyPrescription prescription(VisitDocuments documents) {
    if (documents.prescriptionStatus() != MedicalDocumentStatus.ISSUED) {
      return null;
    }
    return new MyPrescription(documents.prescription(), documents.prescribedAt());
  }
}
