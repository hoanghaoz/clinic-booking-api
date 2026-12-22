package com.se100.clinic.examination;

import com.se100.clinic.examination.ExaminationReadRepository.DoctorClinic;
import com.se100.clinic.examination.FeedbackDtos.CreateFeedbackRequest;
import com.se100.clinic.examination.FeedbackDtos.Feedback;
import com.se100.clinic.examination.FeedbackDtos.FeedbackItem;
import com.se100.clinic.examination.FeedbackDtos.FeedbackSummary;
import com.se100.clinic.examination.enums.MedicalVisitStatus;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.patient.PatientBookingService.BookingProfile;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Feedback on a completed visit (EXT-13): written once by its patient, read by the admin. */
@Service
@RequiredArgsConstructor
class VisitFeedbackService {

  private final PatientBookingService patients;
  private final MedicalVisitRepository visits;
  private final VisitFeedbackRepository feedbacks;
  private final VisitFeedbackReadRepository reads;
  private final ExaminationReadRepository visitReads;

  /**
   * The visit row is locked, so two submits are serialized and the second one finds the first. The
   * unique constraint on the visit stays as the last guard.
   */
  @Transactional
  public Feedback create(Long userId, UUID visitPublicId, CreateFeedbackRequest request) {
    Long patientId =
        patients
            .forUser(userId)
            .map(BookingProfile::id)
            .orElseThrow(VisitFeedbackService::notFound);
    MedicalVisit visit =
        visits
            .findForUpdateByPublicId(visitPublicId)
            .filter(found -> found.getPatientId().equals(patientId))
            .filter(found -> found.getStatus() != MedicalVisitStatus.CANCELLED)
            .orElseThrow(VisitFeedbackService::notFound);
    if (visit.getStatus() != MedicalVisitStatus.COMPLETED) {
      throw new ConflictException(
          ExaminationErrorCode.VISIT_NOT_COMPLETED, "Chỉ đánh giá được khi lượt khám đã hoàn tất");
    }
    if (feedbacks.findByVisitId(visit.getId()).isPresent()) {
      throw new ConflictException(
          ExaminationErrorCode.FEEDBACK_EXISTS, "Bạn đã đánh giá lượt khám này");
    }
    DoctorClinic where =
        visitReads.doctorClinic(visit.getId()).orElseThrow(VisitFeedbackService::notFound);
    VisitFeedback feedback = new VisitFeedback();
    feedback.setVisitId(visit.getId());
    feedback.setPatientId(patientId);
    feedback.setDoctorId(where.doctorId());
    feedback.setClinicId(where.clinicId());
    feedback.setDoctorRating(request.doctorRating().shortValue());
    feedback.setServiceRating(request.serviceRating().shortValue());
    feedback.setComment(
        request.comment() == null || request.comment().isBlank()
            ? null
            : request.comment().strip());
    return view(feedbacks.saveAndFlush(feedback));
  }

  @Transactional(readOnly = true)
  public Optional<Feedback> find(Long visitId) {
    return feedbacks.findByVisitId(visitId).map(VisitFeedbackService::view);
  }

  @Transactional(readOnly = true)
  public Page<FeedbackItem> list(Long doctorId, Long clinicId, Pageable pageable) {
    return reads.list(doctorId, clinicId, pageable);
  }

  @Transactional(readOnly = true)
  public FeedbackSummary summary(Long doctorId, Long clinicId) {
    return reads.summary(doctorId, clinicId);
  }

  private static Feedback view(VisitFeedback feedback) {
    return new Feedback(
        feedback.getDoctorRating(),
        feedback.getServiceRating(),
        feedback.getComment(),
        feedback.getCreatedAt());
  }

  private static NotFoundException notFound() {
    return new NotFoundException(ExaminationErrorCode.VISIT_NOT_FOUND, "Không tìm thấy lượt khám");
  }
}
