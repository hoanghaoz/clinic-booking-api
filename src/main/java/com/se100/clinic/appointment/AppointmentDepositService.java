package com.se100.clinic.appointment;

import com.se100.clinic.appointment.enums.AppointmentAction;
import com.se100.clinic.appointment.enums.AppointmentActor;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.doctor.DoctorSchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.notification.dtos.AppointmentConfirmedMessage;
import com.se100.clinic.outbox.OutboxService;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the payment module may ask about an appointment's deposit. */
@Service
@Slf4j
@RequiredArgsConstructor
public class AppointmentDepositService {
  private final AppointmentRepository appointments;
  private final AppointmentWaitlistRepository waitlists;
  private final PatientBookingService patients;
  private final EntityManager entityManager;
  private final BookingProperties properties;
  private final Clock clock;
  private final RabbitTemplate rabbitTemplate;
  private final DoctorSchedulingService doctorSchedulingService;
  private final FacilitySchedulingService facilitySchedulingService;
  private final ScheduleService scheduleService;
  private final OutboxService outboxService;

  /** The latest moment a deposit may be paid; null when the appointment takes none. */
  private static Instant payBefore(Appointment appointment) {
    Instant holdExpiresAt = appointment.getHoldExpiresAt();
    Instant startAt = appointment.getStartAt();
    return switch (appointment.getStatus()) {
      // Rescheduling keeps the hold deadline, which can then fall after the new start.
      case HELD ->
          holdExpiresAt == null || holdExpiresAt.isBefore(startAt) ? holdExpiresAt : startAt;
      case CONFIRMED -> startAt;
      default -> null;
    };
  }

  /** True when online bookings are asked to pay a deposit. */
  public boolean depositsEnabled() {
    return properties.depositPercent() > 0;
  }

  /**
   * Locks one of the patient's appointments and says what deposit it can take now. The caller owns
   * the transaction, so the answer stays true until it commits. The appointment must not have been
   * loaded earlier in that transaction.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public DepositRequest lockForDeposit(UUID publicId, Long patientId) {
    Appointment appointment =
        appointments
            .findForUpdateByPublicIdAndPatientId(publicId, patientId)
            .orElseThrow(
                () ->
                    new NotFoundException(
                        ReservationErrorCode.APPOINTMENT_NOT_FOUND, "Không tìm thấy lịch hẹn"));
    Instant payBefore = payBefore(appointment);
    if (scheduleService.isUnexpectedLeave(appointment.getScheduleId())
        || appointment.getDepositRequired().signum() <= 0
        || payBefore == null
        || !payBefore.isAfter(clock.instant())) {
      throw new ConflictException(
          ReservationErrorCode.APPOINTMENT_NOT_PAYABLE, "Lịch hẹn không còn nhận tiền cọc");
    }
    return new DepositRequest(
        appointment.getId(),
        patientPrice(appointment),
        appointment.getDepositRequired(),
        payBefore);
  }

  /**
   * Locks the appointment a deposit has arrived for and says whether it can still take the money.
   * The caller owns the transaction, and the appointment must not have been loaded earlier in it.
   * The patient is locked first, as by every writer that checks the patient's visits.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public ArrivedDeposit lockForSettlement(Long appointmentId) {
    patients.lockForPatient(appointments.findPatientId(appointmentId).orElseThrow());
    Appointment appointment = appointments.findForUpdateById(appointmentId).orElseThrow();
    boolean accepted =
        !scheduleService.isUnexpectedLeave(appointment.getScheduleId())
            && switch (appointment.getStatus()) {
              case HELD -> holdStillGood(appointment);
              case CONFIRMED, CHECKED_IN, COMPLETED, NO_SHOW -> true;
              case CANCELLED, EXPIRED -> false;
            };
    return new ArrivedDeposit(accepted, appointment.getDepositRequired());
  }

  /** Confirms a held appointment whose deposit is paid; any other state is left as it is. */
  @Transactional(propagation = Propagation.MANDATORY)
  public void confirmPaidHold(Long appointmentId) {
    Appointment appointment = appointments.findForUpdateById(appointmentId).orElseThrow();
    if (appointment.getStatus() != AppointmentStatus.HELD
        || scheduleService.isUnexpectedLeave(appointment.getScheduleId())) {
      return;
    }
    AppointmentHistory history = new AppointmentHistory();
    history.setAppointment(appointment);
    history.setAction(AppointmentAction.CONFIRMED);
    history.setActor(AppointmentActor.SYSTEM);
    history.setOldStatus(appointment.getStatus());
    history.setOldScheduleId(appointment.getScheduleId());
    history.setOldStartAt(appointment.getStartAt());
    history.setOldEndAt(appointment.getEndAt());
    appointment.setStatus(AppointmentStatus.CONFIRMED);
    appointment.setHoldExpiresAt(null);
    history.setNewStatus(appointment.getStatus());
    history.setNewScheduleId(appointment.getScheduleId());
    history.setNewStartAt(appointment.getStartAt());
    history.setNewEndAt(appointment.getEndAt());
    entityManager.persist(history);
    waitlists.transitionOfferedByAppointmentId(
        appointmentId, WaitlistStatus.BOOKED, clock.instant());
    var schedule = scheduleService.getById(appointment.getScheduleId());
    var doctorName = doctorSchedulingService.name(schedule.doctorId());
    var clinicName = facilitySchedulingService.clinicName(schedule.clinicId());
    outboxService.createOutboxMessage(
        AppointmentConfirmedMessage.of(
            appointment.getPatientId(),
            appointment.getCode(),
            appointment.getStartAt(),
            doctorName,
            clinicName,
            appointment.getPreparationSnapshot()),
        RabbitMQConfig.EXCHANGE,
        RabbitMQConfig.APPOINTMENT_CONFIRMED_ROUTING_KEY);
  }

