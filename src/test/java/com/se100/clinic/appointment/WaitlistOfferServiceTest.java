package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.se100.clinic.appointment.AppointmentWaitlistRepository.WaitingCandidate;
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
import com.se100.clinic.patient.enums.Gender;
import com.se100.clinic.patient.enums.PatientClass;
import com.se100.clinic.schedule.ScheduleAvailabilityService;
import com.se100.clinic.schedule.ScheduleDtos.AvailableWindow;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.schedule.ScheduleService.BookingSchedule;
import com.se100.clinic.schedule.enums.ScheduleStatus;
import com.se100.clinic.violation.BookingRestrictionService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

@ExtendWith(MockitoExtension.class)
class WaitlistOfferServiceTest {

  private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final Instant NOW = Instant.parse("2026-12-10T01:00:00Z");
  private static final LocalDate WORK_DATE = LocalDate.of(2026, 12, 15);
  private static final Instant SHIFT_START = WORK_DATE.atTime(8, 0).atZone(VN).toInstant();
  private static final Instant SHIFT_END = WORK_DATE.atTime(12, 0).atZone(VN).toInstant();
  private static final UUID SCHEDULE_PUBLIC_ID = UUID.randomUUID();

  @Mock private AppointmentWaitlistRepository waitlists;
  @Mock private PatientBookingService patients;
  @Mock private BookingRestrictionService restrictions;
  @Mock private CompanyBookingPolicyService corporatePolicy;
  @Mock private CatalogBookingService catalog;
  @Mock private ScheduleService schedules;
  @Mock private ScheduleAvailabilityService availability;
  @Mock private AppointmentRepository appointments;
  @Mock private AppointmentReservationService reservations;
  @Mock private DoctorSchedulingService doctors;
  @Mock private FacilitySchedulingService facilities;
  @Mock private WaitlistNotificationService notifications;
  @Mock private EntityManager entityManager;

  private WaitlistOfferService service;

  @BeforeEach
  void setUp() {
    PlatformTransactionManager txManager =
        new PlatformTransactionManager() {
          @Override
          public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
          }

          @Override
          public void commit(TransactionStatus status) {}

          @Override
          public void rollback(TransactionStatus status) {}
        };
    service =
        new WaitlistOfferService(
            waitlists,
            patients,
            restrictions,
            corporatePolicy,
            new PatientPricingService(BigDecimal.ZERO, 100),
            catalog,
            schedules,
            availability,
            appointments,
            reservations,
            doctors,
            facilities,
            notifications,
            new BookingProperties(0, Duration.ofMinutes(15), Duration.ofMinutes(15)),
            new WaitlistProperties(Duration.ofMinutes(15)),
            entityManager,
            txManager,
            Clock.fixed(NOW, VN),
            "Asia/Ho_Chi_Minh");

