package com.se100.clinic.examination;

import com.se100.clinic.appointment.AppointmentFollowupService;
import com.se100.clinic.appointment.AppointmentFollowupService.Created;
import com.se100.clinic.examination.ExaminationDtos.Followup;
import com.se100.clinic.examination.ExaminationDtos.FollowupRequest;
import com.se100.clinic.examination.ExaminationDtos.FollowupWindow;
import com.se100.clinic.examination.enums.MedicalVisitStatus;
import com.se100.clinic.shared.error.BusinessException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The doctor books the patient's next visit (EXAM-08). The booking itself belongs to the
 * appointment module; this service only decides who may ask. A follow-up is allowed on an open or a
 * completed visit, so the doctor can still book after closing the record.
 */
@Service
@RequiredArgsConstructor
class FollowupService {

  /** The follow-up and whether this call made it, for 201 versus 200. */
  record Result(Followup followup, boolean created) {}

  private final VisitAccess access;
  private final AppointmentFollowupService appointments;

  @Transactional(readOnly = true)
  public List<FollowupWindow> availability(UUID visitPublicId, Long doctorId, LocalDate date) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    return appointments.availability(visit.getAppointmentId(), date).stream()
        .map(window -> new FollowupWindow(window.startAt(), window.endAt()))
        .toList();
  }

  @Transactional(readOnly = true)
  public Optional<Followup> get(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit = access.requireOwned(visitPublicId, doctorId);
    return appointments.find(visit.getId()).map(FollowupService::view);
  }

  /** The visit row is locked, so two clicks make one appointment. */
  @Transactional
  public Result create(UUID visitPublicId, Long doctorId, FollowupRequest request) {
    MedicalVisit visit = access.requireOwnedForUpdate(visitPublicId, doctorId);
    if (visit.getStatus() == MedicalVisitStatus.CANCELLED) {
      throw new BusinessException(
          ExaminationErrorCode.FOLLOWUP_VISIT_CANCELLED,
          "Lượt khám đã hủy, không thể hẹn tái khám");
    }
    String note =
        request.note() == null || request.note().isBlank() ? null : request.note().strip();
    Created created =
        appointments.create(visit.getAppointmentId(), visit.getId(), request.startAt(), note);
    return new Result(view(created.followup()), created.created());
  }

  static Followup view(AppointmentFollowupService.Followup followup) {
    return new Followup(
        followup.appointmentPublicId(),
        followup.code(),
        followup.startAt(),
        followup.endAt(),
        followup.doctorName(),
        followup.clinicName(),
        followup.note());
  }
}
