package com.se100.clinic.appointment;

import com.se100.clinic.appointment.AppointmentSlotReleased.ReleaseCause;
import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.appointment.WaitlistDtos.CreateWaitlistRequest;
import com.se100.clinic.appointment.WaitlistDtos.WaitlistItem;
import com.se100.clinic.appointment.enums.AppointmentAction;
import com.se100.clinic.appointment.enums.AppointmentActor;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.catalog.CatalogBookingService.Product;
import com.se100.clinic.catalog.enums.TargetGender;
import com.se100.clinic.company.CompanyBookingPolicyService;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.patient.PatientBookingService.BookingProfile;
import com.se100.clinic.patient.enums.PatientClass;
import com.se100.clinic.schedule.ScheduleAvailabilityService;
import com.se100.clinic.schedule.ScheduleDtos.AvailableWindow;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleErrorCode;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.schedule.ScheduleService.BookingSchedule;
import com.se100.clinic.schedule.enums.ScheduleStatus;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.DbErrors;
import com.se100.clinic.shared.error.NotFoundException;
import com.se100.clinic.violation.BookingRestrictionService;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

/**
 * Patient-facing waitlist operations (WAIT-01, WAIT-02, WAIT-03 confirmation & cancellation). Owns
 * {@code appointment_waitlists} writes and keeps lock ordering strictly {@code Patient -> Schedule
 * -> Waitlist -> Appointment}.
 */
@Service
@Validated
public class WaitlistService {

  public static final Set<String> SORTABLE_FIELDS =
      Set.of("createdAt", "requestedStartAt", "priority");
  public static final Sort DEFAULT_SORT = Sort.unsorted();

  private static final int PERSONAL_ADVANCE_DAYS = 30;
  private static final long SLOT_SECONDS = 600L;

  private final PatientBookingService patients;
  private final BookingRestrictionService restrictions;
  private final CompanyBookingPolicyService corporatePolicy;
  private final CatalogBookingService catalog;
  private final ScheduleService schedules;
  private final ScheduleAvailabilityService availability;
  private final AppointmentWaitlistRepository waitlists;
  private final WaitlistQueries queries;
  private final AppointmentRepository appointments;
  private final AppointmentReservationService reservations;
  private final AppointmentBookingService booking;
  private final EntityManager entityManager;
  private final ApplicationEventPublisher events;
  private final Clock clock;
  private final ZoneId zone;

  public WaitlistService(
      PatientBookingService patients,
      BookingRestrictionService restrictions,
      CompanyBookingPolicyService corporatePolicy,
      CatalogBookingService catalog,
      ScheduleService schedules,
      ScheduleAvailabilityService availability,
      AppointmentWaitlistRepository waitlists,
      WaitlistQueries queries,
      AppointmentRepository appointments,
      AppointmentReservationService reservations,
      AppointmentBookingService booking,
      EntityManager entityManager,
      ApplicationEventPublisher events,
      Clock clock,
      @Value("${app.timezone}") String timezone) {
    this.patients = patients;
    this.restrictions = restrictions;
    this.corporatePolicy = corporatePolicy;
    this.catalog = catalog;
    this.schedules = schedules;
    this.availability = availability;
    this.waitlists = waitlists;
    this.queries = queries;
    this.appointments = appointments;
    this.reservations = reservations;
    this.booking = booking;
    this.entityManager = entityManager;
    this.events = events;
    this.clock = clock;
    this.zone = ZoneId.of(timezone);
  }