    lenient()
        .when(schedules.lockForBookingById(100L))
        .thenReturn(new BookingSchedule(100L, openSchedule()));
    lenient().when(restrictions.restrictedUntil(any(), eq(NOW))).thenReturn(Optional.empty());
    lenient().when(facilities.clinicName(2L)).thenReturn("Cơ sở Q1");
    lenient().when(doctors.name(3L)).thenReturn("BS. Minh");
    lenient()
        .when(appointments.save(any(Appointment.class)))
        .thenAnswer(
            inv -> {
              Appointment a = inv.getArgument(0);
              if (a.getId() == null) {
                a.setId(900L);
              }
              return a;
            });
  }

  @Test
  void offerReleasedSlot_shouldDoNothing_whenNobodyWaiting() {
    when(waitlists.findWaitingCandidates(100L)).thenReturn(List.of());

    List<WaitlistOfferMessage> offers = service.offerReleasedSlot(100L);

    assertThat(offers).isEmpty();
    verify(reservations, never()).reserve(any());
    verify(notifications, never()).notifyOffer(any());
  }

  @Test
  void offerReleasedSlot_shouldSkip30MinCandidateAndOffer20MinCandidate_whenOnly20MinFree() {
    AppointmentWaitlist w30 =
        waitingEntry(1L, 11L, 30L, null, SHIFT_START, SHIFT_START.plusSeconds(1800));
    AppointmentWaitlist w20 =
        waitingEntry(2L, 12L, null, 20L, SHIFT_START, SHIFT_START.plusSeconds(1200));

    when(waitlists.findWaitingCandidates(100L))
        .thenReturn(List.of(new WaitingCandidate(1L, 11L), new WaitingCandidate(2L, 12L)));
    when(patients.lockForPatient(11L)).thenReturn(Optional.of(profile(11L, PatientClass.VIP)));
    when(patients.lockForPatient(12L)).thenReturn(Optional.of(profile(12L, PatientClass.PERSONAL)));
    when(corporatePolicy.effectiveClass(11L, PatientClass.VIP)).thenReturn(PatientClass.VIP);
    when(corporatePolicy.effectiveClass(12L, PatientClass.PERSONAL))
        .thenReturn(PatientClass.PERSONAL);
    when(waitlists.findForUpdateById(1L)).thenReturn(Optional.of(w30));
    when(waitlists.findForUpdateById(2L)).thenReturn(Optional.of(w20));
    when(catalog.lockPackageVersionForWaitlist(30L)).thenReturn(product(30L, null, 30, Set.of(4L)));
    when(catalog.lockServiceByIdForWaitlist(20L)).thenReturn(product(null, 20L, 20, Set.of()));
    // Only 20 min is free, NOT 30 min.
    when(availability.availableWindows(100L, 30, NOW)).thenReturn(List.of());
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
    when(availability.hasAnyAvailableWindow(100L, NOW)).thenReturn(false);

    List<WaitlistOfferMessage> offers = service.offerReleasedSlot(100L);

    assertThat(offers).hasSize(1);
    assertThat(offers.getFirst().patientId()).isEqualTo(12L);
    assertThat(offers.getFirst().waitlistId()).isEqualTo(2L);
    assertThat(w30.getStatus()).isEqualTo(WaitlistStatus.WAITING);
    assertThat(w20.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
    assertThat(w20.getOfferedAppointmentId()).isEqualTo(900L);
    verify(reservations).reserve(900L);
    verify(notifications).notifyOffer(offers.getFirst());
  }

  @Test
  void offerReleasedSlot_shouldExpirePastCandidateAndSkipRestrictedOrConflictingCandidates() {
    AppointmentWaitlist wPast =
        waitingEntry(1L, 11L, null, 20L, NOW.minusSeconds(1800), NOW.minusSeconds(600));
    AppointmentWaitlist wRestricted =
        waitingEntry(2L, 12L, null, 20L, SHIFT_START, SHIFT_START.plusSeconds(1200));
    AppointmentWaitlist wOverlap =
        waitingEntry(3L, 13L, null, 20L, SHIFT_START, SHIFT_START.plusSeconds(1200));
    AppointmentWaitlist wOtherClinic =
        waitingEntry(4L, 14L, null, 20L, SHIFT_START, SHIFT_START.plusSeconds(1200));
    AppointmentWaitlist wEligible =
        waitingEntry(5L, 15L, null, 20L, SHIFT_START, SHIFT_START.plusSeconds(1200));

    when(waitlists.findWaitingCandidates(100L))
        .thenReturn(
            List.of(
                new WaitingCandidate(1L, 11L),
                new WaitingCandidate(2L, 12L),
                new WaitingCandidate(3L, 13L),
                new WaitingCandidate(4L, 14L),
                new WaitingCandidate(5L, 15L)));
    for (long pid : List.of(11L, 12L, 13L, 14L, 15L)) {
      when(patients.lockForPatient(pid))
          .thenReturn(Optional.of(profile(pid, PatientClass.PERSONAL)));
      lenient()
          .when(corporatePolicy.effectiveClass(pid, PatientClass.PERSONAL))
          .thenReturn(PatientClass.PERSONAL);
    }
    when(waitlists.findForUpdateById(1L)).thenReturn(Optional.of(wPast));
    when(waitlists.findForUpdateById(2L)).thenReturn(Optional.of(wRestricted));
    when(waitlists.findForUpdateById(3L)).thenReturn(Optional.of(wOverlap));
    when(waitlists.findForUpdateById(4L)).thenReturn(Optional.of(wOtherClinic));
    when(waitlists.findForUpdateById(5L)).thenReturn(Optional.of(wEligible));
    when(catalog.lockServiceByIdForWaitlist(20L)).thenReturn(product(null, 20L, 20, Set.of()));
    when(restrictions.restrictedUntil(12L, NOW)).thenReturn(Optional.of(NOW.plusSeconds(3600)));

    AvailableWindow free20 =
        new AvailableWindow(
            SCHEDULE_PUBLIC_ID, 3L, 4L, 2L, 5L, SHIFT_START, SHIFT_START.plusSeconds(1200), 20);
    when(availability.availableWindows(100L, 20, NOW)).thenReturn(List.of(free20));
    when(appointments.activeScheduleIds(eq(13L), any(), any(), eq(NOW), eq(0L)))
        .thenReturn(List.of());
    when(appointments.overlaps(eq(13L), any(), any(), eq(NOW), eq(0L))).thenReturn(true);
    when(appointments.activeScheduleIds(eq(14L), any(), any(), eq(NOW), eq(0L)))
        .thenReturn(List.of(999L));
    when(schedules.hasScheduleAtOtherClinic(any(), any()))
        .thenAnswer(inv -> ((List<?>) inv.getArgument(0)).contains(999L));
    when(appointments.activeScheduleIds(eq(15L), any(), any(), eq(NOW), eq(0L)))
        .thenReturn(List.of());
    when(appointments.overlaps(eq(15L), any(), any(), eq(NOW), eq(0L))).thenReturn(false);
    when(availability.hasAnyAvailableWindow(100L, NOW)).thenReturn(false);

    List<WaitlistOfferMessage> offers = service.offerReleasedSlot(100L);

    assertThat(offers).hasSize(1);
    assertThat(offers.getFirst().patientId()).isEqualTo(15L);
    assertThat(wPast.getStatus()).isEqualTo(WaitlistStatus.EXPIRED);
    assertThat(wRestricted.getStatus()).isEqualTo(WaitlistStatus.WAITING);
    assertThat(wOverlap.getStatus()).isEqualTo(WaitlistStatus.WAITING);
    assertThat(wOtherClinic.getStatus()).isEqualTo(WaitlistStatus.WAITING);
    assertThat(wEligible.getStatus()).isEqualTo(WaitlistStatus.OFFERED);
    assertThat(wEligible.getOfferExpiresAt()).isEqualTo(NOW.plusSeconds(900));
  }

  private static BookingProfile profile(long id, PatientClass patientClass) {
    return new BookingProfile(id, LocalDate.of(1992, 1, 1), Gender.MALE, patientClass);
  }

  private static Product product(Long pkgVerId, Long svcId, int duration, Set<Long> specialties) {
    return new Product(
        pkgVerId,
        svcId,
        pkgVerId == null ? null : "v1.0",
        duration,
        new BigDecimal("250000"),
        TargetGender.BOTH,
        null,
        null,
        null,
        specialties);
  }

  private static AppointmentWaitlist waitingEntry(
      long id, long patientId, Long pkgVerId, Long svcId, Instant start, Instant end) {
    AppointmentWaitlist w = new AppointmentWaitlist();
    w.setId(id);
    w.setPublicId(UUID.randomUUID());
    w.setPatientId(patientId);
    w.setScheduleId(100L);
    w.setPackageVersionId(pkgVerId);
    w.setServiceId(svcId);
    w.setRequestedStartAt(start);
    w.setRequestedEndAt(end);
    w.setStatus(WaitlistStatus.WAITING);
    return w;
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
}
