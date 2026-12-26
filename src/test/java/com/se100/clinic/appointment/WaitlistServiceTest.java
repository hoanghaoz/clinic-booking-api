package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.appointment.WaitlistDtos.CreateWaitlistRequest;
import com.se100.clinic.appointment.WaitlistDtos.WaitlistItem;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.appointment.enums.WaitlistStatus;
import com.se100.clinic.catalog.CatalogBookingService;
import com.se100.clinic.catalog.CatalogBookingService.Product;
import com.se100.clinic.catalog.enums.TargetGender;
import com.se100.clinic.company.CompanyBookingPolicyService;
import com.se100.clinic.patient.PatientBookingService;
import com.se100.clinic.patient.PatientBookingService.BookingProfile;
import com.se100.clinic.patient.enums.Gender;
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
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;

@ExtendWith(MockitoExtension.class)
class WaitlistServiceTest {

  private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final Instant NOW = Instant.parse("2026-12-10T01:00:00Z");
  private static final LocalDate WORK_DATE = LocalDate.of(2026, 12, 15);
  private static final Instant SHIFT_START = WORK_DATE.atTime(8, 0).atZone(VN).toInstant();
  private static final Instant SHIFT_END = WORK_DATE.atTime(12, 0).atZone(VN).toInstant();
  private static final UUID SCHEDULE_PUBLIC_ID = UUID.randomUUID();
  private static final UUID SERVICE_PUBLIC_ID = UUID.randomUUID();

  @Mock private PatientBookingService patients;
  @Mock private BookingRestrictionService restrictions;
  @Mock private CompanyBookingPolicyService corporatePolicy;
  @Mock private CatalogBookingService catalog;
  @Mock private ScheduleService schedules;
  @Mock private ScheduleAvailabilityService availability;
  @Mock private AppointmentWaitlistRepository waitlists;
  @Mock private WaitlistQueries queries;
  @Mock private AppointmentRepository appointments;
  @Mock private AppointmentReservationService reservations;
  @Mock private AppointmentBookingService booking;
  @Mock private EntityManager entityManager;
  @Mock private ApplicationEventPublisher events;

  private WaitlistService service;

  @BeforeEach
  void setUp() {
    service =
        new WaitlistService(
            patients,
            restrictions,
            corporatePolicy,
            catalog,
            schedules,
            availability,
            waitlists,
            queries,
            appointments,
            reservations,
            booking,
            entityManager,
            events,
            Clock.fixed(NOW, VN),
            "Asia/Ho_Chi_Minh");

    lenient()
        .when(patients.lockForUser(1L))
        .thenReturn(
            Optional.of(
                new BookingProfile(
                    10L, LocalDate.of(1995, 5, 1), Gender.MALE, PatientClass.PERSONAL)));
    lenient()
        .when(corporatePolicy.effectiveClass(10L, PatientClass.PERSONAL))
        .thenReturn(PatientClass.PERSONAL);
    lenient().when(restrictions.restrictedUntil(10L, NOW)).thenReturn(Optional.empty());
    lenient()
        .when(catalog.lockServiceForBooking(SERVICE_PUBLIC_ID))
        .thenReturn(
            new Product(
                null,
                55L,
                null,
                20,
                new BigDecimal("200000"),
                TargetGender.BOTH,
                null,
                null,
                null,
                Set.of()));
    lenient()
        .when(schedules.lockForBooking(SCHEDULE_PUBLIC_ID))
        .thenReturn(new BookingSchedule(100L, openSchedule()));
    lenient()
        .when(availability.hasPotentialWindow(eq(100L), any(), any(), eq(20)))
        .thenReturn(true);
    lenient().when(availability.availableWindows(100L, 20, NOW)).thenReturn(List.of());
  }

  @Test
  void register_shouldSaveWithComputedPriority_whenFull() {
    when(corporatePolicy.priorityForPatient(10L)).thenReturn(100);
    when(waitlists.existsOverlappingActiveServiceEntry(eq(10L), eq(100L), eq(55L), any(), any()))
        .thenReturn(false);
    WaitlistItem expected = sampleItem(WaitlistStatus.WAITING, 100, 1);
    when(queries.findOne(any(), eq(10L))).thenReturn(Optional.of(expected));

    WaitlistItem created =
        service.register(
            1L,
            new CreateWaitlistRequest(
                SCHEDULE_PUBLIC_ID, 2L, 3L, null, null, null, null, SERVICE_PUBLIC_ID));

    assertThat(created).isEqualTo(expected);
    ArgumentCaptor<AppointmentWaitlist> captor = ArgumentCaptor.forClass(AppointmentWaitlist.class);
    verify(waitlists).saveAndFlush(captor.capture());
    assertThat(captor.getValue().getPriority()).isEqualTo(100);
    assertThat(captor.getValue().getRequestedStartAt()).isEqualTo(SHIFT_START);
    assertThat(captor.getValue().getRequestedEndAt()).isEqualTo(SHIFT_END);
    assertThat(captor.getValue().getStatus()).isEqualTo(WaitlistStatus.WAITING);
  }