  /** Registers the signed-in patient on the waitlist for a full schedule or full time window. */
  @Transactional
  public WaitlistItem register(
      @NotNull Long userId, @NotNull @Valid CreateWaitlistRequest request) {
    // Lock order: Patient first, then Product/Schedule, then Waitlist.
    BookingProfile patient =
        patients.lockForUser(userId).orElseThrow(WaitlistService::profileRequired);
    PatientClass effectiveClass =
        corporatePolicy.effectiveClass(patient.id(), patient.patientClass());
    Instant now = clock.instant();
    requireNotRestricted(patient.id(), now);

    Product product = lockProduct(request);
    BookingSchedule lockedSchedule = schedules.lockForBooking(request.schedulePublicId());
    ScheduleResponse schedule = lockedSchedule.schedule();

    if (schedule.status() != ScheduleStatus.OPEN) {
      throw new ConflictException(
          ScheduleErrorCode.SCHEDULE_NOT_OPEN, "Ca khám không còn mở để đăng ký chờ");
    }
    if (!schedule.clinicId().equals(request.clinicId())
        || !schedule.doctorId().equals(request.doctorId())) {
      throw new ConflictException(
          BookingErrorCode.BOOKING_SCHEDULE_CHANGED, "Ca khám đã đổi bác sĩ hoặc cơ sở");
    }

    WindowBounds window = resolveWindow(schedule, request, product.durationMinutes(), now);
    LocalDate visitDate = schedule.workDate();
    if (effectiveClass == PatientClass.PERSONAL
        && visitDate.isAfter(now.atZone(zone).toLocalDate().plusDays(PERSONAL_ADVANCE_DAYS))) {
      throw new BusinessException(
          BookingErrorCode.BOOKING_DATE_LIMIT,
          "Bệnh nhân cá nhân chỉ được đăng ký trước tối đa 30 ngày");
    }
    requireSpecialty(product, schedule.specialtyId());
    requireGender(patient, product);
    requireAge(patient, product, visitDate);

    // Must be a potentially bookable window (not admin-blocked across the entire range).
    if (!availability.hasPotentialWindow(
        lockedSchedule.id(), window.start(), window.end(), product.durationMinutes())) {
      throw new ConflictException(
          ScheduleErrorCode.SLOT_UNAVAILABLE, "Khung giờ này đang bị chặn, không thể đăng ký chờ");
    }

    // WAIT-01 edge case: if any slot in the requested range is still free, disallow waitlist.
    List<AvailableWindow> freeWindows =
        availability.availableWindows(lockedSchedule.id(), product.durationMinutes(), now);
    boolean hasAvailableFit =
        freeWindows.stream()
            .anyMatch(
                w -> !w.startAt().isBefore(window.start()) && !w.endAt().isAfter(window.end()));
    if (hasAvailableFit) {
      throw new ConflictException(
          WaitlistErrorCode.WAITLIST_SLOT_AVAILABLE,
          "Khung giờ mong muốn vẫn còn chỗ trống, vui lòng đặt lịch trực tiếp");
    }

    // WAIT-02: prevent duplicate active waitlist registration for the same target and window.
    boolean duplicate =
        product.packageVersionId() != null
            ? waitlists.existsOverlappingActivePackageEntry(
                patient.id(),
                lockedSchedule.id(),
                product.packageVersionId(),
                window.start(),
                window.end())
            : waitlists.existsOverlappingActiveServiceEntry(
                patient.id(),
                lockedSchedule.id(),
                product.serviceId(),
                window.start(),
                window.end());
    if (duplicate) {
      throw duplicateEntry();
    }

    AppointmentWaitlist entry = new AppointmentWaitlist();
    entry.setPatientId(patient.id());
    entry.setScheduleId(lockedSchedule.id());
    entry.setPackageVersionId(product.packageVersionId());
    entry.setServiceId(product.serviceId());
    entry.setRequestedStartAt(window.start());
    entry.setRequestedEndAt(window.end());
    entry.setPriority(corporatePolicy.priorityForPatient(patient.id()));
    entry.setStatus(WaitlistStatus.WAITING);

    try {
      waitlists.saveAndFlush(entry);
    } catch (DataIntegrityViolationException error) {
      if (DbErrors.isUniqueViolation(error)) {
        throw duplicateEntry();
      }
      throw error;
    }

    return queries
        .findOne(entry.getPublicId(), patient.id())
        .orElseThrow(WaitlistService::notFound);
  }

  @Transactional(readOnly = true)
  public Page<WaitlistItem> listMine(Long userId, WaitlistStatus status, Pageable pageable) {
    BookingProfile patient = patients.forUser(userId).orElseThrow(WaitlistService::profileRequired);
    return queries.forPatient(patient.id(), status, pageable);
  }

  @Transactional(readOnly = true)
  public WaitlistItem getMine(Long userId, UUID publicId) {
    BookingProfile patient = patients.forUser(userId).orElseThrow(WaitlistService::profileRequired);
    return queries.findOne(publicId, patient.id()).orElseThrow(WaitlistService::notFound);
  }

