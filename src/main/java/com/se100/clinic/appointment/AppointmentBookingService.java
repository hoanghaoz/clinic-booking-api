package com.se100.clinic.appointment;

import com.se100.clinic.appointment.BookingDtos.Availability;
import com.se100.clinic.appointment.BookingDtos.CorporateAppointment;
import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import com.se100.clinic.appointment.BookingDtos.ReceptionReference;
import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.appointment.enums.AppointmentAction;
import com.se100.clinic.appointment.enums.AppointmentActor;
import com.se100.clinic.appointment.enums.AppointmentSource;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.catalog.CatalogBookingService.Product;
import com.se100.clinic.catalog.enums.TargetGender;
import com.se100.clinic.company.CompanyBookingPolicyService;
import com.se100.clinic.company.CompanyDtos.BookingTerms;
import com.se100.clinic.company.CompanyDtos.ScheduleRequest;
import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.doctor.DoctorSchedulingService;
import com.se100.clinic.facility.FacilitySchedulingService;
import com.se100.clinic.notification.dtos.AppointmentConfirmedMessage;
import com.se100.clinic.outbox.OutboxService;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.patient.PatientBookingService.BookingProfile;
import com.se100.clinic.patient.PatientPricingService;
import com.se100.clinic.patient.enums.PatientClass;
import com.se100.clinic.schedule.ScheduleAvailabilityService;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleErrorCode;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.schedule.ScheduleService.BookingSchedule;
import com.se100.clinic.shared.error.BusinessException;
import com.se100.clinic.shared.error.ConflictException;
import com.se100.clinic.shared.error.NotFoundException;
import com.se100.clinic.violation.BookingRestrictionService;
import jakarta.persistence.EntityManager;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

@Service
@Validated
@RequiredArgsConstructor
@Slf4j
public class AppointmentBookingService {
  private static final int PERSONAL_ADVANCE_DAYS = 30;
  static final String CANCELLATION_POLICY =
      """
      {"freeCancellationHours":24,"eligibleDepositRefundPercent":100}
      """;

  private final PatientBookingService patients;
  private final BookingRestrictionService restrictions;
  private final CatalogBookingService catalog;
  private final ScheduleService schedules;
  private final ScheduleAvailabilityService availability;
  private final AppointmentRepository appointments;
  private final AppointmentReservationService reservations;
  private final DoctorSchedulingService doctors;
  private final FacilitySchedulingService facilities;
  private final EntityManager entityManager;
  private final BookingProperties properties;
  // The app time zone comes from the Clock bean (app.timezone).
  private final Clock clock;
  private final PatientPricingService pricing;
  private final CompanyBookingPolicyService corporatePolicy;
  private final RabbitTemplate rabbitTemplate;
  private final OutboxService outboxService;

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

  private static BusinessException invalidProduct() {
    return new BusinessException(
        BookingErrorCode.INVALID_BOOKING_PRODUCT,
        "Chọn một dịch vụ hoặc gói khám kèm phiên bản và thời lượng phù hợp");
  }

  private static ConflictException ineligibleProduct() {
    return new ConflictException(
        BookingErrorCode.BOOKING_PRODUCT_INELIGIBLE,
        "Gói khám hoặc dịch vụ không phù hợp độ tuổi hoặc giới tính");
  }

  private static ConflictException profileRequired() {
    return new ConflictException(
        BookingErrorCode.PATIENT_PROFILE_REQUIRED, "Cần hồ sơ bệnh nhân để đặt lịch");
  }

  private static NotFoundException notFound() {
    return new NotFoundException(
        ReservationErrorCode.APPOINTMENT_NOT_FOUND, "Không tìm thấy lịch hẹn");
  }

