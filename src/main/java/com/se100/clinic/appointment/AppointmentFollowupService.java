package com.se100.clinic.appointment;

import com.se100.clinic.appointment.AppointmentBookingService.FollowupTerms;
import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import com.se100.clinic.doctor.DoctorSchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.schedule.ScheduleAvailabilityService;
import com.se100.clinic.schedule.ScheduleDtos.AvailableWindow;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.schedule.enums.ScheduleStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>PUBLIC</b> — follow-up appointments made by the doctor of a visit (EXAM-08). The examination
 * module decides who may ask; this service books through the normal booking path, so capacity,
 * overlap and same-shift rules are the ones every other booking meets.
 */
@Service
@RequiredArgsConstructor
public class AppointmentFollowupService {

  /** How far ahead a doctor may book a follow-up. The 30-day limit of patients does not apply. */
  public static final long MAX_ADVANCE_DAYS = 90;

  private final AppointmentRepository appointments;
  private final AppointmentBookingService booking;
  private final PatientBookingService patients;
  private final ScheduleService schedules;
  private final ScheduleAvailabilityService availability;
  private final DoctorSchedulingService doctors;
  private final FacilitySchedulingService facilities;
  private final Clock clock;

  /** A follow-up as the patient and the doctor see it. */
  public record Followup(
      UUID appointmentPublicId,
      String code,
      Instant startAt,
      Instant endAt,
      String doctorName,
      String clinicName,
      String note) {}

  /** A free window of the visit's doctor. */
  public record Window(Instant startAt, Instant endAt) {}

  /** The follow-up and whether this call created it. */
  public record Created(Followup followup, boolean created) {}

  @Transactional(readOnly = true)
  public Optional<Followup> find(Long visitId) {
    return appointments.findLiveFollowup(visitId).map(this::followup);
  }

  /** Free windows of the doctor of the original appointment, at the same clinic, on one day. */
  @Transactional(readOnly = true)
  public List<Window> availability(Long appointmentId, LocalDate date) {
    Appointment original = original(appointmentId);
    ScheduleResponse base = schedules.getById(original.getScheduleId());
    Instant now = clock.instant();
    int minutes = minutes(original);
    return schedulesOf(base, date).stream()
        .flatMap(schedule -> availability.availableWindows(schedule.id(), minutes, now).stream())
        .map(window -> new Window(window.startAt(), window.endAt()))
        .sorted(Comparator.comparing(Window::startAt))
        .toList();
  }

  /**
   * Books the follow-up of a visit, once. A second call returns the follow-up that exists. The
   * patient row is locked first, as by every booking, which also serializes two doctors' clicks.
   */
  @Transactional
  public Created create(Long appointmentId, Long visitId, Instant startAt, String note) {
    Appointment original = original(appointmentId);
    patients.lockForPatient(original.getPatientId());
    Optional<Followup> existing = find(visitId);
    if (existing.isPresent()) {
      return new Created(existing.get(), false);
    }
    Instant now = clock.instant();
    if (!startAt.isAfter(now)) {
      throw new BusinessException(BookingErrorCode.BOOKING_START_IN_PAST, "Giờ tái khám đã qua");
    }
    ScheduleResponse base = schedules.getById(original.getScheduleId());
    LocalDate day = startAt.atZone(clock.getZone()).toLocalDate();
    if (day.isAfter(now.atZone(clock.getZone()).toLocalDate().plusDays(MAX_ADVANCE_DAYS))) {
      throw new BusinessException(
          BookingErrorCode.FOLLOWUP_TOO_FAR,
          "Chỉ được hẹn tái khám trước tối đa " + MAX_ADVANCE_DAYS + " ngày");
    }
    int minutes = minutes(original);
    ScheduleRef schedule =
        schedulesOf(base, day).stream()
            .filter(s -> !startAt.isBefore(s.startAt()) && startAt.isBefore(s.endAt()))
            .findFirst()
            .orElseThrow(AppointmentFollowupService::unavailable);
    boolean free =
        availability.availableWindows(schedule.id(), minutes, now).stream()
            .map(AvailableWindow::startAt)
            .anyMatch(startAt::equals);
    if (!free) {
      throw unavailable();
    }
    var ticket =
        booking.bookFollowup(
            original.getPatientId(),
            new CreateRequest(
                schedule.publicId(), base.clinicId(), base.doctorId(), startAt, null, null, null),
            new FollowupTerms(
                visitId,
                original.getPackageVersionId(),
                original.getServiceId(),
                note,
                MAX_ADVANCE_DAYS));
    return new Created(
        new Followup(
            ticket.publicId(),
            ticket.code(),
            ticket.startAt(),
            ticket.endAt(),
            ticket.doctorName(),
            ticket.clinicName(),
            note),
        true);
  }

  private record ScheduleRef(Long id, UUID publicId, Instant startAt, Instant endAt) {}

  private List<ScheduleRef> schedulesOf(ScheduleResponse base, LocalDate date) {
    return schedules
        .list(
            base.doctorId(),
            base.clinicId(),
            null,
            date,
            date,
            ScheduleStatus.OPEN,
            null,
            PageRequest.of(0, 20))
        .map(
            s ->
                new ScheduleRef(schedules.idOf(s.publicId()), s.publicId(), s.startAt(), s.endAt()))
        .getContent();
  }

  private Followup followup(Appointment appointment) {
    ScheduleResponse schedule = schedules.getById(appointment.getScheduleId());
    return new Followup(
        appointment.getPublicId(),
        appointment.getCode(),
        appointment.getStartAt(),
        appointment.getEndAt(),
        doctors.name(schedule.doctorId()),
        facilities.clinicName(schedule.clinicId()),
        appointment.getNote());
  }

  private Appointment original(Long appointmentId) {
    return appointments
        .findById(appointmentId)
        .orElseThrow(
            () ->
                new NotFoundException(
                    ReservationErrorCode.APPOINTMENT_NOT_FOUND, "Không tìm thấy lịch hẹn"));
  }

  private static int minutes(Appointment original) {
    return Math.toIntExact(
        Duration.between(original.getStartAt(), original.getEndAt()).toMinutes());
  }

  private static ConflictException unavailable() {
    return new ConflictException(
        BookingErrorCode.FOLLOWUP_SLOT_UNAVAILABLE, "Bác sĩ không có lịch trống vào giờ đã chọn");
  }
}
