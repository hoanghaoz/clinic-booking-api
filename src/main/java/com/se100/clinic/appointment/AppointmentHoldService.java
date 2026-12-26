package com.se100.clinic.appointment;

import com.se100.clinic.appointment.AppointmentSlotReleased.ReleaseCause;
import com.se100.clinic.appointment.enums.AppointmentAction;
import com.se100.clinic.appointment.enums.AppointmentActor;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import com.se100.clinic.schedule.ScheduleService;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Gives back the slots of bookings whose deposit never arrived. */
@Service
@RequiredArgsConstructor
class AppointmentHoldService {
  private final AppointmentRepository appointments;
  private final AppointmentWaitlistRepository waitlists;
  private final AppointmentReservationService reservations;
  private final ScheduleService schedules;
  private final EntityManager entityManager;
  private final ApplicationEventPublisher events;
  private final BookingProperties properties;
  private final Clock clock;

  @Transactional(readOnly = true)
  List<Long> overdueHolds() {
    return appointments.holdsExpiredBefore(releaseCutoff());
  }

  /**
   * Expires one hold and frees its slots. Returns false, changing nothing, when the appointment is
   * no longer an overdue hold by the time it is locked: a payment may have confirmed it meanwhile.
   */
  @Transactional
  boolean expire(Long appointmentId) {
    Long scheduleId = appointments.findScheduleId(appointmentId).orElse(null);
    if (scheduleId == null) {
      return false;
    }
    // Same lock order as every reservation writer: the schedule, then the appointment.
    schedules.lockForBookingChange(scheduleId);
    Appointment appointment = appointments.findForUpdateById(appointmentId).orElseThrow();
    if (appointment.getStatus() != AppointmentStatus.HELD
        || appointment.getHoldExpiresAt() == null
        || !appointment.getHoldExpiresAt().isBefore(releaseCutoff())
        || !appointment.getScheduleId().equals(scheduleId)) {
      return false;
    }
    AppointmentHistory history = new AppointmentHistory();
    history.setAppointment(appointment);
    history.setAction(AppointmentAction.EXPIRED);
    history.setActor(AppointmentActor.SYSTEM);
    history.setOldStatus(appointment.getStatus());
    history.setOldScheduleId(scheduleId);
    history.setOldStartAt(appointment.getStartAt());
    history.setOldEndAt(appointment.getEndAt());
    appointment.setStatus(AppointmentStatus.EXPIRED);
    appointment.setHoldExpiresAt(null);
    history.setNewStatus(appointment.getStatus());
    history.setNewScheduleId(scheduleId);
    history.setNewStartAt(appointment.getStartAt());
    history.setNewEndAt(appointment.getEndAt());
    entityManager.persist(history);
    reservations.release(appointmentId);
    boolean wasWaitlistOffer =
        waitlists.transitionOfferedByAppointmentId(
                appointmentId, WaitlistStatus.EXPIRED, clock.instant())
            > 0;
    if (wasWaitlistOffer) {
      events.publishEvent(
          new AppointmentSlotReleased(
              appointmentId,
              scheduleId,
              appointment.getStartAt(),
              appointment.getEndAt(),
              ReleaseCause.EXPIRED));
    }
    return true;
  }

  /** The grace period leaves time for the result of a payment made just before the deadline. */
  private Instant releaseCutoff() {
    return clock.instant().minus(properties.holdGrace());
  }
}
