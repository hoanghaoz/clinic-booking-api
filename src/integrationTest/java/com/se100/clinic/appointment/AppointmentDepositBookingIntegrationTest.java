package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.appointment.enums.AppointmentStatus;
import com.se100.clinic.auth.JwtTokenService;
import com.se100.clinic.schedule.ScheduleDtos.SaveScheduleRequest;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/** Booking while a deposit of 30 percent is required. */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef",
      "app.booking.deposit-percent=30",
      // Deposits cannot be turned on without a payment gateway.
      "app.payment.vnpay.tmn-code=TESTTMN1",
      "app.payment.vnpay.hash-secret=integration-test-hash-secret"
    })
class AppointmentDepositBookingIntegrationTest extends AbstractIntegrationTest {
  private static final String BASE = "/api/v1/appointments";

  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtTokenService jwt;
  @Autowired private ScheduleService schedules;
  @Autowired private AppointmentBookingService booking;

  @Test
  void onlineBooking_shouldHoldTheSlotAndAskForTheDeposit() {
    var data = ScheduleTestData.create(jdbc);
    String patient = patientToken(data.patientId());
    var schedule = morning(data);

    Instant before = Instant.now();
    var booked =
        request(HttpMethod.POST, BASE, patient, serviceBooking(schedule, insertService(99999)));
    Instant after = Instant.now();

    assertThat(booked.getStatusCode().value()).isEqualTo(201);
    Map<?, ?> ticket = data(booked);
    assertThat(ticket.get("status")).isEqualTo("HELD");
    // 30 percent of 99999 is 29999.7.
    assertThat(((Number) ticket.get("depositRequired")).longValue()).isEqualTo(29999);
    Instant holdExpiresAt = Instant.parse((String) ticket.get("holdExpiresAt"));
    assertThat(holdExpiresAt)
        .isBetween(
            before.plus(Duration.ofMinutes(15)).minusSeconds(1),
            after.plus(Duration.ofMinutes(15)));

    var row =
        jdbc.queryForMap(
            "select id, status, deposit_required, hold_expires_at from appointments where code = ?",
            ticket.get("code"));
    assertThat(row)
        .containsEntry("status", "HELD")
        .containsEntry("hold_expires_at", Timestamp.from(holdExpiresAt));
    assertThat(row.get("deposit_required").toString()).isEqualTo("29999.00");
    assertThat(
            jdbc.queryForObject(
                "select new_status from appointment_histories"
                    + " where appointment_id = ? and action = 'CREATED'",
                String.class,
                row.get("id")))
        .isEqualTo("HELD");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from appointment_slots"
                    + " where appointment_id = ? and released_at is null",
                Integer.class,
                row.get("id")))
        .isEqualTo(2);

    var reread =
        request(HttpMethod.GET, BASE + "/" + ticket.get("publicId") + "/ticket", patient, null);
    assertThat(data(reread).get("holdExpiresAt")).isEqualTo(ticket.get("holdExpiresAt"));
  }

  @Test
  void heldSlot_shouldNotBeBookableByAnotherPatient() {
    var data = ScheduleTestData.create(jdbc);
    var schedule = morning(data);
    UUID service = insertService(100000);
    String first = patientToken(data.patientId());
    String second = patientToken(ScheduleTestData.create(jdbc).patientId());
    assertThat(
            request(HttpMethod.POST, BASE, first, serviceBooking(schedule, service))
                .getStatusCode()
                .value())
        .isEqualTo(201);

    var rejected = request(HttpMethod.POST, BASE, second, serviceBooking(schedule, service));

    assertThat(rejected.getStatusCode().value()).isEqualTo(409);
  }

  @Test
  void onlineBooking_shouldBeConfirmed_whenTheDepositRoundsToZero() {
    var data = ScheduleTestData.create(jdbc);
    var schedule = morning(data);

    var booked =
        request(
            HttpMethod.POST,
            BASE,
            patientToken(data.patientId()),
            serviceBooking(schedule, insertService(3)));

    Map<?, ?> ticket = data(booked);
    assertThat(ticket.get("status")).isEqualTo("CONFIRMED");
    assertThat(((Number) ticket.get("depositRequired")).longValue()).isZero();
    assertThat(ticket.get("holdExpiresAt")).isNull();
  }

  @Test
  void deskBooking_shouldBeConfirmedWithoutADeposit() {
    var data = ScheduleTestData.create(jdbc);
    var schedule = morning(data);
    long user =
        ScheduleTestData.user(jdbc, "desk_" + UUID.randomUUID(), "test-password", "MEDICAL_STAFF");
    long staff =
        jdbc.queryForObject(
            "insert into staffs (public_id, user_id, name, status)"
                + " values (?, ?, 'Desk', 'WORKING') returning id",
            Long.class,
            UUID.randomUUID(),
            user);

    Ticket ticket =
        booking.bookAtDesk(
            data.patientId(), staff, serviceBooking(schedule, insertService(100000)));

    assertThat(ticket.status()).isEqualTo(AppointmentStatus.CONFIRMED);
    assertThat(ticket.depositRequired()).isEqualByComparingTo("0");
    assertThat(ticket.holdExpiresAt()).isNull();
  }

  private String patientToken(long patientId) {
    long user =
        ScheduleTestData.user(jdbc, "deposit_" + UUID.randomUUID(), "test-password", "PATIENT");
    jdbc.update("update patients set user_id = ? where id = ?", user, patientId);
    String subject =
        jdbc.queryForObject("select public_id::text from users where id = ?", String.class, user);
    return jwt.issue(subject).accessToken();
  }

  private UUID insertService(int price) {
    UUID publicId = UUID.randomUUID();
    jdbc.update(
        "insert into medical_services (public_id, name, price, duration_minutes)"
            + " values (?, 'Khám lẻ', ?, 20)",
        publicId,
        price);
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

  private static CreateRequest serviceBooking(ScheduleResponse schedule, UUID service) {
    return new CreateRequest(
        schedule.publicId(),
        schedule.clinicId(),
        schedule.doctorId(),
        schedule.startAt(),
        null,
        null,
        service);
  }

  private ResponseEntity<Map<String, Object>> request(
      HttpMethod method, String path, String token, Object body) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body, headers), new ParameterizedTypeReference<>() {});
  }

  private static Map<?, ?> data(ResponseEntity<Map<String, Object>> response) {
    return (Map<?, ?>) response.getBody().get("data");
  }
}
