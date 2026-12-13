package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/** An issued invoice is fixed; what changes afterwards goes on an adjustment invoice. */
class InvoiceAdjustmentIntegrationTest extends AbstractPaymentIntegrationTest {

  @Autowired private InvoiceIssueService issuer;
  @Autowired private InvoiceChargeService charges;

  @Test
  void issueAll_shouldIssueTheDraftInvoice_andBeSafeToRepeat() {
    Booked booked = book(100000);
    long invoice = draftInvoice(booked.id());

    issuer.issueAll(booked.id());
    issuer.issueAll(booked.id());

    Map<String, Object> row = invoiceRow(invoice);
    assertThat(row.get("status")).isEqualTo("ISSUED");
    assertThat(row.get("issued_at")).isNotNull();
    assertThat(row.get("kind")).isEqualTo("STANDARD");
  }

  @Test
  void issueAll_shouldDoNothing_whenTheAppointmentHasNoInvoice() {
    Booked booked = book(100000);

    issuer.issueAll(booked.id());

    assertThat(count("select count(*) from invoices where appointment_id = ?", booked.id()))
        .isZero();
  }

  @Test
  void addAdditionalCharge_shouldAddToTheDraft_beforeTheInvoiceIsIssued() {
    Booked booked = book(100000);
    long invoice = draftInvoice(booked.id());

    charges.addAdditionalCharge(
        booked.id(), "Test patient", orderOf(booked), "Xét nghiệm", price("40000"));

    assertThat(count("select count(*) from invoices where appointment_id = ?", booked.id()))
        .isEqualTo(1);
    assertThat(invoiceRow(invoice).get("total_amount")).isEqualTo(new BigDecimal("140000.00"));
  }

  @Test
  void addAdditionalCharge_shouldOpenAnAdjustment_andLeaveTheIssuedInvoiceUntouched() {
    Booked booked = book(100000);
    long original = draftInvoice(booked.id());
    issuer.issueAll(booked.id());

    charges.addAdditionalCharge(
        booked.id(), "Someone else", orderOf(booked), "Siêu âm", price("60000"));

    Map<String, Object> issued = invoiceRow(original);
    assertThat(issued.get("status")).isEqualTo("ISSUED");
    assertThat(issued.get("total_amount")).isEqualTo(new BigDecimal("100000.00"));
    assertThat(count("select count(*) from invoice_items where invoice_id = ?", original))
        .isEqualTo(1);

    Map<String, Object> adjustment =
        jdbc.queryForMap(
            "select * from invoices where appointment_id = ? and kind = 'ADJUSTMENT'", booked.id());
    assertThat(adjustment.get("adjusts_invoice_id")).isEqualTo(original);
    assertThat(adjustment.get("status")).isEqualTo("DRAFT");
    assertThat(adjustment.get("total_amount")).isEqualTo(new BigDecimal("60000.00"));
    // The buyer stays the one written on the invoice that was issued.
    assertThat(adjustment.get("buyer_name_snapshot")).isEqualTo("Test patient");
  }

  @Test
  void addAdditionalCharge_shouldShareOneAdjustment_andIssueAllIssuesIt() {
    Booked booked = book(100000);
    draftInvoice(booked.id());
    issuer.issueAll(booked.id());

    charges.addAdditionalCharge(booked.id(), "x", orderOf(booked), "A", price("10000"));
    charges.addAdditionalCharge(booked.id(), "x", orderOf(booked), "B", price("20000"));
    issuer.issueAll(booked.id());

    assertThat(
            count(
                "select count(*) from invoices where appointment_id = ? and kind = 'ADJUSTMENT'",
                booked.id()))
        .isEqualTo(1);
    assertThat(
            count(
                "select count(*) from invoices where appointment_id = ? and status = 'ISSUED'",
                booked.id()))
        .isEqualTo(2);
  }

