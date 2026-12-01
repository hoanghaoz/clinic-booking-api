package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/** Cancelling an appointment queues the return of its deposit, in the same transaction. */
class CancellationRefundIntegrationTest extends AbstractVnpayIntegrationTest {

  private record Race(
      Future<Map<String, String>> call, Future<ResponseEntity<Map<String, Object>>> cancellation) {}

  @Test
  void cancellingInTime_shouldQueueARefundOfThePaidDeposit() {
    Attempt attempt = paid(book(100000));
    assertThat(depositPaid(detail(attempt.booked()))).isEqualByComparingTo("30000");

    var response = cancel(attempt.booked());

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertOneRefund(attempt, "EARLY_CANCELLATION", "30000.00");
    assertThat(refunds(attempt).getFirst())
        .containsEntry("cancellation_history_id", cancellation(attempt.booked(), "CANCELLED"));
    // The answer to the cancellation already counts the money as on its way back.
    assertThat(data(response).get("refundEligiblePercent")).isEqualTo(100);
    assertThat(depositPaid(response)).isEqualByComparingTo("0");
    assertThat(refundSeenByThePatient(attempt)).containsEntry("status", "PENDING");
  }

  @Test
  void cancellingLate_shouldKeepTheDeposit() {
    Attempt attempt = paid(book(100000));
    // The visit is a week away, inside a notice period of 1000 hours.
    policy(attempt.booked(), 1000, 100);

    var response = cancel(attempt.booked());

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(cancellation(attempt.booked(), "LATE_CANCELLED")).isNotNull();
    assertThat(refunds(attempt)).isEmpty();
    assertThat(data(response).get("refundEligiblePercent")).isEqualTo(0);
    assertThat(depositPaid(response)).isEqualByComparingTo("30000");
  }

  /** The notice period and the refund share bind the patient, not the clinic. */
  @Test
  void cancellationByTheClinic_shouldRefundInFull_evenInsideTheNoticePeriod() {
    Attempt attempt = paid(book(100000));
    policy(attempt.booked(), 1000, 50);

    var response = cancelAtDesk(attempt.booked(), null);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(cancellation(attempt.booked(), "LATE_CANCELLED")).isNull();
    assertOneRefund(attempt, "OTHER", "30000.00");
    assertThat(refunds(attempt).getFirst())
        .containsEntry("cancellation_history_id", cancellation(attempt.booked(), "CANCELLED"));
    assertThat(data(response).get("refundEligiblePercent")).isEqualTo(100);
    assertThat(depositPaid(response)).isEqualByComparingTo("0");
    assertThat(data(detail(attempt.booked())).get("refundEligiblePercent")).isEqualTo(100);
  }

  /** A patient who phones the desk is treated as one who cancels online. */
  @Test
  void lateCancellationEnteredAtThePatientsRequest_shouldKeepTheDeposit() {
    Attempt attempt = paid(book(100000));
    policy(attempt.booked(), 1000, 100);

    var response = cancelAtDesk(attempt.booked(), true);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(
            jdbc.queryForMap(
                "select actor, requested_by_patient from appointment_histories where id = ?",
                cancellation(attempt.booked(), "LATE_CANCELLED")))
        .containsEntry("actor", "STAFF")
        .containsEntry("requested_by_patient", true);
    assertThat(refunds(attempt)).isEmpty();
    assertThat(data(response).get("refundEligiblePercent")).isEqualTo(0);
    assertThat(depositPaid(response)).isEqualByComparingTo("30000");
  }

  @Test
  void timelyCancellationEnteredAtThePatientsRequest_shouldFollowThePolicy() {
    Attempt attempt = paid(book(100000));
    policy(attempt.booked(), 24, 50);

    var response = cancelAtDesk(attempt.booked(), true);

    assertOneRefund(attempt, "EARLY_CANCELLATION", "15000.00");
    assertThat(data(response).get("refundEligiblePercent")).isEqualTo(50);
    assertThat(data(detail(attempt.booked())).get("refundEligiblePercent")).isEqualTo(50);
  }

  @Test
  void partialRefundPolicy_shouldRoundDownToTheDong() {
    // A deposit of 30001, so half of it is not a whole number of dong.
    Attempt attempt = paid(book(100005));
    policy(attempt.booked(), 24, 50);

    var response = cancel(attempt.booked());

    assertOneRefund(attempt, "EARLY_CANCELLATION", "15000.00");
    assertThat(depositPaid(response)).isEqualByComparingTo("15001");
  }