  @Transactional(readOnly = true)
  public Page<Availability> available(
      Long userId,
      Long clinicId,
      Long doctorId,
      Long specialtyId,
      UUID packagePublicId,
      UUID servicePublicId,
      Integer durationMinutes,
      LocalDate fromDate,
      LocalDate toDate,
      Pageable pageable) {
    requireValidSearch(packagePublicId, servicePublicId, fromDate, toDate);
    BookingProfile patient =
        patients.forUser(userId).orElseThrow(AppointmentBookingService::profileRequired);
    patient = effectiveProfile(patient);
    Instant now = Instant.now();
    requireOnlineBooking(patient, now);
    LocalDate latest = lastBookableDate(patient, now);
    LocalDate today = now.atZone(clock.getZone()).toLocalDate();
    LocalDate first = fromDate.isBefore(today) ? today : fromDate;
    LocalDate last = toDate.isAfter(latest) ? latest : toDate;
    Product product = product(packagePublicId, servicePublicId);
    int minutes = durationMinutes == null ? 20 : durationMinutes;
    if (product != null) {
      if (durationMinutes != null && minutes != product.durationMinutes()) {
        throw invalidProduct();
      }
      minutes = product.durationMinutes();
      requireGender(patient, product);
      if (product.minAge() != null) {
        LocalDate minimum = patient.dateOfBirth().plusYears(product.minAge());
        first = first.isBefore(minimum) ? minimum : first;
      }
      if (product.maxAge() != null) {
        LocalDate maximum = patient.dateOfBirth().plusYears(product.maxAge() + 1L).minusDays(1);
        last = last.isAfter(maximum) ? maximum : last;
      }
    }
    return search(
        doctorId,
        clinicId,
        specialtyIds(specialtyId, packagePublicId, product),
        first,
        last,
        minutes,
        product,
        patient.patientClass(),
        pageable);
  }

  /**
   * Slots for someone who is only looking. A patient gets what {@link #available} gives. A guest,
   * or an account with no patient profile yet, gets the standard price within the personal date
   * limit; gender, age and restrictions are checked when booking.
   */
  @Transactional(readOnly = true)
  public Page<Availability> availableToView(
      Long userId,
      Long clinicId,
      Long doctorId,
      Long specialtyId,
      UUID packagePublicId,
      UUID servicePublicId,
      LocalDate fromDate,
      LocalDate toDate,
      Pageable pageable) {
    if (userId != null && patients.forUser(userId).isPresent()) {
      return available(
          userId,
          clinicId,
          doctorId,
          specialtyId,
          packagePublicId,
          servicePublicId,
          null,
          fromDate,
          toDate,
          pageable);
    }
    requireValidSearch(packagePublicId, servicePublicId, fromDate, toDate);
    LocalDate today = LocalDate.now(clock);
    LocalDate latest = today.plusDays(PERSONAL_ADVANCE_DAYS);
    Product product = product(packagePublicId, servicePublicId);
    return search(
        doctorId,
        clinicId,
        specialtyIds(specialtyId, packagePublicId, product),
        fromDate.isBefore(today) ? today : fromDate,
        toDate.isAfter(latest) ? latest : toDate,
        product == null ? 20 : product.durationMinutes(),
        product,
        PatientClass.PERSONAL,
        pageable);
  }