  @Test
  void register_shouldReject_whenSlotIsStillAvailable() {
    when(availability.availableWindows(100L, 20, NOW))
        .thenReturn(
            List.of(
                new AvailableWindow(
                    SCHEDULE_PUBLIC_ID,
                    3L,
                    4L,
                    2L,
                    5L,
                    SHIFT_START,
                    SHIFT_START.plusSeconds(1200),
                    20)));

    assertThatThrownBy(
            () ->
                service.register(
                    1L,
                    new CreateWaitlistRequest(
                        SCHEDULE_PUBLIC_ID,
                        2L,
                        3L,
                        SHIFT_START,
                        null,
                        null,
                        null,
                        SERVICE_PUBLIC_ID)))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(WaitlistErrorCode.WAITLIST_SLOT_AVAILABLE);
  }

  @Test
  void register_shouldRejectDuplicate_fromServiceCheckAndDbConstraint() {
    when(waitlists.existsOverlappingActiveServiceEntry(eq(10L), eq(100L), eq(55L), any(), any()))
        .thenReturn(true);

    assertThatThrownBy(
            () ->
                service.register(
                    1L,
                    new CreateWaitlistRequest(
                        SCHEDULE_PUBLIC_ID,
                        2L,
                        3L,
                        SHIFT_START,
                        null,
                        null,
                        null,
                        SERVICE_PUBLIC_ID)))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(WaitlistErrorCode.WAITLIST_DUPLICATE);

    when(waitlists.existsOverlappingActiveServiceEntry(eq(10L), eq(100L), eq(55L), any(), any()))
        .thenReturn(false);
    when(waitlists.saveAndFlush(any()))
        .thenThrow(new DataIntegrityViolationException("dup", new SQLException("unique", "23505")));

    assertThatThrownBy(
            () ->
                service.register(
                    1L,
                    new CreateWaitlistRequest(
                        SCHEDULE_PUBLIC_ID,
                        2L,
                        3L,
                        SHIFT_START,
                        null,
                        null,
                        null,
                        SERVICE_PUBLIC_ID)))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(WaitlistErrorCode.WAITLIST_DUPLICATE);
  }

  @Test
  void register_shouldReject_whenRequestedWindowInPast() {
    Instant pastStart = NOW.minusSeconds(600);
    assertThatThrownBy(
            () ->
                service.register(
                    1L,
                    new CreateWaitlistRequest(
                        SCHEDULE_PUBLIC_ID,
                        2L,
                        3L,
                        pastStart,
                        null,
                        null,
                        null,
                        SERVICE_PUBLIC_ID)))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(BookingErrorCode.BOOKING_START_IN_PAST);
  }

  @Test
  void register_shouldReject_whenPatientIsOnlineRestricted() {
    when(restrictions.restrictedUntil(10L, NOW)).thenReturn(Optional.of(NOW.plusSeconds(86400)));

    assertThatThrownBy(
            () ->
                service.register(
                    1L,
                    new CreateWaitlistRequest(
                        SCHEDULE_PUBLIC_ID,
                        2L,
                        3L,
                        SHIFT_START,
                        null,
                        null,
                        null,
                        SERVICE_PUBLIC_ID)))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(BookingErrorCode.ONLINE_BOOKING_RESTRICTED);
  }

