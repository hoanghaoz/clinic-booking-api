package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.auth.JwtTokenService;
import com.se100.clinic.notification.WaitlistNotificationService;
import com.se100.clinic.schedule.ScheduleDtos.SaveScheduleRequest;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import com.se100.clinic.shared.mail.Mail;
import com.se100.clinic.shared.mail.MailService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Full end-to-end integration tests for WAIT-01, WAIT-02, WAIT-03 and NOTI-02 against real
 * PostgreSQL, Flyway migrations, JWT security, AppointmentReservationService and notifications.
 */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef",
      "spring.rabbitmq.listener.simple.auto-startup=false",
      "spring.rabbitmq.listener.direct.auto-startup=false"
    })
class WaitlistIntegrationTest extends AbstractIntegrationTest {

  private static final String WAITLISTS = "/api/v1/waitlists";
  private static final String APPOINTMENTS = "/api/v1/appointments";

  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtTokenService jwt;
  @Autowired private ScheduleService schedules;
  @Autowired private WaitlistExpiryJob expiryJob;
  @Autowired private HoldExpiryJob holdExpiryJob;
  @Autowired private WaitlistNotificationService notificationService;

  @MockitoBean private MailService mailService;

  private record PatientAccount(long patientId, long userId, String token) {}

  /** A full shift where the first of two waiting patients has just been offered the only slot. */
  private record OfferedQueue(
      PatientAccount first, UUID firstEntry, PatientAccount second, UUID secondEntry) {}

  @BeforeEach
  void resetMailMock() {
    reset(mailService);
  }