  @Test
  void policyThatRefundsNothing_shouldQueueNothing() {
    Attempt attempt = paid(book(100000));
    policy(attempt.booked(), 24, 0);

    assertThat(cancel(attempt.booked()).getStatusCode().value()).isEqualTo(200);

    assertThat(refunds(attempt)).isEmpty();
  }

  @Test
  void cancellingBeforeAnyMoneyArrived_shouldQueueNothing() {
    Booked booked = book(100000);
    Attempt pending = attempt(booked);
    Attempt failed = attempt(booked);
    send(result(failed, "24", "02"));

    assertThat(cancel(booked).getStatusCode().value()).isEqualTo(200);

    assertThat(refunds(pending)).isEmpty();
    assertThat(refunds(failed)).isEmpty();
  }

  @Test
  void reschedulingAPaidAppointment_shouldKeepItsDeposit() {
    Attempt attempt = paid(book(100000));
    var current =
        jdbc.queryForMap(
            """
            select s.public_id, a.start_at from appointments a
            join doctor_schedules s on s.id = a.schedule_id where a.id = ?
            """,
            attempt.booked().id());

    var response =
        request(
            HttpMethod.PATCH,
            "/api/v1/appointments/me/" + attempt.booked().publicId(),
            attempt.booked().token(),
            Map.of(
                "action",
                "RESCHEDULE",
                "schedulePublicId",
                current.get("public_id"),
                "startAt",
                ((Timestamp) current.get("start_at")).toInstant().plus(20, ChronoUnit.MINUTES)));

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    assertThat(refunds(attempt)).isEmpty();
    assertThat(depositPaid(response)).isEqualByComparingTo("30000");
  }

  @Test
  void cancellingAfterADuplicatePayment_shouldRefundEachPaymentOnce() {
    Booked booked = book(100000);
    Attempt first = attempt(booked);
    Attempt second = attempt(booked);
    send(success(first));
    send(success(second));
    // The duplicate is already waiting to go back.
    assertThat(depositPaid(detail(booked))).isEqualByComparingTo("30000");

    assertThat(cancel(booked).getStatusCode().value()).isEqualTo(200);

    assertOneRefund(first, "EARLY_CANCELLATION", "30000.00");
    assertOneRefund(second, "OVERPAYMENT", "30000.00");
  }