  /**
   * Confirms an active waitlist offer within its response window (WAIT-03). Converts the HELD
   * appointment to CONFIRMED and waitlist entry to BOOKED when no deposit is required; rejects
   * expired offers or offers requiring VNPAY deposit payment.
   */
  @Transactional
  public Ticket confirmOffer(@NotNull Long userId, @NotNull UUID publicId) {
    BookingProfile patient =
        patients.lockForUser(userId).orElseThrow(WaitlistService::profileRequired);
    Instant now = clock.instant();
    requireNotRestricted(patient.id(), now);

    AppointmentWaitlist lookup =
        waitlists
            .findByPublicIdAndPatientId(publicId, patient.id())
            .orElseThrow(WaitlistService::notFound);
    // Lock Schedule before Waitlist/Appointment to maintain strict global lock ordering.
    schedules.lockForBookingChange(lookup.getScheduleId());
    AppointmentWaitlist entry =
        waitlists.findForUpdateById(lookup.getId()).orElseThrow(WaitlistService::notFound);

    if (entry.getStatus() == WaitlistStatus.BOOKED && entry.getOfferedAppointmentId() != null) {
      Appointment existing =
          appointments
              .findById(entry.getOfferedAppointmentId())
              .orElseThrow(WaitlistService::notFound);
      return booking.ticketFor(existing, schedules.getById(existing.getScheduleId()));
    }
    if (entry.getStatus() == WaitlistStatus.EXPIRED) {
      throw offerExpired();
    }
    if (entry.getStatus() != WaitlistStatus.OFFERED || entry.getOfferedAppointmentId() == null) {
      throw new ConflictException(
          WaitlistErrorCode.WAITLIST_NOT_OFFERED,
          "Mục chờ không ở trạng thái đang giữ chỗ chờ xác nhận");
    }
    if (entry.getOfferExpiresAt() == null || !entry.getOfferExpiresAt().isAfter(now)) {
      throw offerExpired();
    }

    Appointment appointment =
        appointments
            .findForUpdateById(entry.getOfferedAppointmentId())
            .orElseThrow(WaitlistService::notFound);
    if (appointment.getStatus() == AppointmentStatus.EXPIRED
        || appointment.getHoldExpiresAt() == null
        || !appointment.getHoldExpiresAt().isAfter(now)
        || !appointment.getStartAt().isAfter(now)) {
      throw offerExpired();
    }
    if (appointment.getStatus() != AppointmentStatus.HELD) {
      throw new ConflictException(
          WaitlistErrorCode.WAITLIST_NOT_OFFERED,
          "Lịch giữ chỗ không còn ở trạng thái chờ xác nhận");
    }
    if (appointment.getDepositRequired().signum() > 0) {
      throw new ConflictException(
          WaitlistErrorCode.WAITLIST_DEPOSIT_REQUIRED,
          "Lịch hẹn cần thanh toán tiền tạm ứng qua VNPAY để xác nhận");
    }

    ScheduleResponse schedule = schedules.getById(appointment.getScheduleId());
    requireNoConflict(
        patient.id(),
        schedule,
        appointment.getStartAt(),
        appointment.getEndAt(),
        now,
        appointment.getId());

    AppointmentHistory history = new AppointmentHistory();
    history.setAppointment(appointment);
    history.setAction(AppointmentAction.CONFIRMED);
    history.setActor(AppointmentActor.PATIENT);
    history.setActorPatientId(patient.id());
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

    entry.setStatus(WaitlistStatus.BOOKED);
    entityManager.flush();

    return booking.ticketFor(appointment, schedule);
  }