  /**
   * Covers WAIT-01, WAIT-02 (VIP > FIFO), WAIT-03 (cancel -> HELD + confirm -> CONFIRMED), NOTI-02
   * (IN_APP + EMAIL), plus edge cases #1 (slot still available), #2 (duplicate), #3a (past window),
   * and #8 (HELD blocks other patients from booking).
   */
  @Test
  void fullWaitlistFlow_priorityOrderingCancelOfferHoldProtectionAndConfirmation() {
    var data = ScheduleTestData.create(jdbc);
    // Capacity = 1 general visit so 1 booking makes the shift full for 20-min visits.
    ScheduleResponse schedule = morning(data, data.workDate(), 1, 1);
    UUID serviceId = insertService(20);

    PatientAccount holder = patientAccount("PERSONAL");
    PatientAccount personalFirst = patientAccount("PERSONAL");
    PatientAccount personalSecond = patientAccount("PERSONAL");
    PatientAccount vipThird = patientAccount("VIP");
    PatientAccount intruder = patientAccount("PERSONAL");

    // Edge case #1: shift still has open capacity -> waitlist registration must be rejected.
    var stillFree =
        post(
            WAITLISTS,
            personalFirst.token(),
            waitlistRequest(schedule, null, null, null, null, serviceId));
    assertThat(stillFree.getStatusCode().value()).isEqualTo(409);
    assertThat(stillFree.getBody()).containsEntry("code", "WAITLIST_SLOT_AVAILABLE");

    // Edge case #3a: past time window -> rejected.
    var pastWindow =
        post(
            WAITLISTS,
            personalFirst.token(),
            waitlistRequest(
                schedule, Instant.now().minusSeconds(1200), null, null, null, serviceId));
    assertThat(pastWindow.getStatusCode().value()).isEqualTo(400);
    assertThat(pastWindow.getBody()).containsEntry("code", "BOOKING_START_IN_PAST");

    // Book the only general visit so the shift becomes full.
    UUID bookedId = bookService(holder.token(), schedule, schedule.startAt(), serviceId);

    // Register Personal #1, Personal #2, then VIP #3.
    var w1Res =
        post(
            WAITLISTS,
            personalFirst.token(),
            waitlistRequest(schedule, null, null, null, null, serviceId));
    assertThat(w1Res.getStatusCode().value()).isEqualTo(201);
    assertThat(w1Res.getHeaders().getLocation()).isNotNull();

    // Edge case #2: duplicate registration for same target and window -> 409 WAITLIST_DUPLICATE.
    var dupRes =
        post(
            WAITLISTS,
            personalFirst.token(),
            waitlistRequest(schedule, null, null, null, null, serviceId));
    assertThat(dupRes.getStatusCode().value()).isEqualTo(409);
    assertThat(dupRes.getBody()).containsEntry("code", "WAITLIST_DUPLICATE");

    var w2Res =
        post(
            WAITLISTS,
            personalSecond.token(),
            waitlistRequest(schedule, null, null, null, null, serviceId));
    assertThat(w2Res.getStatusCode().value()).isEqualTo(201);

    var w3Res =
        post(
            WAITLISTS,
            vipThird.token(),
            waitlistRequest(schedule, null, null, null, null, serviceId));
    assertThat(w3Res.getStatusCode().value()).isEqualTo(201);
    Map<String, Object> vipEntry = data(w3Res);
    UUID vipWaitlistId = UUID.fromString((String) vipEntry.get("publicId"));

    // Verify WAIT-02 ordering: VIP #3 is position 1, Personal #1 is position 2, Personal #2 is 3.
    assertThat(((Number) vipEntry.get("priority")).intValue()).isEqualTo(100);
    assertThat(((Number) vipEntry.get("queuePosition")).intValue()).isEqualTo(1);
    assertThat(
            ((Number)
                    data(get(
                            WAITLISTS + "/me/" + data(w1Res).get("publicId"),
                            personalFirst.token()))
                        .get("queuePosition"))
                .intValue())
        .isEqualTo(2);
    assertThat(
            ((Number)
                    data(get(
                            WAITLISTS + "/me/" + data(w2Res).get("publicId"),
                            personalSecond.token()))
                        .get("queuePosition"))
                .intValue())
        .isEqualTo(3);

    AtomicInteger emailsSent = new AtomicInteger();
    doAnswer(
            inv -> {
              emailsSent.incrementAndGet();
              return null;
            })
        .when(mailService)
        .send(any(Mail.class));

    // Holder cancels appointment -> VIP #3 automatically offered HELD slot + notified
    // (IN_APP+EMAIL).
    var cancelRes =
        patch(
            APPOINTMENTS + "/me/" + bookedId,
            holder.token(),
            Map.of("action", "CANCEL", "reason", "Bận đột xuất"));
    assertThat(cancelRes.getStatusCode().value()).isEqualTo(200);

    Map<String, Object> vipAfterCancel =
        data(get(WAITLISTS + "/me/" + vipWaitlistId, vipThird.token()));
    assertThat(vipAfterCancel.get("status")).isEqualTo("OFFERED");
    assertThat(vipAfterCancel.get("offeredAppointmentPublicId")).isNotNull();
    assertThat(vipAfterCancel.get("offerExpiresAt")).isNotNull();
    assertThat(vipAfterCancel.get("notifiedAt")).isNotNull();
    assertThat(emailsSent.get()).isEqualTo(1);

    // Check IN_APP notification delivered in /api/v1/notifications.
    var inbox = get("/api/v1/notifications", vipThird.token());
    assertThat(inbox.getStatusCode().value()).isEqualTo(200);
    List<?> notis = (List<?>) inbox.getBody().get("data");
    assertThat(notis).hasSize(1);
    assertThat(((Map<?, ?>) notis.getFirst()).get("type")).isEqualTo("WAITLIST_OFFER");

    // Edge case #8: while HELD, another patient cannot book that slot.
    var intruderAttempt =
        post(
            APPOINTMENTS,
            intruder.token(),
            Map.of(
                "schedulePublicId", schedule.publicId(),
                "clinicId", schedule.clinicId(),
                "doctorId", schedule.doctorId(),
                "startAt", schedule.startAt(),
                "servicePublicId", serviceId));
    assertThat(intruderAttempt.getStatusCode().value()).isEqualTo(409);

    // VIP #3 confirms offer within deadline -> CONFIRMED ticket with QR, waitlist becomes BOOKED.
    var confirmRes = post(WAITLISTS + "/me/" + vipWaitlistId + "/confirm", vipThird.token(), null);
    assertThat(confirmRes.getStatusCode().value()).isEqualTo(200);
    Map<String, Object> ticket = data(confirmRes);
    assertThat(ticket.get("status")).isEqualTo("CONFIRMED");
    assertThat(ticket.get("qrPngBase64")).isNotNull();
    assertThat(ticket.get("holdExpiresAt")).isNull();

    Map<String, Object> vipFinal = data(get(WAITLISTS + "/me/" + vipWaitlistId, vipThird.token()));
    assertThat(vipFinal.get("status")).isEqualTo("BOOKED");
  }

