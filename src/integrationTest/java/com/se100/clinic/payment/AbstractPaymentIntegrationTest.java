package com.se100.clinic.payment;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.appointment.AppointmentBookingService;
import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import com.se100.clinic.auth.JwtTokenService;
import com.se100.clinic.schedule.ScheduleDtos.SaveScheduleRequest;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** A 30 percent deposit and made-up VNPAY credentials. Nothing here calls VNPAY. */
@TestPropertySource(
    properties = {
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef",
      "app.booking.deposit-percent=30",
      "app.payment.vnpay.tmn-code=TESTTMN1",
      "app.payment.vnpay.hash-secret=integration-test-hash-secret"
    })
abstract class AbstractPaymentIntegrationTest extends AbstractIntegrationTest {
  protected static final String PAYMENTS = "/api/v1/payments";

  @Autowired protected JdbcTemplate jdbc;
  @Autowired protected TransactionTemplate transaction;
  @Autowired private ScheduleService schedules;
  @Autowired private AppointmentBookingService booking;
  @Autowired private JwtTokenService jwt;

  /** An online booking for a visit next week, with the patient's access token. */
  protected record Booked(long id, UUID publicId, long patientId, String token) {}

  /** Books a visit priced at {@code price}, so the deposit is 30 percent of it rounded down. */
  protected Booked book(int price) {
    var data = ScheduleTestData.create(jdbc);
    UUID service = UUID.randomUUID();
    jdbc.update(
        "insert into medical_services (public_id, name, price, duration_minutes)"
            + " values (?, 'Khám lẻ', ?, 20)",
        service,
        price);
    Long shift = jdbc.queryForObject("select id from shifts where code = 'MORNING'", Long.class);
    ScheduleResponse schedule =
        schedules.create(
            new SaveScheduleRequest(
                data.doctorId(),
                data.specialtyId(),
                data.clinicId(),
                data.roomId(),
                shift,
                data.workDate(),
                12,
                8));
    long user = user("PATIENT");
    jdbc.update("update patients set user_id = ? where id = ?", user, data.patientId());
    var ticket =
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
    long id =
        jdbc.queryForObject(
            "select id from appointments where public_id = ?", Long.class, ticket.publicId());
    return new Booked(id, ticket.publicId(), data.patientId(), tokenOf(user));
  }

  protected long user(String role) {
    return ScheduleTestData.user(jdbc, "pay_" + UUID.randomUUID(), "test-password", role);
  }

  protected String tokenOf(long userId) {
    String subject =
        jdbc.queryForObject("select public_id::text from users where id = ?", String.class, userId);
    return jwt.issue(subject).accessToken();
  }

  protected ResponseEntity<Map<String, Object>> request(
      HttpMethod method, String path, String token, Object body) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) {
      headers.setBearerAuth(token);
    }
    return restTemplate.exchange(
        path, method, new HttpEntity<>(body, headers), new ParameterizedTypeReference<>() {});
  }

  protected ResponseEntity<Map<String, Object>> pay(String token, UUID appointmentPublicId) {
    return request(
        HttpMethod.POST,
        PAYMENTS + "/vnpay",
        token,
        Map.of("appointmentPublicId", appointmentPublicId));
  }

  protected static Map<?, ?> data(ResponseEntity<Map<String, Object>> response) {
    return (Map<?, ?>) response.getBody().get("data");
  }

  /** Money already received for an appointment, as a previous payment would have left it. */
  protected long paidDeposit(long appointmentId, String amount) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    long invoice =
        jdbc.queryForObject(
            """
        insert into invoices (public_id, code, appointment_id, buyer_name_snapshot, subtotal,
          total_amount)
        values (?, ?, ?, 'Test patient', 100000, 100000) returning id
        """,
            Long.class,
            UUID.randomUUID(),
            "HD-" + reference,
            appointmentId);
    return jdbc.queryForObject(
        """
        insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, status,
          provider, provider_reference, idempotency_key, vnp_create_date)
        values (?, ?, ?, 'DEPOSIT', 'BANK_CARD', ?, 'SUCCEEDED', 'VNPAY', ?, ?, '20261201080000')
        returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "PT-" + reference,
        invoice,
        new BigDecimal(amount),
        reference,
        reference);
  }

  /** {@code pg_locks} is read live, also inside a transaction. */
  protected void awaitBlockedSessions(int count) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
    while (jdbc.queryForObject("select count(*) from pg_locks where not granted", Integer.class)
        < count) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("fewer than " + count + " sessions waited for a lock");
      }
      Thread.onSpinWait();
    }
  }
}