  /**
   * Cancels a WAITING entry, or declines an active OFFERED hold (cancelling its HELD appointment
   * and releasing its slots, which invites the next eligible waiting patient).
   */
  @Transactional
  public void cancel(@NotNull Long userId, @NotNull UUID publicId) {
    BookingProfile patient =
        patients.lockForUser(userId).orElseThrow(WaitlistService::profileRequired);
    AppointmentWaitlist lookup =
        waitlists
            .findByPublicIdAndPatientId(publicId, patient.id())
            .orElseThrow(WaitlistService::notFound);
    schedules.lockForBookingChange(lookup.getScheduleId());
    AppointmentWaitlist entry =
        waitlists.findForUpdateById(lookup.getId()).orElseThrow(WaitlistService::notFound);

    if (entry.getStatus() == WaitlistStatus.CANCELLED) {
      return;
    }
    if (entry.getStatus() != WaitlistStatus.WAITING
        && entry.getStatus() != WaitlistStatus.OFFERED) {
      throw new ConflictException(
          WaitlistErrorCode.WAITLIST_NOT_CANCELLABLE,
          "Không thể hủy mục chờ ở trạng thái hiện tại");
    }

    if (entry.getStatus() == WaitlistStatus.OFFERED && entry.getOfferedAppointmentId() != null) {
      Appointment appointment =
          appointments.findForUpdateById(entry.getOfferedAppointmentId()).orElse(null);
      if (appointment != null && appointment.getStatus() == AppointmentStatus.HELD) {
        AppointmentHistory history = new AppointmentHistory();
        history.setAppointment(appointment);
        history.setAction(AppointmentAction.CANCELLED);
        history.setActor(AppointmentActor.PATIENT);
        history.setActorPatientId(patient.id());
        history.setOldStatus(appointment.getStatus());
        history.setOldScheduleId(appointment.getScheduleId());
        history.setOldStartAt(appointment.getStartAt());
        history.setOldEndAt(appointment.getEndAt());
        history.setReason("Bệnh nhân từ chối lời mời danh sách chờ");

        appointment.setStatus(AppointmentStatus.CANCELLED);
        appointment.setHoldExpiresAt(null);

        history.setNewStatus(appointment.getStatus());
        history.setNewScheduleId(appointment.getScheduleId());
        history.setNewStartAt(appointment.getStartAt());
        history.setNewEndAt(appointment.getEndAt());
        entityManager.persist(history);
        reservations.release(appointment.getId());
        events.publishEvent(
            new AppointmentSlotReleased(
                appointment.getId(),
                appointment.getScheduleId(),
                appointment.getStartAt(),
                appointment.getEndAt(),
                ReleaseCause.CANCELLED));
      }
    }

    entry.setStatus(WaitlistStatus.CANCELLED);
    entityManager.flush();
  }