  /**
   * Covers reschedule triggering waitlist, plus edge case #10 (cancel with nobody waiting leaves
   * slot open normally).
   */
  @Test
  void rescheduleShouldOfferWaitlist_andCancelWithNoWaitersShouldReopenSlotNormally() {
    var data = ScheduleTestData.create(jdbc);
    ScheduleResponse morningA = morning(data, data.workDate(), 1, 1);
    ScheduleResponse morningB = morning(data, data.workDate().plusDays(1), 2, 2);
    UUID serviceId = insertService(20);

    PatientAccount holder = patientAccount("PERSONAL");
    PatientAccount waiter = patientAccount("PERSONAL");

    UUID apptId = bookService(holder.token(), morningA, morningA.startAt(), serviceId);
    var wlRes =
        post(
            WAITLISTS,
            waiter.token(),
            waitlistRequest(morningA, null, null, null, null, serviceId));
    assertThat(wlRes.getStatusCode().value()).isEqualTo(201);
    UUID wlId = UUID.fromString((String) data(wlRes).get("publicId"));

    // Holder reschedules from morningA to morningB -> morningA frees up and offers waiter!
    var resched =
        patch(
            APPOINTMENTS + "/me/" + apptId,
            holder.token(),
            Map.of(
                "action", "RESCHEDULE",
                "schedulePublicId", morningB.publicId(),
                "startAt", morningB.startAt()));
    assertThat(resched.getStatusCode().value()).isEqualTo(200);

    Map<String, Object> waiterItem = data(get(WAITLISTS + "/me/" + wlId, waiter.token()));
    assertThat(waiterItem.get("status")).isEqualTo("OFFERED");

    // Edge case #10: cancel appointment on morningB (nobody waiting) -> slot opens normally.
    var cancelB =
        patch(
            APPOINTMENTS + "/me/" + apptId,
            holder.token(),
            Map.of("action", "CANCEL", "reason", "Không thể đi"));
    assertThat(cancelB.getStatusCode().value()).isEqualTo(200);

    PatientAccount freshBooker = patientAccount("PERSONAL");
    UUID rebooked = bookService(freshBooker.token(), morningB, morningB.startAt(), serviceId);
    assertThat(rebooked).isNotNull();
  }

  /**
   * Covers edge cases #3b (stale waiting entry expired), #4 (conflict overlap & other clinic same
   * shift), #5 (online booking restriction blocks registration & skips during offer), and #6 (30m
   * candidate skipped when only 20m is freed; 20m candidate next in line receives offer).
   */
  @Test
  void edgeCases_conflictsRestrictionsDurationMismatchAndPastEntriesShouldSkipToNextEligible() {
    var dataA = ScheduleTestData.create(jdbc);
    var dataB = ScheduleTestData.create(jdbc);
    ScheduleResponse scheduleA = morning(dataA, dataA.workDate(), 12, 8);
    ScheduleResponse scheduleB = morning(dataB, dataA.workDate(), 12, 8);
    UUID service20 = insertService(20);
    UUID service30 = insertService(30);

    Instant slot0 = scheduleA.startAt(); // 08:00
    Instant slot20 = slot0.plusSeconds(1200); // 08:20
    Instant slot40 = slot0.plusSeconds(2400); // 08:40

    PatientAccount holder0 = patientAccount("PERSONAL");
    PatientAccount holder1 = patientAccount("PERSONAL");
    PatientAccount blockedAtRegister = patientAccount("PERSONAL");
    PatientAccount staleWaiter = patientAccount("VIP");
    PatientAccount blockedLater = patientAccount("VIP");
    PatientAccount otherClinicConflict = patientAccount("VIP");
    PatientAccount needs30Min = patientAccount("VIP");
    PatientAccount eligible20Min = patientAccount("PERSONAL");

    // Occupy 08:00-08:20 and 08:20-08:40 on scheduleA.
    UUID appt0 = bookService(holder0.token(), scheduleA, slot0, service20);
    bookService(holder1.token(), scheduleA, slot20, service20);

    // Edge case #5a: restricted patient cannot register on waitlist.
    restrictPatient(blockedAtRegister.patientId(), appt0);
    var restrictedReg =
        post(
            WAITLISTS,
            blockedAtRegister.token(),
            waitlistRequest(scheduleA, slot0, slot20, null, null, service20));
    assertThat(restrictedReg.getStatusCode().value()).isEqualTo(403);
    assertThat(restrictedReg.getBody()).containsEntry("code", "ONLINE_BOOKING_RESTRICTED");

    // Edge case #3b: stale WAITING entry with past window at highest priority must expire & skip.
    var wStale =
        post(
            WAITLISTS,
            staleWaiter.token(),
            waitlistRequest(scheduleA, slot0, slot20, null, null, service20));
    assertThat(wStale.getStatusCode().value()).isEqualTo(201);
    UUID wStaleId = UUID.fromString((String) data(wStale).get("publicId"));
    jdbc.update(
        """
        update appointment_waitlists
        set priority = 200,
            requested_start_at = now() - interval '60 minutes',
            requested_end_at = now() - interval '40 minutes'
        where public_id = ?
        """,
        wStaleId);

    // Register VIP candidates ahead of eligible20Min:
    // 1. blockedLater (VIP) wants 08:00-08:20, will be restricted before cancel.
    var wBlocked =
        post(
            WAITLISTS,
            blockedLater.token(),
            waitlistRequest(scheduleA, slot0, slot20, null, null, service20));
    assertThat(wBlocked.getStatusCode().value()).isEqualTo(201);
    restrictPatient(blockedLater.patientId(), appt0);

    // 2. otherClinicConflict (VIP) wants 08:00-08:20, but books Clinic B in the same morning shift!
    var wOtherClinic =
        post(
            WAITLISTS,
            otherClinicConflict.token(),
            waitlistRequest(scheduleA, slot0, slot20, null, null, service20));
    assertThat(wOtherClinic.getStatusCode().value()).isEqualTo(201);
    bookService(otherClinicConflict.token(), scheduleB, slot40, service20);

    // 3. needs30Min (VIP) wants 08:00-08:30 (30 min), but cancelling appt0 only frees 20 min!
    var w30 =
        post(
            WAITLISTS,
            needs30Min.token(),
            waitlistRequest(scheduleA, slot0, slot0.plusSeconds(1800), null, null, service30));
    assertThat(w30.getStatusCode().value()).isEqualTo(201);

    // 4. eligible20Min (PERSONAL) wants 08:00-08:20 (20 min).
    var w20 =
        post(
            WAITLISTS,
            eligible20Min.token(),
            waitlistRequest(scheduleA, slot0, slot20, null, null, service20));
    assertThat(w20.getStatusCode().value()).isEqualTo(201);
    UUID w20Id = UUID.fromString((String) data(w20).get("publicId"));

    // Cancel appt0 (frees ONLY 08:00-08:20 = 20 minutes).
    var cancel =
        patch(
            APPOINTMENTS + "/me/" + appt0,
            holder0.token(),
            Map.of("action", "CANCEL", "reason", "Hủy khám"));
    assertThat(cancel.getStatusCode().value()).isEqualTo(200);

    // Stale waiter is marked EXPIRED; VIPs #1, #2, #3 stay WAITING; eligible20Min is OFFERED!
    assertThat(data(get(WAITLISTS + "/me/" + wStaleId, staleWaiter.token())).get("status"))
        .isEqualTo("EXPIRED");
    assertThat(
            data(get(WAITLISTS + "/me/" + data(wBlocked).get("publicId"), blockedLater.token()))
                .get("status"))
        .isEqualTo("WAITING");
    assertThat(
            data(get(
                    WAITLISTS + "/me/" + data(wOtherClinic).get("publicId"),
                    otherClinicConflict.token()))
                .get("status"))
        .isEqualTo("WAITING");
    assertThat(
            data(get(WAITLISTS + "/me/" + data(w30).get("publicId"), needs30Min.token()))
                .get("status"))
        .isEqualTo("WAITING");
    assertThat(data(get(WAITLISTS + "/me/" + w20Id, eligible20Min.token())).get("status"))
        .isEqualTo("OFFERED");
  }