  private static void requireValidSearch(
      UUID packagePublicId, UUID servicePublicId, LocalDate fromDate, LocalDate toDate) {
    if (fromDate.isAfter(toDate)) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_DATE_RANGE, "fromDate phải trước hoặc bằng toDate");
    }
    if (packagePublicId != null && servicePublicId != null) {
      throw invalidProduct();
    }
  }

  private Product product(UUID packagePublicId, UUID servicePublicId) {
    if (packagePublicId != null) {
      return catalog.packageForAvailability(packagePublicId);
    }
    return servicePublicId == null ? null : catalog.serviceForAvailability(servicePublicId);
  }

  /** The asked specialty, or the ones a package is linked to when none is asked. */
  private static Set<Long> specialtyIds(Long specialtyId, UUID packagePublicId, Product product) {
    if (packagePublicId == null) {
      return specialtyId == null ? Set.of() : Set.of(specialtyId);
    }
    if (specialtyId == null) {
      return product.specialtyIds();
    }
    requireSpecialty(product, specialtyId);
    return Set.of(specialtyId);
  }

  private Page<Availability> search(
      Long doctorId,
      Long clinicId,
      Set<Long> specialtyIds,
      LocalDate first,
      LocalDate last,
      int minutes,
      Product product,
      PatientClass priceClass,
      Pageable pageable) {
    if (minutes != 20 && minutes != 30) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_CAPACITY, "Thời lượng khám phải là 20 hoặc 30 phút");
    }
    if (first.isAfter(last)) {
      return Page.empty(pageable);
    }
    Set<Long> activeSpecialties = Set.copyOf(doctors.activeSpecialtyIds(specialtyIds));
    if (activeSpecialties.isEmpty()) {
      return Page.empty(pageable);
    }
    return availability
        .findForSpecialties(doctorId, clinicId, activeSpecialties, first, last, minutes, pageable)
        .map(
            item ->
                new Availability(
                    item.schedule(),
                    item.windows(),
                    item.full(),
                    product == null ? null : product.version(),
                    product == null ? null : pricing.individualPrice(priceClass, product.price())));
  }

  @Transactional
  public Ticket bookOnline(@NotNull Long userId, @NotNull @Valid CreateRequest request) {
    BookingProfile patient =
        patients.lockForUser(userId).orElseThrow(AppointmentBookingService::profileRequired);
    return book(effectiveProfile(patient), null, request);
  }

  /** The front-desk caller must verify the staff member's permission and clinic scope. */
  @Transactional
  public Ticket bookAtDesk(
      @NotNull @Positive Long patientId,
      @NotNull @Positive Long staffId,
      @NotNull @Valid CreateRequest request) {
    BookingProfile patient =
        patients.lockForPatient(patientId).orElseThrow(AppointmentBookingService::profileRequired);
    return book(effectiveProfile(patient), staffId, request);
  }

  private Ticket book(BookingProfile patient, Long staffId, CreateRequest request) {
    return book(patient, staffId, request, null, null);
  }

  /** Terms of a follow-up booked by the doctor of a visit, taken from the visit's appointment. */
  record FollowupTerms(
      Long visitId, Long packageVersionId, Long serviceId, String note, Long maxAdvanceDays) {}

  /**
   * A follow-up appointment made by the doctor (EXAM-08). It takes the normal booking path with
   * three differences: no personal 30-day limit (the caller's limit applies), no deposit and no
   * online-booking restriction, since the clinic itself asks the patient to come back.
   */
  @Transactional
  Ticket bookFollowup(Long patientId, CreateRequest request, FollowupTerms terms) {
    BookingProfile patient =
        patients.lockForPatient(patientId).orElseThrow(AppointmentBookingService::profileRequired);
    return book(effectiveProfile(patient), null, request, null, terms);
  }

  /**
   * Internal corporate boundary. The company API derives terms from an authorized locked contract.
   */
  @Transactional
  public Ticket bookCorporate(
      @NotNull BookingTerms terms, @NotNull @Valid ScheduleRequest request) {
    BookingProfile patient =
        patients
            .lockForPatient(terms.patientId())
            .orElseThrow(AppointmentBookingService::profileRequired);
    var existing = appointments.findCorporateBooking(terms.memberId());
    if (!existing.isEmpty()) {
      Appointment current = existing.getFirst();
      var schedule = schedules.getById(current.getScheduleId());
      if (current.getStartAt().equals(request.startAt())
          && schedule.publicId().equals(request.schedulePublicId())
          && schedule.clinicId().equals(request.clinicId())
          && schedule.doctorId().equals(request.doctorId())) {
        return ticket(current, schedule);
      }
      throw new ConflictException(
          BookingErrorCode.CORPORATE_BOOKING_EXISTS,
          "Nhân viên đã có lịch khám cho gói hợp đồng này");
    }
    return book(
        patient,
        null,
        new CreateRequest(
            request.schedulePublicId(),
            request.clinicId(),
            request.doctorId(),
            request.startAt(),
            null,
            null,
            null),
        terms,
        null);
  }

  @Transactional(readOnly = true)
  public boolean hasCorporateAppointment(Long memberId) {
    return !appointments.findCorporateBooking(memberId).isEmpty();
  }

  /** The appointment that takes each contract member's place, by member id; none = no entry. */
  @Transactional(readOnly = true)
  public Map<Long, CorporateAppointment> corporateAppointments(Collection<Long> memberIds) {
    Map<Long, CorporateAppointment> result = new HashMap<>();
    if (memberIds.isEmpty()) {
      return result;
    }
    for (Appointment a : appointments.findCorporateBookings(memberIds)) {
      result.putIfAbsent(
          a.getContractMemberId(),
          new CorporateAppointment(a.getPublicId(), a.getCode(), a.getStatus(), a.getStartAt()));
    }
    return result;
  }

  private Ticket book(
      BookingProfile patient,
      Long staffId,
      CreateRequest request,
      BookingTerms corporate,
      FollowupTerms followup) {
    Product product =
        followup != null
            ? lockFollowupProduct(followup)
            : corporate == null
                ? lockProduct(request)
                : catalog.lockContractPackage(corporate.packageVersionId());
    BookingSchedule booking = schedules.lockForBooking(request.schedulePublicId());
    ScheduleResponse schedule = booking.schedule();
    Instant now = Instant.now();
    if (staffId == null && corporate == null && followup == null) {
      requireOnlineBooking(patient, now);
    }
    if (!schedule.clinicId().equals(request.clinicId())
        || !schedule.doctorId().equals(request.doctorId())) {
      throw new ConflictException(
          BookingErrorCode.BOOKING_SCHEDULE_CHANGED, "Ca khám đã đổi bác sĩ hoặc cơ sở");
    }
    if (!request.startAt().isAfter(now)) {
      throw new BusinessException(BookingErrorCode.BOOKING_START_IN_PAST, "Giờ khám đã qua");
    }
    LocalDate visitDate = request.startAt().atZone(clock.getZone()).toLocalDate();
    if (followup != null
        && visitDate.isAfter(
            now.atZone(clock.getZone()).toLocalDate().plusDays(followup.maxAdvanceDays()))) {
      throw new BusinessException(
          BookingErrorCode.FOLLOWUP_TOO_FAR,
          "Chỉ được hẹn tái khám trước tối đa " + followup.maxAdvanceDays() + " ngày");
    }
    if (corporate == null
        && followup == null
        && visitDate.isAfter(lastBookableDate(patient, now))) {
      throw new BusinessException(
          BookingErrorCode.BOOKING_DATE_LIMIT,
          "Bệnh nhân cá nhân chỉ được đặt trước tối đa 30 ngày");
    }
    if (!visitDate.equals(schedule.workDate())) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_WINDOW, "Giờ khám không thuộc ngày của ca");
    }
    requireSpecialty(product, schedule.specialtyId());
    requireGender(patient, product);
    if (visitDate.isBefore(patient.dateOfBirth())
        || (product.minAge() != null
            && visitDate.isBefore(patient.dateOfBirth().plusYears(product.minAge())))
        || (product.maxAge() != null
            && !visitDate.isBefore(patient.dateOfBirth().plusYears(product.maxAge() + 1L)))) {
      throw ineligibleProduct();
    }
    Instant endAt = request.startAt().plusSeconds(product.durationMinutes() * 60L);
    requireNoConflict(patient.id(), schedule, request.startAt(), endAt, now, 0L);
    Appointment appointment = new Appointment();
    appointment.setCode(
        "AP-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
    appointment.setQrTokenHash(BookingQr.hash(appointment.getCode()));
    appointment.setPatientId(patient.id());
    appointment.setContractMemberId(corporate == null ? null : corporate.memberId());
    appointment.setScheduleId(booking.id());
    appointment.setPackageVersionId(product.packageVersionId());
    appointment.setServiceId(product.serviceId());
    appointment.setStartAt(request.startAt());
    appointment.setEndAt(endAt);
    if (followup != null) {
      appointment.setFollowupVisitId(followup.visitId());
      appointment.setNote(followup.note());
    }
    appointment.setSource(
        corporate != null
            ? AppointmentSource.COMPANY
            : staffId == null && followup == null
                ? AppointmentSource.ONLINE
                : AppointmentSource.FRONT_DESK);
    appointment.setCreatedByStaffId(staffId);
    appointment.setPriceSnapshot(
        corporate == null
            ? pricing.individualPrice(patient.patientClass(), product.price())
            : corporate.agreedPrice());
    appointment.setBookingPriority(
        corporate == null
            ? corporatePolicy.priorityForPatient(patient.id())
            : corporate.priority());
    if (corporate != null) {
      appointment.setDepositRequired(corporate.depositRequired());
    }
    appointment.setPreparationSnapshot(product.instruction());
    appointment.setCancellationPolicySnapshot(CANCELLATION_POLICY);
    if (staffId == null && corporate == null && followup == null) {
      holdForDeposit(appointment, now);
    }
    appointments.save(appointment);
    reservations.reserve(appointment.getId());
    recordCreation(appointment, staffId);

    if (appointment.getStatus() == AppointmentStatus.CONFIRMED) {
      notifyConfirmed(appointment, schedule);
    }

    return ticket(appointment, schedule);
  }

  /**
   * Queues the confirmation notice of an appointment that has just become CONFIRMED. A broker
   * failure is only logged: the appointment stays confirmed without the notice.
   */
  void notifyConfirmed(Appointment appointment, ScheduleResponse schedule) {
    var doctorName = doctors.name(schedule.doctorId());
    var clinicName = facilities.clinicName(schedule.clinicId());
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

  @Transactional(readOnly = true)
  public Ticket ticketForUser(Long userId, UUID publicId) {
    BookingProfile patient =
        patients.forUser(userId).orElseThrow(AppointmentBookingService::profileRequired);
    Appointment appointment =
        appointments
            .findByPublicIdAndPatientId(publicId, patient.id())
            .orElseThrow(AppointmentBookingService::notFound);
    return ticket(appointment, schedules.getById(appointment.getScheduleId()));
  }

  /** Internal QR resolution. The reception caller supplies a clinic it is authorized to access. */
  @Transactional(readOnly = true)
  public Optional<ReceptionReference> findByQr(String payload, @NotNull @Positive Long clinicId) {
    if (payload == null || !payload.matches("AP-[0-9A-F]{32}")) {
      return Optional.empty();
    }
    return appointments
        .findByQrTokenHash(BookingQr.hash(payload))
        .filter(a -> schedules.getById(a.getScheduleId()).clinicId().equals(clinicId))
        .map(
            a ->
                new ReceptionReference(
                    a.getPublicId(),
                    a.getCode(),
                    a.getPatientId(),
                    a.getStatus(),
                    a.getStartAt(),
                    a.getEndAt()));
  }

  /** An online booking that needs a deposit only holds its slot until the deposit is paid. */
  private void holdForDeposit(Appointment appointment, Instant now) {
    BigDecimal deposit = properties.depositFor(appointment.getPriceSnapshot());
    if (deposit.signum() > 0) {
      appointment.setStatus(AppointmentStatus.HELD);
      appointment.setDepositRequired(deposit);
      appointment.setHoldExpiresAt(properties.holdExpiresAt(now, appointment.getStartAt()));
    }
  }

  /** A follow-up keeps the product of the visit it follows, at the version already booked. */
  private Product lockFollowupProduct(FollowupTerms followup) {
    if (followup.packageVersionId() != null) {
      return catalog.lockContractPackage(followup.packageVersionId());
    }
    if (followup.serviceId() != null) {
      return catalog.lockServiceByIdForWaitlist(followup.serviceId());
    }
    throw invalidProduct();
  }

  private Product lockProduct(CreateRequest request) {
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
    throw invalidProduct();
  }

  private void requireOnlineBooking(BookingProfile patient, Instant now) {
    if (patient.patientClass() == PatientClass.COMPANY) {
      throw new BusinessException(
          BookingErrorCode.ONLINE_BOOKING_RESTRICTED,
          "Bệnh nhân doanh nghiệp được xếp lịch theo danh sách doanh nghiệp");
    }
    restrictions
        .restrictedUntil(patient.id(), now)
        .ifPresent(
            until -> {
              throw new BusinessException(
                  BookingErrorCode.ONLINE_BOOKING_RESTRICTED,
                  "Quyền đặt lịch trực tuyến bị khóa đến "
                      + java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy")
                          .withZone(clock.getZone())
                          .format(until));
            });
  }

  private LocalDate lastBookableDate(BookingProfile patient, Instant now) {
    return switch (patient.patientClass()) {
      case PERSONAL -> now.atZone(clock.getZone()).toLocalDate().plusDays(PERSONAL_ADVANCE_DAYS);
      case VIP, COMPANY -> LocalDate.MAX;
    };
  }

  private BookingProfile effectiveProfile(BookingProfile patient) {
    return new BookingProfile(
        patient.id(),
        patient.dateOfBirth(),
        patient.gender(),
        corporatePolicy.effectiveClass(patient.id(), patient.patientClass()));
  }

  void validateMovedBooking(
      BookingProfile patient,
      ScheduleResponse schedule,
      Instant start,
      Instant end,
      Instant now,
      Long appointmentId) {
    patient = effectiveProfile(patient);
    if (!start.isAfter(now)) {
      throw new BusinessException(BookingErrorCode.BOOKING_START_IN_PAST, "Giờ khám đã qua");
    }
    LocalDate date = start.atZone(clock.getZone()).toLocalDate();
    Appointment original =
        appointments.findById(appointmentId).orElseThrow(AppointmentBookingService::notFound);
    if (original.getContractMemberId() != null) {
      corporatePolicy.requireVisit(original.getContractMemberId(), date);
    }
    if (original.getContractMemberId() == null && date.isAfter(lastBookableDate(patient, now))) {
      throw new BusinessException(
          BookingErrorCode.BOOKING_DATE_LIMIT,
          "Bệnh nhân cá nhân chỉ được đặt trước tối đa 30 ngày");
    }
    if (!date.equals(schedule.workDate())) {
      throw new BusinessException(
          ScheduleErrorCode.INVALID_WINDOW, "Giờ khám không thuộc ngày của ca");
    }
    requireNoConflict(patient.id(), schedule, start, end, now, appointmentId);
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
            date.atStartOfDay(clock.getZone()).toInstant(),
            date.plusDays(1).atStartOfDay(clock.getZone()).toInstant(),
            now,
            excludedId);
    if (schedules.hasScheduleAtOtherClinic(sameDay, schedule)) {
      throw new ConflictException(
          BookingErrorCode.APPOINTMENT_OTHER_CLINIC_SAME_SHIFT,
          "Bệnh nhân đã có lịch hẹn ở cơ sở khác trong cùng ca");
    }
  }

  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
  Ticket bookMakeup(
      Long patientId,
      Long orderId,
      Long staffId,
      BookingSchedule booking,
      Instant start,
      String preparation) {
    var schedule = booking.schedule();
    Instant end = start.plusSeconds(1200);
    requireNoConflict(patientId, schedule, start, end, clock.instant(), 0L);
    Appointment appointment = new Appointment();
    appointment.setCode(
        "AP-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
    appointment.setQrTokenHash(BookingQr.hash(appointment.getCode()));
    appointment.setPatientId(patientId);
    appointment.setScheduleId(booking.id());
    appointment.setMakeupOrderId(orderId);
    appointment.setStartAt(start);
    appointment.setEndAt(end);
    appointment.setSource(AppointmentSource.FRONT_DESK);
    appointment.setPriceSnapshot(java.math.BigDecimal.ZERO);
    appointment.setPreparationSnapshot(preparation);
    appointment.setCancellationPolicySnapshot(CANCELLATION_POLICY);
    appointment.setCreatedByStaffId(staffId);
    appointments.save(appointment);
    reservations.reserve(appointment.getId());
    recordCreation(appointment, staffId);
    notifyConfirmed(appointment, schedule);
    return ticket(appointment, schedule);
  }

  private void recordCreation(Appointment appointment, Long staffId) {
    AppointmentHistory history = new AppointmentHistory();
    history.setAppointment(appointment);
    history.setAction(AppointmentAction.CREATED);
    boolean bySystem =
        appointment.getSource() == AppointmentSource.COMPANY
            || appointment.getFollowupVisitId() != null;
    history.setActor(
        bySystem
            ? AppointmentActor.SYSTEM
            : staffId == null ? AppointmentActor.PATIENT : AppointmentActor.STAFF);
    if (staffId == null && !bySystem) {
      history.setActorPatientId(appointment.getPatientId());
    }
    history.setActorStaffId(staffId);
    history.setNewStatus(appointment.getStatus());
    history.setNewScheduleId(appointment.getScheduleId());
    history.setNewStartAt(appointment.getStartAt());
    history.setNewEndAt(appointment.getEndAt());
    entityManager.persist(history);
  }

  Ticket ticketFor(Appointment appointment, ScheduleResponse schedule) {
    return ticket(appointment, schedule);
  }

  private Ticket ticket(Appointment appointment, ScheduleResponse schedule) {
    return new Ticket(
        appointment.getPublicId(),
        appointment.getCode(),
        appointment.getQrTokenHash() == null ? null : BookingQr.pngBase64(appointment.getCode()),
        appointment.getStatus(),
        appointment.getStartAt(),
        appointment.getEndAt(),
        schedule.clinicId(),
        facilities.clinicName(schedule.clinicId()),
        schedule.doctorId(),
        doctors.name(schedule.doctorId()),
        appointment.getPriceSnapshot(),
        appointment.getDepositRequired(),
        appointment.getHoldExpiresAt(),
        appointment.getPreparationSnapshot());
  }
}
