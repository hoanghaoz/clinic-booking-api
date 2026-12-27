package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Staff at the desk record money the patient hands over: the deposit, then the rest. */
class CounterCollectionIntegrationTest extends AbstractPaymentIntegrationTest {

  @Test
  void collect_shouldTakeTheDepositAndConfirmAHeldAppointment() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));

    assertCollectNow(booked, desk, "DEPOSIT", "30000");
    var response = collect(booked, desk.token(), "CASH", "30000");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(data(response).get("kind")).isEqualTo("DEPOSIT");
    assertThat(data(response).get("receiptCode")).asString().startsWith("PT-");
    assertThat(statusOf(booked)).isEqualTo("CONFIRMED");
    Map<String, Object> payment = payments(booked).getFirst();
    assertThat(payment.get("status")).isEqualTo("SUCCEEDED");
    assertThat(payment.get("method")).isEqualTo("CASH");
    assertThat(payment.get("provider")).isNull();
    assertThat(payment.get("received_by_staff_id")).isEqualTo(desk.staffId());
    assertThat(payment.get("paid_at")).isNotNull();
    assertThat(data(settlement(booked, desk)).get("collectNow")).isNull();
  }

  @Test
  void collect_shouldTakeEverythingStillDue_onceThePatientIsCheckedIn() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    collect(booked, desk.token(), "CASH", "30000");
    setStatus(booked, "CHECKED_IN");

    assertCollectNow(booked, desk, "SETTLEMENT", "70000");
    var response = collect(booked, desk.token(), "BANK_CARD", "70000");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(statusOf(booked)).isEqualTo("CHECKED_IN");
    assertThat(data(settlement(booked, desk)).get("outcome")).isEqualTo("SETTLED");
    assertThat(payments(booked)).hasSize(2);
  }

  @Test
  void collect_shouldRefuseAnAmountOtherThanWhatIsDue() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));

    var response = collect(booked, desk.token(), "CASH", "20000");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(response.getBody().get("code")).isEqualTo("AMOUNT_MISMATCH");
    assertThat(payments(booked)).isEmpty();
  }

  @Test
  void collect_shouldRefuseASecondConfirmation() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    collect(booked, desk.token(), "CASH", "30000");

    var again = collect(booked, desk.token(), "CASH", "30000");

    assertThat(again.getBody().get("code")).isEqualTo("NOTHING_TO_COLLECT");
    assertThat(payments(booked)).hasSize(1);
  }

  @Test
  void collect_shouldTakeTheMoneyOnce_whenConfirmedTwiceAtTheSameTime() throws Exception {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<HttpStatus> confirm =
          () ->
              HttpStatus.valueOf(
                  collect(booked, desk.token(), "CASH", "30000").getStatusCode().value());
      List<Future<HttpStatus>> both = pool.invokeAll(List.of(confirm, confirm));

      assertThat(List.of(both.get(0).get(), both.get(1).get()))
          .containsExactlyInAnyOrder(HttpStatus.CREATED, HttpStatus.CONFLICT);
      assertThat(payments(booked)).hasSize(1);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void collect_shouldRefuseTheCompanyTransferMethod() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));

    var response = collect(booked, desk.token(), "COMPANY_TRANSFER", "30000");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(payments(booked)).isEmpty();
  }

  @Test
  void collect_shouldRefuseThePatientAndStaffOfAnotherClinic() {
    Booked booked = book(100000);
    Desk elsewhere = deskAt(otherClinic());

    assertThat(collect(booked, booked.token(), "CASH", "30000").getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(collect(booked, elsewhere.token(), "CASH", "30000").getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(payments(booked)).isEmpty();
  }

  @Test
  void collect_shouldRefuseACancelledAppointment() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    setStatus(booked, "CANCELLED");

    var response = collect(booked, desk.token(), "CASH", "30000");

    assertThat(response.getBody().get("code")).isEqualTo("APPOINTMENT_NOT_COLLECTABLE");
    assertThat(payments(booked)).isEmpty();
  }

  @Test
  void collect_shouldIssueTheInvoice_whenTheVisitWasClosedWithoutOne() {
    Booked booked = book(100000);
    Desk desk = deskAt(clinicOf(booked));
    setStatus(booked, "COMPLETED");

    collect(booked, desk.token(), "CASH", "100000");

    assertThat(
            jdbc.queryForList(
                "select status from invoices where appointment_id = ?", String.class, booked.id()))
        .containsExactly("ISSUED");
  }

  private ResponseEntity<Map<String, Object>> collect(
      Booked booked, String token, String method, String amount) {
    return request(
        HttpMethod.POST,
        PAYMENTS + "/appointments/" + codeOf(booked) + "/collections",
        token,
        Map.of("method", method, "amount", new BigDecimal(amount)));
  }

  private ResponseEntity<Map<String, Object>> settlement(Booked booked, Desk desk) {
    return request(
        HttpMethod.GET,
        PAYMENTS + "/appointments/" + codeOf(booked) + "/settlement",
        desk.token(),
        null);
  }

  private void assertCollectNow(Booked booked, Desk desk, String kind, String amount) {
    Map<?, ?> now = (Map<?, ?>) data(settlement(booked, desk)).get("collectNow");
    assertThat(now.get("kind")).isEqualTo(kind);
    assertThat(new BigDecimal(now.get("amount").toString())).isEqualByComparingTo(amount);
  }

  private List<Map<String, Object>> payments(Booked booked) {
    return jdbc.queryForList(
        """
        select p.* from payments p join invoices v on v.id = p.invoice_id
        where v.appointment_id = ? order by p.id
        """,
        booked.id());
  }

  private String statusOf(Booked booked) {
    return jdbc.queryForObject(
        "select status from appointments where id = ?", String.class, booked.id());
  }

  private void setStatus(Booked booked, String status) {
    jdbc.update("update appointments set status = ? where id = ?", status, booked.id());
  }
}