  /**
   * Covers edge case #7: two appointments cancelled concurrently on the same schedule with 2
   * waiting patients -> each slot invites 1 unique patient, never inviting the same patient twice.
   */
  @Test
  void concurrentCancellations_shouldOfferEachSlotToOneUniquePatientWithoutDuplicates()
      throws Exception {
    var data = ScheduleTestData.create(jdbc);
    ScheduleResponse schedule = morning(data, data.workDate(), 2, 2);
    UUID service20 = insertService(20);

    PatientAccount h1 = patientAccount("PERSONAL");
    PatientAccount h2 = patientAccount("PERSONAL");
    PatientAccount w1 = patientAccount("PERSONAL");
    PatientAccount w2 = patientAccount("PERSONAL");

    UUID appt1 = bookService(h1.token(), schedule, schedule.startAt(), service20);
    UUID appt2 = bookService(h2.token(), schedule, schedule.startAt().plusSeconds(1200), service20);

    UUID wl1 =
        UUID.fromString(
            (String)
                data(post(
                        WAITLISTS,
                        w1.token(),
                        waitlistRequest(schedule, null, null, null, null, service20)))
                    .get("publicId"));
    UUID wl2 =
        UUID.fromString(
            (String)
                data(post(
                        WAITLISTS,
                        w2.token(),
                        waitlistRequest(schedule, null, null, null, null, service20)))
                    .get("publicId"));

    // Fire both cancellations simultaneously.
    var pool = Executors.newFixedThreadPool(2);
    CountDownLatch ready = new CountDownLatch(2);
    CountDownLatch go = new CountDownLatch(1);
    try {
      Callable<Integer> c1 =
          () -> {
            ready.countDown();
            go.await();
            return patch(
                    APPOINTMENTS + "/me/" + appt1,
                    h1.token(),
                    Map.of("action", "CANCEL", "reason", "Concurrent 1"))
                .getStatusCode()
                .value();
          };
      Callable<Integer> c2 =
          () -> {
            ready.countDown();
            go.await();
            return patch(
                    APPOINTMENTS + "/me/" + appt2,
                    h2.token(),
                    Map.of("action", "CANCEL", "reason", "Concurrent 2"))
                .getStatusCode()
                .value();
          };
      Future<Integer> f1 = pool.submit(c1);
      Future<Integer> f2 = pool.submit(c2);
      ready.await(5, TimeUnit.SECONDS);
      go.countDown();
      assertThat(f1.get(15, TimeUnit.SECONDS)).isEqualTo(200);
      assertThat(f2.get(15, TimeUnit.SECONDS)).isEqualTo(200);
    } finally {
      pool.shutdownNow();
    }

    Map<String, Object> item1 = data(get(WAITLISTS + "/me/" + wl1, w1.token()));
    Map<String, Object> item2 = data(get(WAITLISTS + "/me/" + wl2, w2.token()));
    assertThat(item1.get("status")).isEqualTo("OFFERED");
    assertThat(item2.get("status")).isEqualTo("OFFERED");
    assertThat(item1.get("offeredAppointmentPublicId"))
        .isNotEqualTo(item2.get("offeredAppointmentPublicId"));
    assertThat(item1.get("offeredStartAt")).isNotEqualTo(item2.get("offeredStartAt"));
  }