  /** A constraint added for this test makes the refund of this payment impossible to insert. */
  @Test
  void refundThatCannotBeRecorded_shouldUndoTheCancellation() {
    Attempt attempt = paid(book(100000));
    jdbc.execute(
        "alter table refunds add constraint ck_refunds_rejected_by_test check (payment_id <> "
            + payment(attempt).get("id")
            + ") not valid");
    try {
      assertThat(cancel(attempt.booked()).getStatusCode().isError()).isTrue();

      assertThat(appointment(attempt.booked())).containsEntry("status", "CONFIRMED");
      assertThat(cancellation(attempt.booked(), "CANCELLED")).isNull();
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from appointment_slots"
                      + " where appointment_id = ? and released_at is null",
                  Integer.class,
                  attempt.booked().id()))
          .isEqualTo(2);
    } finally {
      jdbc.execute("alter table refunds drop constraint ck_refunds_rejected_by_test");
    }

    assertThat(cancel(attempt.booked()).getStatusCode().value()).isEqualTo(200);
    assertOneRefund(attempt, "EARLY_CANCELLATION", "30000.00");
  }

  /**
   * The notification takes the patient lock and waits for the appointment, which is held here; the
   * cancellation then waits for the patient. The money is recorded first and the cancellation
   * returns it.
   */
  @Test
  void paymentWinningTheRaceWithACancellation_shouldBeRefundedOnceByIt() throws Exception {
    Attempt attempt = attempt(book(100000));

    try (var executor = Executors.newFixedThreadPool(2)) {
      Race race =
          transaction.execute(
              tx -> {
                lockAppointment(attempt.booked());
                var call = executor.submit(() -> send(success(attempt)));
                awaitBlockedSessions(1);
                var cancellation = executor.submit(() -> cancel(attempt.booked()));
                awaitBlockedSessions(2);
                return new Race(call, cancellation);
              });
      assertBothSucceeded(race);
    }

    assertThat(appointment(attempt.booked())).containsEntry("status", "CANCELLED");
    assertOneRefund(attempt, "EARLY_CANCELLATION", "30000.00");
  }

  /**
   * The other order. The cancellation cannot see the payment, which is not committed yet, so the
   * notification returns the money once it finds the appointment cancelled.
   */
  @Test
  void cancellationWinningTheRaceWithAPayment_shouldBeRefundedOnceByTheNotification()
      throws Exception {
    Attempt attempt = attempt(book(100000));

    try (var executor = Executors.newFixedThreadPool(2)) {
      Race race =
          transaction.execute(
              tx -> {
                lockAppointment(attempt.booked());
                var cancellation = executor.submit(() -> cancel(attempt.booked()));
                awaitBlockedSessions(1);
                var call = executor.submit(() -> send(success(attempt)));
                awaitBlockedSessions(2);
                return new Race(call, cancellation);
              });
      assertBothSucceeded(race);
    }

    assertThat(appointment(attempt.booked())).containsEntry("status", "CANCELLED");
    assertOneRefund(attempt, "OTHER", "30000.00");
  }

  private static void assertBothSucceeded(Race race) throws Exception {
    assertThat(race.call().get(15, TimeUnit.SECONDS)).containsEntry("RspCode", "00");
    assertThat(race.cancellation().get(15, TimeUnit.SECONDS).getStatusCode().value())
        .isEqualTo(200);
  }

  private Attempt paid(Booked booked) {
    Attempt attempt = attempt(booked);
    assertThat(send(success(attempt))).containsEntry("RspCode", "00");
    return attempt;
  }

  private ResponseEntity<Map<String, Object>> cancel(Booked booked) {
    return request(
        HttpMethod.PATCH,
        "/api/v1/appointments/me/" + booked.publicId(),
        booked.token(),
        Map.of("action", "CANCEL", "reason", "Đổi kế hoạch"));
  }

  /** A receptionist assigned to the clinic of the visit cancels it. */
  private ResponseEntity<Map<String, Object>> cancelAtDesk(
      Booked booked, Boolean requestedByPatient) {
    long user = user("MEDICAL_STAFF");
    long staff =
        jdbc.queryForObject(
            """
            insert into staffs (public_id, user_id, name, status)
            values (?, ?, 'Lễ tân', 'WORKING') returning id
            """,
            Long.class,
            UUID.randomUUID(),
            user);
    jdbc.update(
        """
        insert into clinic_staffs (clinic_id, staff_id)
        select r.clinic_id, ? from appointments a
        join doctor_schedules s on s.id = a.schedule_id
        join rooms r on r.id = s.room_id where a.id = ?
        """,
        staff,
        booked.id());
    Map<String, Object> body = new HashMap<>();
    body.put("action", "CANCEL");
    body.put("reason", "Bác sĩ nghỉ đột xuất");
    if (requestedByPatient != null) {
      body.put("requestedByPatient", requestedByPatient);
    }
    return request(
        HttpMethod.PATCH, "/api/v1/appointments/manage/" + booked.publicId(), tokenOf(user), body);
  }

  private ResponseEntity<Map<String, Object>> detail(Booked booked) {
    return request(
        HttpMethod.GET, "/api/v1/appointments/me/" + booked.publicId(), booked.token(), null);
  }

  private static BigDecimal depositPaid(ResponseEntity<Map<String, Object>> detail) {
    Map<?, ?> appointment = (Map<?, ?>) data(detail).get("appointment");
    return new BigDecimal(appointment.get("depositPaid").toString());
  }

  private void policy(Booked booked, int freeHours, int refundPercent) {
    jdbc.update(
        "update appointments set cancellation_policy_snapshot = ?::jsonb where id = ?",
        "{\"freeCancellationHours\":%d,\"eligibleDepositRefundPercent\":%d}"
            .formatted(freeHours, refundPercent),
        booked.id());
  }

  /** The id of the history row of that action, null when there is none. */
  private Long cancellation(Booked booked, String action) {
    var ids =
        jdbc.queryForList(
            "select id from appointment_histories where appointment_id = ? and action = ?",
            Long.class,
            booked.id(),
            action);
    return ids.isEmpty() ? null : ids.getFirst();
  }

  private void assertOneRefund(Attempt attempt, String reason, String amount) {
    List<Map<String, Object>> refunds = refunds(attempt);
    assertThat(refunds).hasSize(1);
    assertThat(refunds.getFirst())
        .containsEntry("reason", reason)
        .containsEntry("status", "PENDING")
        .containsEntry("amount", new BigDecimal(amount))
        .containsEntry("provider", "VNPAY")
        .containsEntry("requested_at", null)
        .containsEntry("refunded_at", null);
  }
}
