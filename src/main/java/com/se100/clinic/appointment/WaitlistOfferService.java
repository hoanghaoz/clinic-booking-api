package com.se100.clinic.appointment;

import com.se100.clinic.appointment.AppointmentWaitlistRepository.WaitingCandidate;
import com.se100.clinic.appointment.enums.AppointmentAction;
import com.se100.clinic.appointment.enums.AppointmentActor;
import com.se100.clinic.appointment.enums.AppointmentSource;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.catalog.CatalogBookingService.Product;
import com.se100.clinic.catalog.enums.TargetGender;
import com.se100.clinic.company.CompanyBookingPolicyService;
import com.se100.clinic.doctor.DoctorSchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.notification.WaitlistNotificationService;
import com.se100.clinic.notification.dtos.WaitlistOfferMessage;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.patient.PatientBookingService.BookingProfile;
import com.se100.clinic.patient.PatientPricingService;
import com.se100.clinic.patient.enums.PatientClass;
import com.se100.clinic.schedule.ScheduleAvailabilityService;
import com.se100.clinic.schedule.ScheduleDtos.AvailableWindow;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.schedule.ScheduleService.BookingSchedule;
import com.se100.clinic.schedule.enums.ScheduleStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.violation.BookingRestrictionService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Selects the highest-priority eligible waiting patient when a slot is freed on a schedule
 * (WAIT-03), reserves a HELD appointment through {@link AppointmentReservationService}, and sends
 * priority IN_APP/EMAIL notifications via {@link WaitlistNotificationService} (NOTI-02).
 *
 * <p>Uses a two-phase lock strategy so every write transaction strictly obeys the global lock
 * order: {@code Patient -> Schedule -> Waitlist -> Appointment}, eliminating AB-BA deadlocks with
 * concurrent bookings while guaranteeing each freed slot invites at most one patient and no patient
 * is invited twice.
 */
@Service
public class WaitlistOfferService {

  private static final Logger log = LoggerFactory.getLogger(WaitlistOfferService.class);
  private static final int PERSONAL_ADVANCE_DAYS = 30;

  private final AppointmentWaitlistRepository waitlists;
  private final PatientBookingService patients;
  private final BookingRestrictionService restrictions;
  private final CompanyBookingPolicyService corporatePolicy;
  private final PatientPricingService pricing;
  private final CatalogBookingService catalog;
  private final ScheduleService schedules;
  private final ScheduleAvailabilityService availability;
  private final AppointmentRepository appointments;
  private final AppointmentReservationService reservations;
  private final DoctorSchedulingService doctors;
  private final FacilitySchedulingService facilities;
  private final WaitlistNotificationService notifications;
  private final BookingProperties bookingProperties;
  private final WaitlistProperties waitlistProperties;
  private final EntityManager entityManager;
  private final TransactionTemplate requiresNewTx;
  private final Clock clock;
  private final ZoneId zone;

  public WaitlistOfferService(
      AppointmentWaitlistRepository waitlists,
      PatientBookingService patients,
      BookingRestrictionService restrictions,
      CompanyBookingPolicyService corporatePolicy,
      PatientPricingService pricing,
      CatalogBookingService catalog,
      ScheduleService schedules,
      ScheduleAvailabilityService availability,
      AppointmentRepository appointments,
      AppointmentReservationService reservations,
      DoctorSchedulingService doctors,
      FacilitySchedulingService facilities,
      WaitlistNotificationService notifications,
      BookingProperties bookingProperties,
      WaitlistProperties waitlistProperties,
      EntityManager entityManager,
      PlatformTransactionManager transactionManager,
      Clock clock,
      @Value("${app.timezone}") String timezone) {
    this.waitlists = waitlists;
    this.patients = patients;
    this.restrictions = restrictions;
    this.corporatePolicy = corporatePolicy;
    this.pricing = pricing;
    this.catalog = catalog;
    this.schedules = schedules;
    this.availability = availability;
    this.appointments = appointments;
    this.reservations = reservations;
    this.doctors = doctors;
    this.facilities = facilities;
    this.notifications = notifications;
    this.bookingProperties = bookingProperties;
    this.waitlistProperties = waitlistProperties;
    this.entityManager = entityManager;
    TransactionTemplate template = new TransactionTemplate(transactionManager);
    template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.requiresNewTx = template;
    this.clock = clock;
    this.zone = ZoneId.of(timezone);
  }

