package com.se100.clinic.appointment;

import static org.assertj.core.api.Assertions.assertThat;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.appointment.BookingDtos.CreateRequest;
import com.se100.clinic.appointment.BookingDtos.Ticket;
import com.se100.clinic.auth.JwtTokenService;
import com.se100.clinic.config.RabbitMQConfig;
import com.se100.clinic.notification.dtos.AppointmentConfirmedMessage;
import com.se100.clinic.outbox.OutboxWorker;
import com.se100.clinic.schedule.ScheduleDtos.SaveScheduleRequest;
import com.se100.clinic.schedule.ScheduleDtos.ScheduleResponse;
import com.se100.clinic.schedule.ScheduleService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * An appointment that becomes CONFIRMED puts one message on the confirmation queue, whichever way
 * it got there. Listeners are off so the test can read the queue itself.
 */
@TestPropertySource(
    properties = {
      "spring.rabbitmq.listener.simple.auto-startup=false",
      "app.security.jwt.enabled=true",
      "app.security.jwt.secret=test-only-random-key-0123456789-abcdef",
      "app.booking.deposit-percent=30",
      // Deposits cannot be turned on without a payment gateway.
      "app.payment.vnpay.tmn-code=TESTTMN1",
      "app.payment.vnpay.hash-secret=integration-test-hash-secret"
    })
class AppointmentConfirmedMessageIntegrationTest extends AbstractIntegrationTest {
  private static final String BASE = "/api/v1/appointments";

  @ServiceConnection
  static final RabbitMQContainer RABBITMQ =
      new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.4.0-management-alpine"));

  static {
    RABBITMQ.start();
  }

  @Autowired private JdbcTemplate jdbc;
  @Autowired private JwtTokenService jwt;
  @Autowired private ScheduleService schedules;
  @Autowired private AppointmentBookingService booking;
  @Autowired private RabbitTemplate rabbitTemplate;
  @Autowired private AmqpAdmin amqpAdmin;
  @Autowired private OutboxWorker outboxWorker;

  @BeforeEach
  void emptyQueue() {
    // Other tests leave messages in the shared outbox; the relay must not send them here.
    jdbc.update("update outbox_messages set status = 'SENT' where status = 'PENDING'");
    amqpAdmin.purgeQueue(RabbitMQConfig.APPOINTMENT_CONFIRMED_QUEUE, true);
  }

  @Test
  void deskBooking_shouldQueueConfirmation_withDoctorAndClinicNames() {
    var data = ScheduleTestData.create(jdbc);
    var schedule = morning(data);

    Ticket ticket =
        booking.bookAtDesk(data.patientId(), staff(data).id(), serviceBooking(schedule));

    AppointmentConfirmedMessage message = nextMessage();
    assertThat(message.patientId()).isEqualTo(data.patientId());
    assertThat(message.appointmentCode()).isEqualTo(ticket.code());
    assertThat(message.startAt()).isEqualTo(ticket.startAt());
    // Both names are plain strings, so only the values can tell them apart.
    assertThat(message.doctorName()).isEqualTo("Test doctor");
    assertThat(message.clinicName()).isEqualTo("Test clinic");
    assertThat(message.preparationInstruction()).isEqualTo(ticket.preparationInstruction());
  }

  @Test
  void staffConfirm_shouldQueueConfirmation_whenAHeldAppointmentIsConfirmed() {
    var data = ScheduleTestData.create(jdbc);
    var schedule = morning(data);
    var staff = staff(data);
    var held =
        request(HttpMethod.POST, BASE, patientToken(data.patientId()), serviceBooking(schedule));
    Map<?, ?> ticket = data(held);
    assertThat(ticket.get("status")).isEqualTo("HELD");
    assertThat(noMessage()).as("a held appointment is not confirmed yet").isTrue();

    var confirmed =
        request(
            HttpMethod.PATCH,
            BASE + "/manage/" + ticket.get("publicId"),
            staff.token(),
            Map.of("action", "CONFIRM"));

    assertThat(confirmed.getStatusCode().value()).isEqualTo(200);
    AppointmentConfirmedMessage message = nextMessage();
    assertThat(message.patientId()).isEqualTo(data.patientId());
    assertThat(message.appointmentCode()).isEqualTo(ticket.get("code"));
    assertThat(message.doctorName()).isEqualTo("Test doctor");
    assertThat(message.clinicName()).isEqualTo("Test clinic");
  }

  @Test
  void staffConfirm_shouldQueueNothingMore_whenTheAppointmentIsAlreadyConfirmed() {
    var data = ScheduleTestData.create(jdbc);
    var schedule = morning(data);
    var staff = staff(data);
    var held =
        request(HttpMethod.POST, BASE, patientToken(data.patientId()), serviceBooking(schedule));
    String path = BASE + "/manage/" + data(held).get("publicId");
    request(HttpMethod.PATCH, path, staff.token(), Map.of("action", "CONFIRM"));
    nextMessage();

    var again = request(HttpMethod.PATCH, path, staff.token(), Map.of("action", "CONFIRM"));

    assertThat(again.getStatusCode().value()).isEqualTo(200);
    assertThat(noMessage()).isTrue();
  }

  /** Confirmations go through the outbox, so nothing reaches the queue until the relay runs. */
  private void relayOutbox() {
    ReflectionTestUtils.invokeMethod(outboxWorker, "processOutboxMessages");
  }

  private AppointmentConfirmedMessage nextMessage() {
    relayOutbox();
    AppointmentConfirmedMessage message =
        rabbitTemplate.receiveAndConvert(
            RabbitMQConfig.APPOINTMENT_CONFIRMED_QUEUE,
            5_000,
            new ParameterizedTypeReference<AppointmentConfirmedMessage>() {});
    assertThat(message).as("a confirmation message on the queue").isNotNull();
    return message;
  }

  private boolean noMessage() {
    relayOutbox();
    return rabbitTemplate.receive(RabbitMQConfig.APPOINTMENT_CONFIRMED_QUEUE, 1_000) == null;
  }

  private record Staff(long id, String token) {}

  /** A working staff member assigned to the clinic of the test data. */
  private Staff staff(ScheduleTestData data) {
    long user =
        ScheduleTestData.user(jdbc, "desk_" + UUID.randomUUID(), "test-password", "MEDICAL_STAFF");
    long staff =
        jdbc.queryForObject(
            "insert into staffs (public_id, user_id, name, status)"
                + " values (?, ?, 'Desk', 'WORKING') returning id",
            Long.class,
            UUID.randomUUID(),
            user);
    jdbc.update(
        "insert into clinic_staffs (clinic_id, staff_id) values (?, ?)", data.clinicId(), staff);
    return new Staff(staff, token(user));
  }

  private String patientToken(long patientId) {
    long user =
        ScheduleTestData.user(jdbc, "confirm_" + UUID.randomUUID(), "test-password", "PATIENT");
    jdbc.update("update patients set user_id = ? where id = ?", user, patientId);
    return token(user);
  }

  private String token(long user) {
    String subject =
        jdbc.queryForObject("select public_id::text from users where id = ?", String.class, user);
    return jwt.issue(subject).accessToken();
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

  private CreateRequest serviceBooking(ScheduleResponse schedule) {
    UUID service = UUID.randomUUID();
    jdbc.update(
        "insert into medical_services (public_id, name, price, duration_minutes)"
            + " values (?, 'Khám lẻ', 100000, 20)",
        service);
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