  @Test
  void database_shouldRefuseAnAdjustmentWithoutATarget_andATargetWithoutAnAdjustment() {
    Booked booked = book(100000);
    long original = draftInvoice(booked.id());

    assertThatThrownBy(
            () -> jdbc.update("update invoices set kind = 'ADJUSTMENT' where id = ?", original))
        .hasMessageContaining("ck_invoices_adjustment_target");
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "update invoices set adjusts_invoice_id = ? where id = ?", original, original))
        .hasMessageContaining("ck_invoices_adjustment_target");
    assertThatThrownBy(
            () -> jdbc.update("update invoices set status = 'ISSUED' where id = ?", original))
        .hasMessageContaining("ck_invoices_issued_at");
  }

  @Test
  void ledger_shouldListInvoicesPaymentsAndRefundsOfTheAppointment() {
    Booked booked = book(100000);
    long original = draftInvoice(booked.id());
    long payment = payOn(original, "130000");
    refund(payment, "30000");
    issuer.issueAll(booked.id());
    charges.addAdditionalCharge(booked.id(), "x", orderOf(booked), "Siêu âm", price("60000"));
    Desk desk = deskAt(clinicOf(booked));

    var response =
        request(
            HttpMethod.GET,
            PAYMENTS + "/appointments/" + codeOf(booked) + "/ledger",
            desk.token(),
            null);

    assertThat(response.getStatusCode().value()).isEqualTo(200);
    Map<?, ?> ledger = data(response);
    List<?> invoices = (List<?>) ledger.get("invoices");
    assertThat(invoices).hasSize(2);
    Map<?, ?> first = (Map<?, ?>) invoices.get(0);
    Map<?, ?> second = (Map<?, ?>) invoices.get(1);
    assertThat(first.get("kind")).isEqualTo("STANDARD");
    assertThat(first.get("status")).isEqualTo("ISSUED");
    assertThat(second.get("kind")).isEqualTo("ADJUSTMENT");
    assertThat(second.get("adjustsInvoiceCode")).isEqualTo(first.get("code"));
    assertThat((List<?>) second.get("lines")).hasSize(1);

    List<?> payments = (List<?>) ledger.get("payments");
    assertThat(payments).hasSize(1);
    Map<?, ?> collected = (Map<?, ?>) payments.get(0);
    assertThat(collected.get("invoiceCode")).isEqualTo(first.get("code"));
    List<?> refunds = (List<?>) ledger.get("refunds");
    assertThat(refunds).hasSize(1);
    assertThat(((Map<?, ?>) refunds.get(0)).get("receiptCode"))
        .isEqualTo(collected.get("receiptCode"));
  }

  @Test
  void ledger_shouldRefuseStaffOfAnotherClinic_andAnonymous() {
    Booked booked = book(100000);
    draftInvoice(booked.id());
    Desk elsewhere = deskAt(otherClinic());
    String path = PAYMENTS + "/appointments/" + codeOf(booked) + "/ledger";

    assertThat(request(HttpMethod.GET, path, elsewhere.token(), null).getStatusCode().value())
        .isEqualTo(403);
    assertThat(request(HttpMethod.GET, path, null, null).getStatusCode().value()).isEqualTo(401);
    assertThat(request(HttpMethod.GET, path, booked.token(), null).getStatusCode().value())
        .isEqualTo(403);
  }

  private record Desk(long staffId, UUID account, String token) {}

  /**
   * A real medical order of the appointment's visit: the invoice line points at it with a foreign
   * key, and its id is the charge key, so every call needs a fresh one.
   */
  private long orderOf(Booked booked) {
    Long visit =
        jdbc
            .query(
                "select id from medical_visits where appointment_id = ?",
                (rs, row) -> rs.getLong(1),
                booked.id())
            .stream()
            .findFirst()
            .orElseGet(() -> newVisit(booked));
    long item =
        jdbc.queryForObject(
            """
            insert into medical_items (public_id, name, price, type)
            values (?, ?, 10000, 'LAB') returning id
            """,
            Long.class,
            UUID.randomUUID(),
            "Dịch vụ thêm " + UUID.randomUUID().toString().substring(0, 8));
    return jdbc.queryForObject(
        """
        insert into medical_orders (public_id, code, visit_id, item_id, source, occurrence_no,
          item_name_snapshot, unit_price_snapshot, status, ordered_at)
        values (?, ?, ?, ?, 'ADDITIONAL', 1, 'Dịch vụ thêm', 10000, 'ORDERED', now())
        returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "ORD_" + UUID.randomUUID().toString().substring(0, 20),
        visit,
        item);
  }

  private long newVisit(Booked booked) {
    long staff =
        jdbc.queryForObject(
            "insert into staffs (public_id, user_id, name, status)"
                + " values (?, ?, 'Lễ tân', 'WORKING') returning id",
            Long.class,
            UUID.randomUUID(),
            user("MEDICAL_STAFF"));
    return jdbc.queryForObject(
        """
        insert into medical_visits (public_id, code, patient_id, appointment_id,
          received_by_staff_id, received_at, status)
        values (?, ?, ?, ?, ?, now(), 'IN_PROGRESS') returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "PTN_" + UUID.randomUUID().toString().substring(0, 20),
        booked.patientId(),
        booked.id(),
        staff);
  }

  private static BigDecimal price(String value) {
    return new BigDecimal(value);
  }

  private int count(String sql, Object arg) {
    return jdbc.queryForObject(sql, Integer.class, arg);
  }

  private Map<String, Object> invoiceRow(long id) {
    return jdbc.queryForMap("select * from invoices where id = ?", id);
  }

  /** A draft invoice of the visit with its base fee line, as a deposit would have opened it. */
  private long draftInvoice(long appointmentId) {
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
    jdbc.update(
        """
        insert into invoice_items (invoice_id, type, charge_key, description_snapshot, unit_price,
          line_total)
        values (?, 'BASE_FEE', ?, 'Phí khám', 100000, 100000)
        """,
        invoice,
        "APPOINTMENT:" + appointmentId);
    return invoice;
  }

  private long payOn(long invoice, String amount) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    return jdbc.queryForObject(
        """
        insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, status,
          idempotency_key)
        values (?, ?, ?, 'SETTLEMENT', 'CASH', ?, 'SUCCEEDED', ?) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "PT-" + reference,
        invoice,
        new BigDecimal(amount),
        reference);
  }

  private void refund(long payment, String amount) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    jdbc.update(
        """
        insert into refunds (public_id, code, payment_id, reason, amount, status, idempotency_key,
          refunded_at)
        values (?, ?, ?, 'OVERPAYMENT', ?, 'SUCCEEDED', ?, now())
        """,
        UUID.randomUUID(),
        "HT-" + reference,
        payment,
        new BigDecimal(amount),
        reference);
  }

  private String codeOf(Booked booked) {
    return jdbc.queryForObject(
        "select code from appointments where id = ?", String.class, booked.id());
  }

  private long clinicOf(Booked booked) {
    return jdbc.queryForObject(
        """
        select r.clinic_id from appointments a
          join doctor_schedules s on s.id = a.schedule_id join rooms r on r.id = s.room_id
        where a.id = ?
        """,
        Long.class,
        booked.id());
  }

  private long otherClinic() {
    return jdbc.queryForObject(
        """
        insert into clinics (public_id, code, name, address, phone_number, status)
        values (?, ?, 'Other clinic', 'Other address', '0900000001', 'OPENING') returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "OC_" + UUID.randomUUID().toString().substring(0, 12));
  }

  private Desk deskAt(long clinic) {
    long user = user("MEDICAL_STAFF");
    long staff =
        jdbc.queryForObject(
            "insert into staffs (public_id, user_id, name, status)"
                + " values (?, ?, 'Lễ tân', 'WORKING') returning id",
            Long.class,
            UUID.randomUUID(),
            user);
    jdbc.update("insert into clinic_staffs (clinic_id, staff_id) values (?, ?)", clinic, staff);
    UUID account =
        jdbc.queryForObject("select public_id from users where id = ?", UUID.class, user);
    return new Desk(staff, account, tokenOf(user));
  }
}