  /**
   * Offers any newly available slot(s) on {@code scheduleId} to eligible waiting patients in strict
   * priority-then-FIFO order. Safe to invoke concurrently from multiple threads or processes.
   *
   * @return list of offers created (empty when nobody is waiting or no eligible match fits)
   */
  public List<WaitlistOfferMessage> offerReleasedSlot(Long scheduleId) {
    List<WaitingCandidate> candidates = waitlists.findWaitingCandidates(scheduleId);
    if (candidates.isEmpty()) {
      return List.of();
    }
    List<WaitlistOfferMessage> offers = new ArrayList<>();
    for (WaitingCandidate candidate : candidates) {
      AttemptOutcome outcome = tryOfferCandidate(scheduleId, candidate.id(), candidate.patientId());
      if (outcome.stopSchedule()) {
        break;
      }
      if (outcome.offer() != null) {
        WaitlistOfferMessage offer = outcome.offer();
        offers.add(offer);
        dispatchNotification(offer);
        // Stop scanning once no further 20- or 30-minute window remains on the schedule.
        if (!availability.hasAnyAvailableWindow(scheduleId, clock.instant())) {
          break;
        }
      }
    }
    return offers;
  }

  private AttemptOutcome tryOfferCandidate(Long scheduleId, Long waitlistId, Long patientId) {
    try {
      AttemptOutcome outcome =
          requiresNewTx.execute(
              status -> {
                // Global lock order: Patient first, then Schedule, then Waitlist/Appointment.
                BookingProfile patient = patients.lockForPatient(patientId).orElse(null);
                if (patient == null) {
                  return AttemptOutcome.skip();
                }

                BookingSchedule lockedSchedule;
                try {
                  lockedSchedule = schedules.lockForBookingById(scheduleId);
                } catch (BusinessException error) {
                  return AttemptOutcome.stop();
                }
                ScheduleResponse schedule = lockedSchedule.schedule();
                if (schedule.status() != ScheduleStatus.OPEN) {
                  return AttemptOutcome.stop();
                }

                AppointmentWaitlist entry = waitlists.findForUpdateById(waitlistId).orElse(null);
                if (entry == null
                    || entry.getStatus() != WaitlistStatus.WAITING
                    || !entry.getScheduleId().equals(scheduleId)
                    || !entry.getPatientId().equals(patientId)) {
                  return AttemptOutcome.skip();
                }

                Instant now = clock.instant();
                Product product;
                try {
                  product = lockProduct(entry);
                } catch (BusinessException error) {
                  return AttemptOutcome.skip();
                }

                // Edge case #3: past waitlist window must never be offered; mark EXPIRED.
                if (isRequestedWindowExpired(entry, product.durationMinutes(), now)) {
                  entry.setStatus(WaitlistStatus.EXPIRED);
                  entityManager.flush();
                  return AttemptOutcome.skip();
                }

                // Edge case #5: patient currently restricted from online booking -> skip to next.
                if (restrictions.restrictedUntil(patient.id(), now).isPresent()) {
                  return AttemptOutcome.skip();
                }

                PatientClass effectiveClass =
                    corporatePolicy.effectiveClass(patient.id(), patient.patientClass());
                if (!isEligible(patient, effectiveClass, product, schedule, now)) {
                  return AttemptOutcome.skip();
                }

                // Edge case #6: check contiguous windows matching this candidate's duration.
                List<AvailableWindow> matchingWindows =
                    availability
                        .availableWindows(scheduleId, product.durationMinutes(), now)
                        .stream()
                        .filter(
                            w ->
                                w.startAt().isAfter(now)
                                    && !w.startAt().isBefore(entry.getRequestedStartAt())
                                    && !w.endAt().isAfter(entry.getRequestedEndAt()))
                        .toList();
                if (matchingWindows.isEmpty()) {
                  return AttemptOutcome.skip();
                }

                // Edge case #4: skip if patient has appointment at another clinic in same shift.
                LocalDate date = schedule.workDate();
                List<Long> sameDay =
                    appointments.activeScheduleIds(
                        patient.id(),
                        date.atStartOfDay(zone).toInstant(),
                        date.plusDays(1).atStartOfDay(zone).toInstant(),
                        now,
                        0L);
                if (schedules.hasScheduleAtOtherClinic(sameDay, schedule)) {
                  return AttemptOutcome.skip();
                }

                // Pick the first free window in the requested range that does not overlap patient.
                AvailableWindow chosen = null;
                for (AvailableWindow candidateWindow : matchingWindows) {
                  if (!appointments.overlaps(
                      patient.id(), candidateWindow.startAt(), candidateWindow.endAt(), now, 0L)) {
                    chosen = candidateWindow;
                    break;
                  }
                }
                if (chosen == null) {
                  return AttemptOutcome.skip();
                }

                Instant offerExpiresAt = waitlistProperties.offerExpiresAt(now, chosen.startAt());
                if (!offerExpiresAt.isAfter(now)) {
                  return AttemptOutcome.skip();
                }

                BigDecimal priceSnapshot = pricing.individualPrice(effectiveClass, product.price());
                BigDecimal depositRequired = bookingProperties.depositFor(priceSnapshot);

                Appointment held = new Appointment();
                held.setCode(
                    "AP-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
                held.setQrTokenHash(BookingQr.hash(held.getCode()));
                held.setPatientId(patient.id());
                held.setScheduleId(scheduleId);
                held.setPackageVersionId(product.packageVersionId());
                held.setServiceId(product.serviceId());
                held.setStartAt(chosen.startAt());
                held.setEndAt(chosen.endAt());
                held.setStatus(AppointmentStatus.HELD);
                held.setSource(AppointmentSource.ONLINE);
                held.setPriceSnapshot(priceSnapshot);
                held.setBookingPriority(entry.getPriority());
                held.setDepositRequired(depositRequired);
                held.setHoldExpiresAt(offerExpiresAt);
                held.setPreparationSnapshot(product.instruction());
                held.setCancellationPolicySnapshot(AppointmentBookingService.CANCELLATION_POLICY);

                appointments.save(held);
                // WAIT-03 boundary: reserve slots through the booking reservation service.
                reservations.reserve(held.getId());

                AppointmentHistory history = new AppointmentHistory();
                history.setAppointment(held);
                history.setAction(AppointmentAction.CREATED);
                history.setActor(AppointmentActor.SYSTEM);
                history.setNewStatus(AppointmentStatus.HELD);
                history.setNewScheduleId(scheduleId);
                history.setNewStartAt(held.getStartAt());
                history.setNewEndAt(held.getEndAt());
                history.setReason("Tự động giữ chỗ ưu tiên từ danh sách chờ");
                entityManager.persist(history);

                entry.setStatus(WaitlistStatus.OFFERED);
                entry.setOfferedAppointmentId(held.getId());
                entry.setOfferExpiresAt(offerExpiresAt);
                entityManager.flush();

                return AttemptOutcome.offered(
                    new WaitlistOfferMessage(
                        entry.getId(),
                        entry.getPublicId(),
                        held.getId(),
                        held.getPublicId(),
                        held.getCode(),
                        patient.id(),
                        facilities.clinicName(schedule.clinicId()),
                        doctors.name(schedule.doctorId()),
                        held.getStartAt(),
                        held.getEndAt(),
                        offerExpiresAt));
              });
      return outcome == null ? AttemptOutcome.skip() : outcome;
    } catch (BusinessException error) {
      // Slot was concurrently taken or became unavailable; transaction already rolled back.
      log.debug(
          "Could not offer waitlist {} on schedule {}: {}",
          waitlistId,
          scheduleId,
          error.getErrorCode());
      return AttemptOutcome.skip();
    }
  }

  private void dispatchNotification(WaitlistOfferMessage offer) {
    try {
      notifications.notifyOffer(offer);
      requiresNewTx.executeWithoutResult(
          status -> waitlists.markNotified(offer.waitlistId(), clock.instant()));
    } catch (RuntimeException error) {
      log.warn(
          "Waitlist {} offered appointment {} but notification recording failed: {}",
          offer.waitlistId(),
          offer.appointmentId(),
          error.getClass().getSimpleName());
    }
  }

  private Product lockProduct(AppointmentWaitlist entry) {
    if (entry.getPackageVersionId() != null) {
      return catalog.lockPackageVersionForWaitlist(entry.getPackageVersionId());
    }
    return catalog.lockServiceByIdForWaitlist(entry.getServiceId());
  }

  private static boolean isRequestedWindowExpired(
      AppointmentWaitlist entry, int durationMinutes, Instant now) {
    long durationSeconds = durationMinutes * 60L;
    Instant latestValidStart = entry.getRequestedEndAt().minusSeconds(durationSeconds);
    return !latestValidStart.isAfter(now);
  }

  private boolean isEligible(
      BookingProfile patient,
      PatientClass effectiveClass,
      Product product,
      ScheduleResponse schedule,
      Instant now) {
    LocalDate visitDate = schedule.workDate();
    if (effectiveClass == PatientClass.PERSONAL
        && visitDate.isAfter(now.atZone(zone).toLocalDate().plusDays(PERSONAL_ADVANCE_DAYS))) {
      return false;
    }
    if (!product.specialtyIds().isEmpty()
        && !product.specialtyIds().contains(schedule.specialtyId())) {
      return false;
    }
    if (product.target() != TargetGender.BOTH
        && !product.target().name().equals(patient.gender().name())) {
      return false;
    }
    if (visitDate.isBefore(patient.dateOfBirth())
        || (product.minAge() != null
            && visitDate.isBefore(patient.dateOfBirth().plusYears(product.minAge())))
        || (product.maxAge() != null
            && !visitDate.isBefore(patient.dateOfBirth().plusYears(product.maxAge() + 1L)))) {
      return false;
    }
    return true;
  }

  private record AttemptOutcome(WaitlistOfferMessage offer, boolean stopSchedule) {
    static AttemptOutcome skip() {
      return new AttemptOutcome(null, false);
    }

    static AttemptOutcome stop() {
      return new AttemptOutcome(null, true);
    }

    static AttemptOutcome offered(WaitlistOfferMessage offer) {
      return new AttemptOutcome(offer, false);
    }
  }
}
