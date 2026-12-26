package com.se100.clinic.appointment;

import com.se100.clinic.appointment.AppointmentSlotReleased.ReleaseCause;
import com.se100.clinic.appointment.AppointmentWaitlistRepository.OverdueOffer;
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

/**
 * Releases slots of expired waitlist offers (when no deposit payment is in flight) and expires
 * stale WAITING entries whose requested time window has passed.
 *
 * <p>Each expired offer publishes {@link AppointmentSlotReleased}, which invites the next eligible
 * waiting patient (EXT-06).
 */
@Service
@RequiredArgsConstructor
class WaitlistExpiryService {

  private final AppointmentWaitlistRepository waitlists;
  private final AppointmentRepository appointments;
  private final AppointmentReservationService reservations;
  private final ScheduleService schedules;
  private final EntityManager entityManager;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  @Transactional(readOnly = true)
  List<OverdueOffer> overdueNoDepositOffers() {
    return waitlists.findOverdueNoDepositOffers(clock.instant());
  }

  /**
   * Expires one overdue no-deposit waitlist offer and releases its appointment slots. Returns false
   * when the patient confirmed just before the lock was acquired.
   */
  @Transactional
  boolean expireOffer(OverdueOffer candidate) {
    // Global lock order: Schedule -> Waitlist / Appointment (never acquires Patient lock).
    schedules.lockForBookingChange(candidate.scheduleId());
    AppointmentWaitlist entry = waitlists.findForUpdateById(candidate.waitlistId()).orElse(null);
    Appointment appointment =
        appointments.findForUpdateById(candidate.appointmentId()).orElse(null);
    Instant now = clock.instant();
    if (entry == null
        || appointment == null
        || entry.getStatus() != WaitlistStatus.OFFERED
        || entry.getOfferExpiresAt() == null
        || entry.getOfferExpiresAt().isAfter(now)
        || appointment.getStatus() != AppointmentStatus.HELD
        || appointment.getDepositRequired().signum() > 0) {
      return false;
    }

    AppointmentHistory history = new AppointmentHistory();
    history.setAppointment(appointment);
    history.setAction(AppointmentAction.EXPIRED);
    history.setActor(AppointmentActor.SYSTEM);
    history.setOldStatus(appointment.getStatus());
    history.setOldScheduleId(appointment.getScheduleId());
    history.setOldStartAt(appointment.getStartAt());
    history.setOldEndAt(appointment.getEndAt());
    history.setReason("Hết hạn xác nhận giữ chỗ từ danh sách chờ");

    appointment.setStatus(AppointmentStatus.EXPIRED);
    appointment.setHoldExpiresAt(null);

    history.setNewStatus(appointment.getStatus());
    history.setNewScheduleId(appointment.getScheduleId());
    history.setNewStartAt(appointment.getStartAt());
    history.setNewEndAt(appointment.getEndAt());
    entityManager.persist(history);

    reservations.release(appointment.getId());
    entry.setStatus(WaitlistStatus.EXPIRED);
    entityManager.flush();
    events.publishEvent(
        new AppointmentSlotReleased(
            appointment.getId(),
            appointment.getScheduleId(),
            appointment.getStartAt(),
            appointment.getEndAt(),
            ReleaseCause.EXPIRED));
    return true;
  }

  @Transactional
  int expirePastWaitingEntries() {
    return waitlists.expirePastWaitingEntries(clock.instant());
  }
}