  private WindowBounds resolveWindow(
      ScheduleResponse schedule, CreateWaitlistRequest request, int durationMinutes, Instant now) {
    Instant start = request.requestedStartAt();
    Instant end = request.requestedEndAt();
    long durationSeconds = durationMinutes * 60L;

    if (start == null && end != null) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_WINDOW, "Cần chọn giờ bắt đầu khi chỉ định giờ kết thúc");
    }

    if (start == null) {
      // Whole shift waitlist: start from the first future 10-minute boundary inside the shift.
      start = firstFutureSlotStart(schedule.startAt(), now);
      end = schedule.endAt();
      if (!end.isAfter(start) || Duration.between(start, end).getSeconds() < durationSeconds) {
        throw new BusinessException(
            BookingErrorCode.BOOKING_START_IN_PAST, "Khung giờ của ca khám đã qua");
      }
      return new WindowBounds(start, end);
    }

    if (end == null) {
      end = start.plusSeconds(durationSeconds);
    }
    if (!start.isAfter(now)) {
      throw new BusinessException(BookingErrorCode.BOOKING_START_IN_PAST, "Khung giờ khám đã qua");
    }
    if (!end.isAfter(start) || Duration.between(start, end).getSeconds() < durationSeconds) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_WINDOW,
          "Khung giờ mong muốn phải đủ tối thiểu " + durationMinutes + " phút");
    }
    if (start.isBefore(schedule.startAt()) || end.isAfter(schedule.endAt())) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_WINDOW,
          "Khung giờ mong muốn phải nằm trong giờ làm việc của ca");
    }
    long startOffset = Duration.between(schedule.startAt(), start).getSeconds();
    long endOffset = Duration.between(schedule.startAt(), end).getSeconds();
    if (startOffset % SLOT_SECONDS != 0 || endOffset % SLOT_SECONDS != 0) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_WINDOW, "Khung giờ mong muốn phải khớp bước 10 phút của ca");
    }
    return new WindowBounds(start, end);
  }

  private static Instant firstFutureSlotStart(Instant scheduleStart, Instant now) {
    if (scheduleStart.isAfter(now)) {
      return scheduleStart;
    }
    long elapsed = Duration.between(scheduleStart, now).getSeconds();
    long steps = (elapsed / SLOT_SECONDS) + 1;
    return scheduleStart.plusSeconds(steps * SLOT_SECONDS);
  }

  private Product lockProduct(CreateWaitlistRequest request) {
    if (request.packagePublicId() != null
        && request.servicePublicId() == null
        && request.packageVersion() != null
        && !request.packageVersion().isBlank()) {
      return catalog.lockPackageForBooking(request.packagePublicId(), request.packageVersion());
    }
    if (request.servicePublicId() != null
        && request.packagePublicId() == null
        && request.packageVersion() == null) {
      return catalog.lockServiceForBooking(request.servicePublicId());
    }
    throw new BusinessException(
        BookingErrorCode.INVALID_BOOKING_PRODUCT,
        "Chọn một dịch vụ lẻ hoặc gói khám kèm phiên bản hợp lệ");
  }

  private void requireNotRestricted(Long patientId, Instant now) {
    restrictions
        .restrictedUntil(patientId, now)
        .ifPresent(
            until -> {
              throw new BusinessException(
                  BookingErrorCode.ONLINE_BOOKING_RESTRICTED,
                  "Quyền đặt lịch trực tuyến bị khóa đến " + until);
            });
  }

  private void requireNoConflict(
      Long patientId,
      ScheduleResponse schedule,
      Instant startAt,
      Instant endAt,
      Instant now,
      Long excludedId) {
    if (appointments.overlaps(patientId, startAt, endAt, now, excludedId)) {
      throw new ConflictException(
          BookingErrorCode.APPOINTMENT_OVERLAP, "Bệnh nhân đã có lịch hẹn trùng giờ");
    }
    LocalDate date = schedule.workDate();
    List<Long> sameDay =
        appointments.activeScheduleIds(
            patientId,
            date.atStartOfDay(zone).toInstant(),
            date.plusDays(1).atStartOfDay(zone).toInstant(),
            now,
            excludedId);
    if (schedules.hasScheduleAtOtherClinic(sameDay, schedule)) {
      throw new ConflictException(
          BookingErrorCode.APPOINTMENT_OTHER_CLINIC_SAME_SHIFT,
          "Bệnh nhân đã có lịch hẹn ở cơ sở khác trong cùng ca");
    }
  }

  private static void requireSpecialty(Product product, Long specialtyId) {
    if (!product.specialtyIds().isEmpty() && !product.specialtyIds().contains(specialtyId)) {
      throw new ConflictException(
          BookingErrorCode.BOOKING_SPECIALTY_MISMATCH,
          "Chuyên khoa của ca không nhận gói khám này");
    }
  }

  private static void requireGender(BookingProfile patient, Product product) {
    if (product.target() != TargetGender.BOTH
        && !product.target().name().equals(patient.gender().name())) {
      throw ineligibleProduct();
    }
  }

  private static void requireAge(BookingProfile patient, Product product, LocalDate visitDate) {
    if (visitDate.isBefore(patient.dateOfBirth())
        || (product.minAge() != null
            && visitDate.isBefore(patient.dateOfBirth().plusYears(product.minAge())))
        || (product.maxAge() != null
            && !visitDate.isBefore(patient.dateOfBirth().plusYears(product.maxAge() + 1L)))) {
      throw ineligibleProduct();
    }
  }

  private static ConflictException ineligibleProduct() {
    return new ConflictException(
        BookingErrorCode.BOOKING_PRODUCT_INELIGIBLE,
        "Gói khám hoặc dịch vụ không phù hợp độ tuổi hoặc giới tính");
  }

  private static ConflictException duplicateEntry() {
    return new ConflictException(
        WaitlistErrorCode.WAITLIST_DUPLICATE,
        "Bạn đã đăng ký danh sách chờ cho mục tiêu và khung giờ này");
  }

  private static ConflictException offerExpired() {
    return new ConflictException(
        WaitlistErrorCode.WAITLIST_OFFER_EXPIRED, "Hạn xác nhận giữ chỗ đã hết");
  }

  private static ConflictException profileRequired() {
    return new ConflictException(
        BookingErrorCode.PATIENT_PROFILE_REQUIRED, "Cần hồ sơ bệnh nhân để đăng ký danh sách chờ");
  }

  private static NotFoundException notFound() {
    return new NotFoundException(
        WaitlistErrorCode.WAITLIST_NOT_FOUND, "Không tìm thấy đăng ký danh sách chờ");
  }

  private record WindowBounds(Instant start, Instant end) {}
}