  /**
   * Covers edge case #9 (expired hold rejects late confirm & releases slot) and edge case #11
   * (email delivery failure -> retry succeeds once without duplicating IN_APP or EMAIL).
   */
  @Test
  void offerExpiryAndNotificationRetry_shouldReleaseSlotRejectLateConfirmAndAvoidDuplicates() {
    var data = ScheduleTestData.create(jdbc);
    ScheduleResponse schedule = morning(data, data.workDate(), 1, 1);
    UUID service20 = insertService(20);

    PatientAccount holder = patientAccount("PERSONAL");
    PatientAccount waiter = patientAccount("PERSONAL");
    PatientAccount laterBooker = patientAccount("PERSONAL");

    UUID bookedId = bookService(holder.token(), schedule, schedule.startAt(), service20);
    UUID wlId =
        UUID.fromString(
            (String)
                data(post(
                        WAITLISTS,
                        waiter.token(),
                        waitlistRequest(schedule, null, null, null, null, service20)))
                    .get("publicId"));

    // Edge case #11: fail SMTP on the initial offer dispatch.
    doThrow(new MailSendException("Simulated SMTP outage")).when(mailService).send(any(Mail.class));

    assertThat(
            patch(
                    APPOINTMENTS + "/me/" + bookedId,
                    holder.token(),
                    Map.of("action", "CANCEL", "reason", "Hủy"))
                .getStatusCode()
                .value())
        .isEqualTo(200);

    Long internalWaitlistId =
        jdbc.queryForObject(
            "select id from appointment_waitlists where public_id = ?", Long.class, wlId);

    // IN_APP succeeded immediately (1 row SENT), EMAIL recorded as FAILED (attempt 1).
    assertThat(
            jdbc.queryForObject(
                "select count(*) from notifications where waitlist_id = ? and channel = 'IN_APP' and status = 'SENT'",
                Integer.class,
                internalWaitlistId))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForMap(
                "select status, attempt_count from notifications where waitlist_id = ? and channel = 'EMAIL'",
                internalWaitlistId))
        .containsEntry("status", "FAILED")
        .containsEntry("attempt_count", 1);

    // Recover SMTP, make retry due immediately, and invoke retry twice -> sent once, zero dupes!
    reset(mailService);
    AtomicInteger retryEmails = new AtomicInteger();
    doAnswer(
            inv -> {
              retryEmails.incrementAndGet();
              return null;
            })
        .when(mailService)
        .send(any(Mail.class));
    jdbc.update(
        "update notifications set next_attempt_at = now() - interval '1 second' where waitlist_id = ?",
        internalWaitlistId);

