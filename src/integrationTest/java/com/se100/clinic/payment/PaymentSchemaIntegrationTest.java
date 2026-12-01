package com.se100.clinic.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.se100.clinic.AbstractIntegrationTest;
import com.se100.clinic.ScheduleTestData;
import com.se100.clinic.payment.enums.PaymentKind;
import com.se100.clinic.payment.enums.PaymentMethod;
import com.se100.clinic.payment.enums.RefundReason;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code validate} also makes the context fail to start when an entity and a table disagree. */
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=validate")
class PaymentSchemaIntegrationTest extends AbstractIntegrationTest {
  private static final Instant LATER = Instant.parse("2026-12-01T01:02:03Z");

  @Autowired private JdbcTemplate jdbc;
  @Autowired private EntityManager entityManager;
  @Autowired private TransactionTemplate transaction;

  @Test
  void vnpayPayment_shouldStoreWhatWasSentAndTheQuerySchedule() {
    String reference = unique();
    long invoiceId = invoice();

    transaction.executeWithoutResult(
        status -> {
          Payment payment = new Payment();
          payment.setReceiptCode("PT-" + reference);
          payment.setInvoice(entityManager.getReference(Invoice.class, invoiceId));
          payment.setKind(PaymentKind.DEPOSIT);
          payment.setMethod(PaymentMethod.BANK_CARD);
          payment.setAmount(new BigDecimal("30000"));
          payment.setProvider("VNPAY");
          payment.setProviderReference(reference);
          payment.setIdempotencyKey(reference);
          payment.setVnpCreateDate("20261201080203");
          payment.setExpiresAt(LATER);
          payment.setProviderTransactionNo("14226112");
          payment.setProviderResponseCode("00");
          payment.setQueryAttempts(2);
          payment.setNextQueryAt(LATER.plus(Duration.ofMinutes(5)));
          entityManager.persist(payment);
        });

    var row =
        jdbc.queryForMap("select * from payments where provider_reference = ?", (Object) reference);
    assertThat(row)
        .containsEntry("vnp_create_date", "20261201080203")
        .containsEntry("expires_at", Timestamp.from(LATER))
        .containsEntry("provider_transaction_no", "14226112")
        .containsEntry("provider_response_code", "00")
        .containsEntry("query_attempts", 2)
        .containsEntry("next_query_at", Timestamp.from(LATER.plus(Duration.ofMinutes(5))));
  }

  @Test
  void vnpayPayment_shouldBeRejected_withoutAWellFormedCreateDate() {
    long invoiceId = invoice();

    for (String createDate : new String[] {null, "2026-12-01", "2026120108020"}) {
      assertThatThrownBy(() -> insertPayment(invoiceId, "VNPAY", unique(), createDate))
          .hasMessageContaining("ck_payments_vnpay_request");
    }
  }

  @Test
  void vnpayPayment_shouldBeRejected_withoutAReference() {
    long invoiceId = invoice();

    assertThatThrownBy(() -> insertPayment(invoiceId, "VNPAY", null, "20261201080203"))
        .hasMessageContaining("ck_payments_vnpay_request");
  }

  @Test
  void otherPayments_shouldNotNeedVnpayFields() {
    long id = insertPayment(invoice(), null, null, null);

    assertThat(
            jdbc.queryForObject(
                "select query_attempts from payments where id = ?", Integer.class, id))
        .isZero();
  }

  @Test
  void refund_shouldStoreItsClaimAndQuerySchedule() {
    long paymentId = insertPayment(invoice(), "VNPAY", unique(), "20261201080203");
    String code = "HT-" + unique();

    transaction.executeWithoutResult(
        status -> {
          Refund refund = new Refund();
          refund.setCode(code);
          refund.setPayment(entityManager.getReference(Payment.class, paymentId));
          refund.setReason(RefundReason.EARLY_CANCELLATION);
          refund.setAmount(new BigDecimal("30000"));
          refund.setProvider("VNPAY");
          refund.setIdempotencyKey(code);
          refund.setRequestedAt(LATER);
          refund.setRequestAttempts(1);
          refund.setNextAttemptAt(LATER.plus(Duration.ofMinutes(1)));
          refund.setQueryAttempts(3);
          refund.setNextQueryAt(LATER.plus(Duration.ofMinutes(6)));
          refund.setFailureNote("read timed out");
          entityManager.persist(refund);
        });

    assertThat(jdbc.queryForMap("select * from refunds where code = ?", (Object) code))
        .containsEntry("requested_at", Timestamp.from(LATER))
        .containsEntry("request_attempts", 1)
        .containsEntry("next_attempt_at", Timestamp.from(LATER.plus(Duration.ofMinutes(1))))
        .containsEntry("query_attempts", 3)
        .containsEntry("next_query_at", Timestamp.from(LATER.plus(Duration.ofMinutes(6))))
        .containsEntry("failure_note", "read timed out");
  }

  @Test
  void payment_shouldHaveAtMostOneRefundThatIsWaitingOrDone() {
    long paymentId = insertPayment(invoice(), "VNPAY", unique(), "20261201080203");
    long first = insertRefund(paymentId, "PENDING");

    assertThatThrownBy(() -> insertRefund(paymentId, "PENDING"))
        .hasMessageContaining("uq_refunds_one_open_per_payment");

    jdbc.update("update refunds set status = 'SUCCEEDED' where id = ?", first);
    assertThatThrownBy(() -> insertRefund(paymentId, "PENDING"))
        .hasMessageContaining("uq_refunds_one_open_per_payment");
  }

  @Test
  void payment_shouldAcceptANewRefund_afterOneFailedOrWasCancelled() {
    long paymentId = insertPayment(invoice(), "VNPAY", unique(), "20261201080203");
    insertRefund(paymentId, "FAILED");
    insertRefund(paymentId, "CANCELLED");

    insertRefund(paymentId, "PENDING");

    assertThat(
            jdbc.queryForObject(
                "select count(*) from refunds where payment_id = ?", Integer.class, paymentId))
        .isEqualTo(3);
  }

  private long invoice() {
    var data = ScheduleTestData.create(jdbc);
    Instant start = data.start();
    long schedule =
        data.schedule(
            data.doctorId(),
            data.roomId(),
            "MORNING",
            start,
            start.plus(Duration.ofHours(4)),
            "OPEN");
    long appointment = data.appointment(schedule, start, 20, "CONFIRMED");
    return jdbc.queryForObject(
        """
        insert into invoices (public_id, code, appointment_id, buyer_name_snapshot, subtotal,
          total_amount)
        values (?, ?, ?, 'Test patient', 100000, 100000) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "HD-" + unique(),
        appointment);
  }

  private long insertPayment(long invoiceId, String provider, String reference, String createDate) {
    return jdbc.queryForObject(
        """
        insert into payments (public_id, receipt_code, invoice_id, kind, method, amount, provider,
          provider_reference, idempotency_key, vnp_create_date)
        values (?, ?, ?, 'DEPOSIT', 'BANK_CARD', 30000, ?, ?, ?, ?) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "PT-" + unique(),
        invoiceId,
        provider,
        reference,
        unique(),
        createDate);
  }

  private long insertRefund(long paymentId, String status) {
    return jdbc.queryForObject(
        """
        insert into refunds (public_id, code, payment_id, reason, amount, status, idempotency_key)
        values (?, ?, ?, 'OTHER', 30000, ?, ?) returning id
        """,
        Long.class,
        UUID.randomUUID(),
        "HT-" + unique(),
        paymentId,
        status,
        unique());
  }

  private static String unique() {
    return UUID.randomUUID().toString().replace("-", "");
  }
}
