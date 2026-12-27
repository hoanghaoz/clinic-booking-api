package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Closing a visit leaves the patient with an issued invoice that carries the visit's price. */
class VisitInvoiceIntegrationTest extends AbstractPaymentIntegrationTest {

  @Autowired private InvoiceIssueService issuer;

  @Test
  void issueForVisit_shouldCreateTheInvoice_whenNoDepositWasEverAsked() {
    Booked booked = book(100000);

    issuer.issueForVisit(booked.id());
    issuer.issueForVisit(booked.id());

    assertThat(statuses(booked)).containsExactly("ISSUED");
    assertThat(lineTypes(booked)).containsExactly("BASE_FEE");
    assertThat(total(booked)).isEqualByComparingTo("100000");
  }

  @Test
  void issueForVisit_shouldAddTheBaseFee_toADraftThatOnlyHoldsAddedServices() {
    Booked booked = book(100000);
    draftWithAdditionalLine(booked.id(), "40000");

    issuer.issueForVisit(booked.id());

    assertThat(statuses(booked)).containsExactly("ISSUED");
    assertThat(lineTypes(booked)).containsExactlyInAnyOrder("ADDITIONAL", "BASE_FEE");
    assertThat(total(booked)).isEqualByComparingTo("140000");
  }

  @Test
  void issueForVisit_shouldCreateNothing_whenThePatientPaysNothingForTheVisit() {
    Booked booked = book(100000);
    jdbc.update("update appointments set price_snapshot = 0 where id = ?", booked.id());

    issuer.issueForVisit(booked.id());

    assertThat(statuses(booked)).isEmpty();
  }

  private void draftWithAdditionalLine(long appointmentId, String price) {
    String reference = UUID.randomUUID().toString().replace("-", "");
    long invoice =
        jdbc.queryForObject(
            """
            insert into invoices (public_id, code, appointment_id, buyer_name_snapshot, subtotal,
              total_amount)
            values (?, ?, ?, 'Test patient', ?, ?) returning id
            """,
            Long.class,
            UUID.randomUUID(),
            "HD-" + reference,
            appointmentId,
            new BigDecimal(price),
            new BigDecimal(price));
    jdbc.update(
        """
        insert into invoice_items (invoice_id, type, charge_key, description_snapshot, unit_price,
          line_total)
        values (?, 'ADDITIONAL', ?, 'Xét nghiệm', ?, ?)
        """,
        invoice,
        "ORDER:" + reference,
        new BigDecimal(price),
        new BigDecimal(price));
  }

  private List<String> statuses(Booked booked) {
    return jdbc.queryForList(
        "select status from invoices where appointment_id = ?", String.class, booked.id());
  }

  private List<String> lineTypes(Booked booked) {
    return jdbc.queryForList(
        """
        select i.type from invoice_items i join invoices v on v.id = i.invoice_id
        where v.appointment_id = ?
        """,
        String.class,
        booked.id());
  }

  private BigDecimal total(Booked booked) {
    return jdbc.queryForObject(
        "select total_amount from invoices where appointment_id = ?",
        BigDecimal.class,
        booked.id());
  }
}