  /**
   * A held appointment keeps its slots until it is expired. Once its deadline has passed it no
   * longer counts against the patient's other bookings, so one at the same time may exist.
   */
  private boolean holdStillGood(Appointment appointment) {
    Instant now = clock.instant();
    return (appointment.getHoldExpiresAt() != null && appointment.getHoldExpiresAt().isAfter(now))
        || !appointments.overlaps(
            appointment.getPatientId(),
            appointment.getStartAt(),
            appointment.getEndAt(),
            now,
            appointment.getId());
  }

  /**
   * Locks the appointment with this code for money taken at the desk. It reads only its id before
   * locking, so the state returned is the latest committed one.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public LockedCounterAppointment lockForCounter(String code) {
    Long id =
        appointments
            .findIdByCode(code.strip().toUpperCase(Locale.ROOT))
            .orElseThrow(AppointmentDepositService::appointmentNotFound);
    boolean depositAccepted = lockForSettlement(id).accepted();
    Appointment appointment = appointments.findForUpdateById(id).orElseThrow();
    return new LockedCounterAppointment(
        id,
        scheduleService.getById(appointment.getScheduleId()).clinicId(),
        appointment.getStatus(),
        depositAccepted,
        appointment.getDepositRequired(),
        patientPrice(appointment),
        appointment.getPatientId());
  }

  /** What a visit costs the patient and who the patient is. */
  @Transactional(readOnly = true)
  public VisitCharge chargeOf(Long appointmentId) {
    Appointment appointment =
        appointments
            .findById(appointmentId)
            .orElseThrow(AppointmentDepositService::appointmentNotFound);
    return new VisitCharge(
        patientPrice(appointment), appointment.getDepositRequired(), appointment.getPatientId());
  }

  /** The public id of an appointment, empty when it is not this patient's. */
  @Transactional(readOnly = true)
  public Optional<UUID> publicIdForPatient(Long appointmentId, Long patientId) {
    return appointments.findPublicId(appointmentId, patientId);
  }

  /**
   * What the patient pays for the visit itself: the price fixed at booking, or nothing when a
   * corporate contract covers it. Services added during the visit are not part of it.
   */
  @Transactional(readOnly = true)
  public BigDecimal patientPrice(Long appointmentId) {
    return appointments
        .findById(appointmentId)
        .map(AppointmentDepositService::patientPrice)
        .orElseThrow(AppointmentDepositService::appointmentNotFound);
  }

  /** The agreed package price the company owes, empty when no contract covers the appointment. */
  @Transactional(readOnly = true)
  public Optional<CorporatePrice> corporatePrice(Long appointmentId) {
    return appointments
        .findById(appointmentId)
        .filter(a -> a.getContractMemberId() != null)
        .map(a -> new CorporatePrice(a.getContractMemberId(), a.getPriceSnapshot()));
  }

  private static BigDecimal patientPrice(Appointment appointment) {
    return appointment.getContractMemberId() == null
        ? appointment.getPriceSnapshot()
        : BigDecimal.ZERO;
  }

  private static NotFoundException appointmentNotFound() {
    return new NotFoundException(
        ReservationErrorCode.APPOINTMENT_NOT_FOUND, "Không tìm thấy lịch hẹn");
  }

  public record CorporatePrice(Long contractMemberId, BigDecimal price) {}

  /**
   * @param price what the patient pays for the visit, 0 under a corporate contract
   * @param depositRequired the whole deposit of the appointment
   */
  public record VisitCharge(BigDecimal price, BigDecimal depositRequired, Long patientId) {}

  /**
   * @param depositAccepted false when the appointment is closed, or its time is no longer free
   * @param depositRequired the whole deposit
   * @param price what the patient pays for the visit, 0 under a corporate contract
   */
  public record LockedCounterAppointment(
      Long id,
      Long clinicId,
      AppointmentStatus status,
      boolean depositAccepted,
      BigDecimal depositRequired,
      BigDecimal price,
      Long patientId) {}

  /**
   * Finds the appointment a patient names by its code, for staff at the desk. The code is matched
   * without regard to case or surrounding spaces. Nothing is locked: take the lock with {@link
   * #lockForSettlement} before changing anything.
   */
  @Transactional(readOnly = true)
  public CounterAppointment findForCounter(String code) {
    Appointment appointment =
        code == null
            ? null
            : appointments.findByCode(code.strip().toUpperCase(Locale.ROOT)).orElse(null);
    if (appointment == null) {
      throw new NotFoundException(
          ReservationErrorCode.APPOINTMENT_NOT_FOUND, "Không tìm thấy lịch hẹn");
    }
    Long clinicId = scheduleService.getById(appointment.getScheduleId()).clinicId();
    return new CounterAppointment(appointment.getId(), clinicId, appointment.getStatus());
  }

  /**
   * @param clinicId the clinic the appointment is booked at
   */
  public record CounterAppointment(Long id, Long clinicId, AppointmentStatus status) {}

  /**
   * @param price what the patient's invoice charges for the visit, 0 under a corporate contract
   * @param depositRequired the whole deposit, including anything already paid
   * @param payBefore the start of the visit, or the end of the hold when that comes first
   */
  public record DepositRequest(
      Long appointmentId, BigDecimal price, BigDecimal depositRequired, Instant payBefore) {}

  /**
   * @param accepted false when the appointment is closed, or its time is no longer free
   * @param depositRequired the whole deposit
   */
  public record ArrivedDeposit(boolean accepted, BigDecimal depositRequired) {}
}