    assertThat(notificationService.retryFailedOffers()).isGreaterThanOrEqualTo(1);
    assertThat(notificationService.retryFailedOffers()).isZero();
    assertThat(retryEmails.get()).isEqualTo(1);
    assertThat(
            jdbc.queryForMap(
                "select status, attempt_count from notifications where waitlist_id = ? and channel = 'EMAIL'",
                internalWaitlistId))
        .containsEntry("status", "SENT")
        .containsEntry("attempt_count", 2);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from notifications where waitlist_id = ? and channel = 'IN_APP'",
                Integer.class,
                internalWaitlistId))
        .isEqualTo(1);

    // Edge case #9: expire the offer deadline -> late confirm rejected, expiry job frees slot!
    jdbc.update(
        "update appointment_waitlists set offer_expires_at = now() - interval '1 minute' where id = ?",
        internalWaitlistId);
    Long offeredApptId =
        jdbc.queryForObject(
            "select offered_appointment_id from appointment_waitlists where id = ?",
            Long.class,
            internalWaitlistId);
    jdbc.update(
        "update appointments set hold_expires_at = now() - interval '1 minute' where id = ?",
        offeredApptId);

    var lateConfirm = post(WAITLISTS + "/me/" + wlId + "/confirm", waiter.token(), null);
    assertThat(lateConfirm.getStatusCode().value()).isEqualTo(409);
    assertThat(lateConfirm.getBody()).containsEntry("code", "WAITLIST_OFFER_EXPIRED");

    expiryJob.expireWaitlistEntries();

    assertThat(
            jdbc.queryForObject(
                "select status from appointment_waitlists where id = ?",
                String.class,
                internalWaitlistId))
        .isEqualTo("EXPIRED");
    assertThat(
            jdbc.queryForObject(
                "select status from appointments where id = ?", String.class, offeredApptId))
        .isEqualTo("EXPIRED");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from appointment_slots where appointment_id = ? and released_at is null",
                Integer.class,
                offeredApptId))
        .isZero();

    // Slot is now free for another patient to book!
    UUID rebooked = bookService(laterBooker.token(), schedule, schedule.startAt(), service20);
    assertThat(rebooked).isNotNull();
  }

  /** Covers WAIT-01 for a medical package and patient declining an active OFFERED hold. */
  @Test
  void packageWaitlistAndDeclineOffer_shouldWorkAndReleaseHeldSlots() {
    var data = ScheduleTestData.create(jdbc);
    ScheduleResponse schedule = morning(data, data.workDate(), 1, 1);
    UUID packageId = insertPackage(data.specialtyId(), 30);

    PatientAccount holder = patientAccount("PERSONAL");
    PatientAccount waiter = patientAccount("PERSONAL");
    PatientAccount freshBooker = patientAccount("PERSONAL");

    var bookedRes =
        post(
            APPOINTMENTS,
            holder.token(),
            Map.of(
                "schedulePublicId", schedule.publicId(),
                "clinicId", schedule.clinicId(),
                "doctorId", schedule.doctorId(),
                "startAt", schedule.startAt(),
                "packagePublicId", packageId,
                "packageVersion", "v1.0"));
    assertThat(bookedRes.getStatusCode().value()).isEqualTo(201);
    UUID apptId = UUID.fromString((String) data(bookedRes).get("publicId"));

    var wlRes =
        post(
            WAITLISTS,
            waiter.token(),
            waitlistRequest(schedule, null, null, packageId, "v1.0", null));
    assertThat(wlRes.getStatusCode().value()).isEqualTo(201);
    Map<String, Object> created = data(wlRes);
    UUID wlId = UUID.fromString((String) created.get("publicId"));
    assertThat(created.get("packagePublicId")).isEqualTo(packageId.toString());
    assertThat(created.get("packageVersion")).isEqualTo("v1.0");
    assertThat(((Number) created.get("durationMinutes")).intValue()).isEqualTo(30);

    // Cancel holder -> waiter receives HELD offer for the 30-minute package.
    assertThat(
            patch(
                    APPOINTMENTS + "/me/" + apptId,
                    holder.token(),
                    Map.of("action", "CANCEL", "reason", "Đổi kế hoạch"))
                .getStatusCode()
                .value())
        .isEqualTo(200);
    assertThat(data(get(WAITLISTS + "/me/" + wlId, waiter.token())).get("status"))
        .isEqualTo("OFFERED");

    // Waiter declines via DELETE -> 204, waitlist CANCELLED, HELD appointment released.
    var decline = call(HttpMethod.DELETE, WAITLISTS + "/me/" + wlId, waiter.token(), null);
    assertThat(decline.getStatusCode().value()).isEqualTo(204);
    assertThat(data(get(WAITLISTS + "/me/" + wlId, waiter.token())).get("status"))
        .isEqualTo("CANCELLED");

    // Slot is free again for another patient to book.
    var rebook =
        post(
            APPOINTMENTS,
            freshBooker.token(),
            Map.of(
                "schedulePublicId", schedule.publicId(),
                "clinicId", schedule.clinicId(),
                "doctorId", schedule.doctorId(),
                "startAt", schedule.startAt(),
                "packagePublicId", packageId,
                "packageVersion", "v1.0"));
    assertThat(rebook.getStatusCode().value()).isEqualTo(201);
  }

  /** EXT-06: an offer without deposit that is not confirmed in time passes to the next patient. */
  @Test
  void expiredOffer_shouldInviteNextWaitingPatient() {
    OfferedQueue queue = offerToFirstOfTwoWaiters();
    jdbc.update(
        "update appointment_waitlists set offer_expires_at = now() - interval '1 minute'"
            + " where public_id = ?",
        queue.firstEntry());

    expiryJob.expireWaitlistEntries();

    assertOfferPassedOn(queue, "EXPIRED");
  }

  /** EXT-06: the same applies when the offer waited for a deposit that never arrived. */
  @Test
  void expiredDepositOffer_shouldInviteNextWaitingPatient() {
    OfferedQueue queue = offerToFirstOfTwoWaiters();
    jdbc.update(
        """
        update appointments set deposit_required = 100000,
          hold_expires_at = now() - interval '1 hour'
        where id = (select offered_appointment_id from appointment_waitlists where public_id = ?)
        """,
        queue.firstEntry());

    holdExpiryJob.expireUnpaidHolds();

    assertOfferPassedOn(queue, "EXPIRED");
  }

  @Test
  void declinedOffer_shouldInviteNextWaitingPatient() {
    OfferedQueue queue = offerToFirstOfTwoWaiters();

    var decline =
        call(
            HttpMethod.DELETE,
            WAITLISTS + "/me/" + queue.firstEntry(),
            queue.first().token(),
            null);
    assertThat(decline.getStatusCode().value()).isEqualTo(204);

    assertOfferPassedOn(queue, "CANCELLED");
  }

  @Test
  void cancelledHeldAppointment_shouldInviteNextWaitingPatient() {
    OfferedQueue queue = offerToFirstOfTwoWaiters();
    Object held =
        data(get(WAITLISTS + "/me/" + queue.firstEntry(), queue.first().token()))
            .get("offeredAppointmentPublicId");

    var cancel =
        patch(
            APPOINTMENTS + "/me/" + held,
            queue.first().token(),
            Map.of("action", "CANCEL", "reason", "Không đi được"));
    assertThat(cancel.getStatusCode().value()).isEqualTo(200);

    assertOfferPassedOn(queue, "CANCELLED");
  }

  private OfferedQueue offerToFirstOfTwoWaiters() {
    var data = ScheduleTestData.create(jdbc);
    ScheduleResponse schedule = morning(data, data.workDate(), 1, 1);
    UUID service = insertService(20);
    PatientAccount holder = patientAccount("PERSONAL");
    PatientAccount first = patientAccount("PERSONAL");
    PatientAccount second = patientAccount("PERSONAL");

    UUID booked = bookService(holder.token(), schedule, schedule.startAt(), service);
    UUID firstEntry = joinWaitlist(first, schedule, service);
    UUID secondEntry = joinWaitlist(second, schedule, service);
    var cancel =
        patch(
            APPOINTMENTS + "/me/" + booked,
            holder.token(),
            Map.of("action", "CANCEL", "reason", "Hủy"));
    assertThat(cancel.getStatusCode().value()).isEqualTo(200);
    assertThat(entryStatus(first, firstEntry)).isEqualTo("OFFERED");
    assertThat(entryStatus(second, secondEntry)).isEqualTo("WAITING");
    return new OfferedQueue(first, firstEntry, second, secondEntry);
  }

  private void assertOfferPassedOn(OfferedQueue queue, String firstStatus) {
    assertThat(entryStatus(queue.first(), queue.firstEntry())).isEqualTo(firstStatus);
    assertThat(entryStatus(queue.second(), queue.secondEntry())).isEqualTo("OFFERED");
  }

  private UUID joinWaitlist(PatientAccount patient, ScheduleResponse schedule, UUID service) {
    var response =
        post(
            WAITLISTS, patient.token(), waitlistRequest(schedule, null, null, null, null, service));
    assertThat(response.getStatusCode().value()).isEqualTo(201);
    return UUID.fromString((String) data(response).get("publicId"));
  }

  private Object entryStatus(PatientAccount patient, UUID entry) {
    return data(get(WAITLISTS + "/me/" + entry, patient.token())).get("status");
  }

  private UUID insertPackage(long specialtyId, int durationMinutes) {
    UUID publicId = UUID.randomUUID();
    String suffix = publicId.toString().substring(0, 8);
    long packageId =
        jdbc.queryForObject(
            "insert into medical_packages (public_id, code, name) values (?, ?, ?) returning id",
            Long.class,
            publicId,
            "PKG-" + suffix,
            "Gói khám " + suffix);
    jdbc.update(
        """
        insert into package_versions (package_id, version, code, name, unit_price, class, status,
          consultation_minutes, effective_from)
        values (?, 'v1.0', ?, ?, 1500000, 'STANDARD', 'OPENING', ?, now() - interval '1 day')
        """,
        packageId,
        "PKG-" + suffix + "-V1",
        "Gói khám " + suffix,
        durationMinutes);
    jdbc.update(
        "insert into package_specialities (package_id, specialty_id) values (?, ?)",
        packageId,
        specialtyId);
    return publicId;
  }

  private PatientAccount patientAccount(String patientClass) {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    long userId = ScheduleTestData.user(jdbc, "wl_" + suffix, "test-password", "PATIENT");
    long patientId =
        jdbc.queryForObject(
            """
            insert into patients (public_id, user_id, full_name, date_of_birth, gender,
              identity_type, identity_number, identity_issuer, phone, contact_email, address, class)
            values (?, ?, ?, '1995-01-01', 'MALE', 'CCCD', ?, 'VN', '0901111111', ?, 'TP.HCM', ?)
            returning id
            """,
            Long.class,
            UUID.randomUUID(),
            userId,
            "Patient " + suffix,
            "ID" + suffix,
            "wl_" + suffix + "@example.com",
            patientClass);
    String subject =
        jdbc.queryForObject("select public_id::text from users where id = ?", String.class, userId);
    return new PatientAccount(patientId, userId, jwt.issue(subject).accessToken());
  }

  private void restrictPatient(long patientId, UUID appointmentPublicId) {
    Long appointmentId =
        jdbc.queryForObject(
            "select id from appointments where public_id = ?", Long.class, appointmentPublicId);
    jdbc.update(
        """
        insert into patient_violations (public_id, code, patient_id, appointment_id, type,
          description, occurred_at, booking_restricted_from, booking_restricted_until)
        values (?, ?, ?, ?, 'NO_SHOW', 'No-show quá hạn', now(),
          now() - interval '1 hour', now() + interval '30 days')
        """,
        UUID.randomUUID(),
        "VP-" + UUID.randomUUID().toString().substring(0, 12),
        patientId,
        appointmentId);
  }

  private UUID insertService(int durationMinutes) {
    UUID publicId = UUID.randomUUID();
    jdbc.update(
        "insert into medical_services (public_id, name, price, duration_minutes) values (?, ?, 200000, ?)",
        publicId,
        "Dịch vụ " + durationMinutes + "p",
        durationMinutes);
    return publicId;
  }

  private ScheduleResponse morning(
      ScheduleTestData data, LocalDate workDate, int generalCap, int specialistCap) {
    Long shift = jdbc.queryForObject("select id from shifts where code = 'MORNING'", Long.class);
    return schedules.create(
        new SaveScheduleRequest(
            data.doctorId(),
            data.specialtyId(),
            data.clinicId(),
            data.roomId(),
            shift,
            workDate,
            generalCap,
            specialistCap));
  }

  private UUID bookService(
      String token, ScheduleResponse schedule, Instant startAt, UUID serviceId) {
    var response =
        post(
            APPOINTMENTS,
            token,
            Map.of(
                "schedulePublicId", schedule.publicId(),
                "clinicId", schedule.clinicId(),
                "doctorId", schedule.doctorId(),
                "startAt", startAt,
                "servicePublicId", serviceId));
    assertThat(response.getStatusCode().value()).isEqualTo(201);
    return UUID.fromString((String) data(response).get("publicId"));
  }

  private Map<String, Object> waitlistRequest(
      ScheduleResponse schedule,
      Instant startAt,
      Instant endAt,
      UUID packagePublicId,
      String packageVersion,
      UUID servicePublicId) {
    Map<String, Object> body = new HashMap<>();
    body.put("schedulePublicId", schedule.publicId());
    body.put("clinicId", schedule.clinicId());
    body.put("doctorId", schedule.doctorId());
    if (startAt != null) {
      body.put("requestedStartAt", startAt);
    }
    if (endAt != null) {
      body.put("requestedEndAt", endAt);
    }
    if (packagePublicId != null) {
      body.put("packagePublicId", packagePublicId);
      body.put("packageVersion", packageVersion);
    }
    if (servicePublicId != null) {
      body.put("servicePublicId", servicePublicId);
    }
    return body;
  }

  private ResponseEntity<Map<String, Object>> get(String path, String token) {
    return call(HttpMethod.GET, path, token, null);
  }

  private ResponseEntity<Map<String, Object>> post(String path, String token, Object body) {
    return call(HttpMethod.POST, path, token, body);
  }

  private ResponseEntity<Map<String, Object>> patch(String path, String token, Object body) {
    return call(HttpMethod.PATCH, path, token, body);
  }

  private ResponseEntity<Map<String, Object>> call(
      HttpMethod method, String path, String token, Object body) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    if (body != null) {
      headers.setContentType(MediaType.APPLICATION_JSON);
    }
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body, headers), new ParameterizedTypeReference<>() {});
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> data(ResponseEntity<Map<String, Object>> response) {
    return (Map<String, Object>) response.getBody().get("data");
  }
}
