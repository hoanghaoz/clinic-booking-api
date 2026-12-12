package com.se100.clinic.appointment;

import com.se100.clinic.appointment.enums.AppointmentAction;
import com.se100.clinic.appointment.enums.AppointmentActor;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.shared.error.ConflictException;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** <b>PUBLIC</b> — what the examination module may do to an appointment when a visit ends. */
@Service
@RequiredArgsConstructor
public class AppointmentVisitService {
  private final AppointmentRepository appointments;
  private final PatientBookingService patients;
  private final EntityManager entityManager;

  /**
   * Marks a checked-in appointment COMPLETED and records it in the appointment history. The caller
   * owns the transaction. The patient is locked first, as by every other writer of the appointment,
   * so two writers never wait for each other in opposite order.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public void complete(Long appointmentId) {
    patients.lockForPatient(appointments.findPatientId(appointmentId).orElseThrow());
    Appointment appointment = appointments.findForUpdateById(appointmentId).orElseThrow();
    if (appointment.getStatus() != AppointmentStatus.CHECKED_IN) {
      throw new ConflictException(
          ReservationErrorCode.APPOINTMENT_NOT_BOOKABLE,
          "Chỉ lịch hẹn đang khám (CHECKED_IN) mới được hoàn tất");
    }
    AppointmentHistory history = new AppointmentHistory();
    history.setAppointment(appointment);
    history.setAction(AppointmentAction.COMPLETED);
    history.setActor(AppointmentActor.SYSTEM);
    history.setReason("Bác sĩ đóng hồ sơ khám");
    history.setOldStatus(appointment.getStatus());
    history.setOldScheduleId(appointment.getScheduleId());
    history.setOldStartAt(appointment.getStartAt());
    history.setOldEndAt(appointment.getEndAt());
    appointment.setStatus(AppointmentStatus.COMPLETED);
    history.setNewStatus(appointment.getStatus());
    history.setNewScheduleId(appointment.getScheduleId());
    history.setNewStartAt(appointment.getStartAt());
    history.setNewEndAt(appointment.getEndAt());
    entityManager.persist(history);
  }
}
