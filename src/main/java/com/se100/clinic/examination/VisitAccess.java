package com.se100.clinic.examination;

import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.NotFoundException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Who may touch a visit. The doctor in charge is the primary doctor or, until one is set, the
 * doctor of the shift the appointment was booked into. Shared by every doctor-side service of the
 * module so the rule lives in one place.
 */
@Component
@RequiredArgsConstructor
class VisitAccess {

  private final MedicalVisitRepository visits;
  private final ExaminationReadRepository reads;

  /** The visit with this public id, if it belongs to the doctor. */
  MedicalVisit requireOwned(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit =
        visits
            .findByPublicId(visitPublicId)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        ExaminationErrorCode.VISIT_NOT_FOUND, "Không tìm thấy lượt khám"));
    return requireOwned(visit, doctorId);
  }

  /**
   * Like {@link #requireOwned(UUID, Long)}, with the visit row locked until the transaction ends.
   */
  MedicalVisit requireOwnedForUpdate(UUID visitPublicId, Long doctorId) {
    MedicalVisit visit =
        visits
            .findForUpdateByPublicId(visitPublicId)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        ExaminationErrorCode.VISIT_NOT_FOUND, "Không tìm thấy lượt khám"));
    return requireOwned(visit, doctorId);
  }

  /** The visit with this internal id, if it belongs to the doctor. */
  MedicalVisit requireOwned(Long visitId, Long doctorId) {
    return requireOwned(get(visitId), doctorId);
  }

  /** The visit with this internal id, whoever owns it. */
  MedicalVisit get(Long visitId) {
    return visits
        .findById(visitId)
        .orElseThrow(
            () ->
                new NotFoundException(
                    ExaminationErrorCode.VISIT_NOT_FOUND, "Không tìm thấy lượt khám"));
  }

  private MedicalVisit requireOwned(MedicalVisit visit, Long doctorId) {
    Long inCharge =
        visit.getPrimaryDoctorId() != null
            ? visit.getPrimaryDoctorId()
            : reads.scheduleDoctorId(visit.getAppointmentId()).orElse(null);
    if (!doctorId.equals(inCharge)) {
      throw new BusinessException(
          ExaminationErrorCode.VISIT_NOT_ASSIGNED, "Lượt khám không thuộc bác sĩ này");
    }
    return visit;
  }

  static void requireOpen(MedicalVisit visit) {
    if (visit.isClosed()) {
      throw new BusinessException(
          ExaminationErrorCode.VISIT_CLOSED, "Lượt khám đã đóng hồ sơ, không thể chỉnh sửa");
    }
  }
}