  @Test
  void confirmOffer_shouldConfirmHeldAppointment_withinDeadline() {
    UUID wlPublicId = UUID.randomUUID();
    AppointmentWaitlist entry = offeredWaitlist(wlPublicId, NOW.plusSeconds(600));
    Appointment held = heldAppointment(BigDecimal.ZERO, NOW.plusSeconds(600));
    ScheduleResponse schedule = openSchedule();
    Ticket expectedTicket =
        new Ticket(
            held.getPublicId(),
            held.getCode(),
            "qr",
            AppointmentStatus.CONFIRMED,
            held.getStartAt(),
            held.getEndAt(),
            2L,
            "Clinic",
            3L,
            "Dr",
            held.getPriceSnapshot(),
            BigDecimal.ZERO,
            null,
            null);

    when(waitlists.findByPublicIdAndPatientId(wlPublicId, 10L)).thenReturn(Optional.of(entry));
    when(waitlists.findForUpdateById(entry.getId())).thenReturn(Optional.of(entry));
    when(appointments.findForUpdateById(500L)).thenReturn(Optional.of(held));
    when(schedules.getById(100L)).thenReturn(schedule);
    when(appointments.overlaps(eq(10L), any(), any(), eq(NOW), eq(500L))).thenReturn(false);
    when(appointments.activeScheduleIds(eq(10L), any(), any(), eq(NOW), eq(500L)))
        .thenReturn(List.of());
    when(booking.ticketFor(held, schedule)).thenReturn(expectedTicket);

    Ticket ticket = service.confirmOffer(1L, wlPublicId);

    assertThat(ticket).isEqualTo(expectedTicket);
    assertThat(held.getStatus()).isEqualTo(AppointmentStatus.CONFIRMED);
    assertThat(held.getHoldExpiresAt()).isNull();
    assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.BOOKED);
    verify(entityManager).persist(any(AppointmentHistory.class));
  }

  @Test
  void confirmOffer_shouldReject_whenOfferExpired() {
    UUID wlPublicId = UUID.randomUUID();
    AppointmentWaitlist entry = offeredWaitlist(wlPublicId, NOW.minusSeconds(1));
    when(waitlists.findByPublicIdAndPatientId(wlPublicId, 10L)).thenReturn(Optional.of(entry));
    when(waitlists.findForUpdateById(entry.getId())).thenReturn(Optional.of(entry));

    assertThatThrownBy(() -> service.confirmOffer(1L, wlPublicId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(WaitlistErrorCode.WAITLIST_OFFER_EXPIRED);
  }

  @Test
  void confirmOffer_shouldReject_whenDepositRequired() {
    UUID wlPublicId = UUID.randomUUID();
    AppointmentWaitlist entry = offeredWaitlist(wlPublicId, NOW.plusSeconds(600));
    Appointment held = heldAppointment(new BigDecimal("50000"), NOW.plusSeconds(600));
    when(waitlists.findByPublicIdAndPatientId(wlPublicId, 10L)).thenReturn(Optional.of(entry));
    when(waitlists.findForUpdateById(entry.getId())).thenReturn(Optional.of(entry));
    when(appointments.findForUpdateById(500L)).thenReturn(Optional.of(held));

    assertThatThrownBy(() -> service.confirmOffer(1L, wlPublicId))
        .isInstanceOf(BusinessException.class)
        .extracting("errorCode")
        .isEqualTo(WaitlistErrorCode.WAITLIST_DEPOSIT_REQUIRED);
  }

  @Test
  void cancel_shouldReleaseOfferedAppointmentSlots() {
    UUID wlPublicId = UUID.randomUUID();
    AppointmentWaitlist entry = offeredWaitlist(wlPublicId, NOW.plusSeconds(600));
    Appointment held = heldAppointment(BigDecimal.ZERO, NOW.plusSeconds(600));
    when(waitlists.findByPublicIdAndPatientId(wlPublicId, 10L)).thenReturn(Optional.of(entry));
    when(waitlists.findForUpdateById(entry.getId())).thenReturn(Optional.of(entry));
    when(appointments.findForUpdateById(500L)).thenReturn(Optional.of(held));

    service.cancel(1L, wlPublicId);

    assertThat(entry.getStatus()).isEqualTo(WaitlistStatus.CANCELLED);
    assertThat(held.getStatus()).isEqualTo(AppointmentStatus.CANCELLED);
    verify(reservations).release(500L);
  }

  private static ScheduleResponse openSchedule() {
    return new ScheduleResponse(
        SCHEDULE_PUBLIC_ID,
        3L,
        4L,
        2L,
        5L,
        1L,
        "MORNING",
        WORK_DATE,
        SHIFT_START,
        SHIFT_END,
        12,
        8,
        ScheduleStatus.OPEN);
  }

  private static AppointmentWaitlist offeredWaitlist(UUID publicId, Instant expiresAt) {
    AppointmentWaitlist entry = new AppointmentWaitlist();
    entry.setId(77L);
    entry.setPublicId(publicId);
    entry.setPatientId(10L);
    entry.setScheduleId(100L);
    entry.setServiceId(55L);
    entry.setRequestedStartAt(SHIFT_START);
    entry.setRequestedEndAt(SHIFT_START.plusSeconds(1200));
    entry.setStatus(WaitlistStatus.OFFERED);
    entry.setOfferedAppointmentId(500L);
    entry.setOfferExpiresAt(expiresAt);
    return entry;
  }

  private static Appointment heldAppointment(BigDecimal depositRequired, Instant holdExpiresAt) {
    Appointment appt = new Appointment();
    appt.setId(500L);
    appt.setPublicId(UUID.randomUUID());
    appt.setCode("AP-WAIT123");
    appt.setPatientId(10L);
    appt.setScheduleId(100L);
    appt.setServiceId(55L);
    appt.setStartAt(SHIFT_START);
    appt.setEndAt(SHIFT_START.plusSeconds(1200));
    appt.setStatus(AppointmentStatus.HELD);
    appt.setPriceSnapshot(new BigDecimal("200000"));
    appt.setDepositRequired(depositRequired);
    appt.setHoldExpiresAt(holdExpiresAt);
    return appt;
  }

  private static WaitlistItem sampleItem(WaitlistStatus status, int priority, Integer queuePos) {
    return new WaitlistItem(
        UUID.randomUUID(),
        SCHEDULE_PUBLIC_ID,
        2L,
        "Cơ sở 1",
        3L,
        "BS. An",
        4L,
        "Nội",
        "MORNING",
        WORK_DATE,
        SHIFT_START,
        SHIFT_END,
        20,
        null,
        null,
        null,
        SERVICE_PUBLIC_ID,
        "Khám tổng quát",
        priority,
        status,
        queuePos,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        NOW);
  }
}
