package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.schedule.ScheduleDtos.SaveScheduleRequest;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** The scheduled run is off in the test profile; each test runs the job itself. */
@TestPropertySource(
    properties = {
      "app.booking.deposit-percent=30",
      // Deposits cannot be turned on without a payment gateway.
      "app.payment.vnpay.tmn-code=TESTTMN1",
      "app.payment.vnpay.hash-secret=integration-test-hash-secret"
    })
class HoldExpiryIntegrationTest extends AbstractIntegrationTest {

  @Autowired private JdbcTemplate jdbc;
  @Autowired private TransactionTemplate transaction;
  @Autowired private ScheduleService schedules;
  @Autowired private AppointmentBookingService booking;
  @Autowired private HoldExpiryJob job;
  @Autowired private ThreadPoolTaskScheduler scheduler;

  @Test
  void holdPastItsGracePeriod_shouldExpireAndFreeTheSlot() {
    var data = ScheduleTestData.create(jdbc);
    var schedule = morning(data);
    UUID service = insertService();
    long id = heldAppointment(data.patientId(), schedule, service);
    holdExpired(id, 16);

    job.expireUnpaidHolds();

    assertThat(
            jdbc.queryForMap("select status, hold_expires_at from appointments where id = ?", id))
        .containsEntry("status", "EXPIRED")
        .containsEntry("hold_expires_at", null);
    assertThat(reservedSlots(id)).isZero();
    assertThat(
            jdbc.queryForMap(
                "select actor, old_status, new_status, actor_patient_id, actor_staff_id"
                    + " from appointment_histories where appointment_id = ? and action = 'EXPIRED'",
                id))
        .containsEntry("actor", "SYSTEM")
        .containsEntry("old_status", "HELD")
        .containsEntry("new_status", "EXPIRED")
        .containsEntry("actor_patient_id", null)
        .containsEntry("actor_staff_id", null);

    long next = heldAppointment(ScheduleTestData.create(jdbc).patientId(), schedule, service);
    assertThat(reservedSlots(next)).isEqualTo(2);
  }

  @Test
  void holdInsideItsGracePeriod_shouldKeepTheSlot() {
    var data = ScheduleTestData.create(jdbc);
    long id = heldAppointment(data.patientId(), morning(data), insertService());
    holdExpired(id, 14);

    job.expireUnpaidHolds();

    assertThat(status(id)).isEqualTo("HELD");
    assertThat(reservedSlots(id)).isEqualTo(2);
  }

  @Test
  void activeHold_shouldNotBeTouched() {
    var data = ScheduleTestData.create(jdbc);
    long id = heldAppointment(data.patientId(), morning(data), insertService());

    job.expireUnpaidHolds();

    assertThat(status(id)).isEqualTo("HELD");
    assertThat(reservedSlots(id)).isEqualTo(2);
  }

  /**
   * A payment confirms the appointment while holding its row lock. The job has already picked it as
   * overdue, so it must look again once it gets the lock.
   */
  @Test
  void holdConfirmedWhileTheJobWaitsForItsLock_shouldStayConfirmed() throws Exception {
    var data = ScheduleTestData.create(jdbc);
    long id = heldAppointment(data.patientId(), morning(data), insertService());
    holdExpired(id, 16);

    try (var executor = Executors.newSingleThreadExecutor()) {
      Future<?> run =
          transaction.execute(
              tx -> {
                jdbc.queryForObject(
                    "select id from appointments where id = ? for update", Long.class, id);
                Future<?> started = executor.submit(job::expireUnpaidHolds);
                awaitBlockedSession();
                // The old deadline stays, so only the status can tell the job to leave it alone.
                jdbc.update("update appointments set status = 'CONFIRMED' where id = ?", id);
                return started;
              });
      run.get(15, TimeUnit.SECONDS);
    }

    assertThat(status(id)).isEqualTo("CONFIRMED");
    assertThat(reservedSlots(id)).isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from appointment_histories"
                    + " where appointment_id = ? and action = 'EXPIRED'",
                Integer.class,
                id))
        .isZero();
  }

  /** One slow job must not delay the others. */
  @Test
  void scheduledJobs_shouldRunOnSeveralThreads() {
    assertThat(scheduler.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(4);
  }

  /** {@code pg_locks} is read live, also inside a transaction. */
  private void awaitBlockedSession() {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (jdbc.queryForObject("select count(*) from pg_locks where not granted", Integer.class)
        == 0) {
      assertThat(System.nanoTime()).as("the job never waited for the lock").isLessThan(deadline);
      Thread.onSpinWait();
    }
  }

  private long heldAppointment(long patientId, ScheduleResponse schedule, UUID service) {
    long user =
        ScheduleTestData.user(jdbc, "hold_" + UUID.randomUUID(), "test-password", "PATIENT");
    jdbc.update("update patients set user_id = ? where id = ?", user, patientId);
    Ticket ticket =
        booking.bookOnline(
            user,
            new CreateRequest(
                schedule.publicId(),
                schedule.clinicId(),
                schedule.doctorId(),
                schedule.startAt(),
                null,
                null,
                service));
    assertThat(ticket.status()).isEqualTo(AppointmentStatus.HELD);
    return jdbc.queryForObject(
        "select id from appointments where public_id = ?", Long.class, ticket.publicId());
  }

  private void holdExpired(long id, int minutesAgo) {
    jdbc.update(
        "update appointments set hold_expires_at = now() - make_interval(mins => ?) where id = ?",
        minutesAgo,
        id);
  }

  private String status(long id) {
    return jdbc.queryForObject("select status from appointments where id = ?", String.class, id);
  }

  private int reservedSlots(long id) {
    return jdbc.queryForObject(
        "select count(*) from appointment_slots"
            + " where appointment_id = ? and released_at is null",
        Integer.class,
        id);
  }

  private UUID insertService() {
    UUID publicId = UUID.randomUUID();
    jdbc.update(
        "insert into medical_services (public_id, name, price, duration_minutes)"
            + " values (?, 'Khám lẻ', 100000, 20)",
        publicId);
    return publicId;
  }

  private ScheduleResponse morning(ScheduleTestData data) {
    Long shift = jdbc.queryForObject("select id from shifts where code = 'MORNING'", Long.class);
    return schedules.create(
        new SaveScheduleRequest(
            data.doctorId(),
            data.specialtyId(),
            data.clinicId(),
            data.roomId(),
            shift,
            data.workDate(),
            12,
            8));
  }
}
