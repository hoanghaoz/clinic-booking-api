package com.se100.clinic.payment;

import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the money side of a settlement in one statement, so the three sums share one snapshot. */
@Repository
@RequiredArgsConstructor
class SettlementQueries {

  /**
   * Three scalar subselects and no outer FROM: the statement always returns exactly one row, and
   * {@code coalesce} turns "nothing found" into 0 instead of null.
   */
  private static final String TOTALS =
      """
      select
        coalesce((select sum(i.line_total)
                    from invoice_items i join invoices v on v.id = i.invoice_id
                   where v.appointment_id = :appointmentId and i.type = 'ADDITIONAL'
                     and i.voided_at is null and v.status <> 'VOID'), 0) as additional_fees,
        coalesce((select sum(p.amount)
                    from payments p join invoices v on v.id = p.invoice_id
                   where v.appointment_id = :appointmentId and v.payer = 'PATIENT'
                     and p.status = 'SUCCEEDED'), 0) as received,
        coalesce((select sum(r.amount)
                    from refunds r join payments p on p.id = r.payment_id
                                   join invoices v on v.id = p.invoice_id
                   where v.appointment_id = :appointmentId and v.payer = 'PATIENT'
                     and p.status = 'SUCCEEDED'
                     and r.status in ('PENDING', 'SUCCEEDED')), 0) as returned
      """;

  private final JdbcClient db;

  /**
   * @param additionalFees fees of services ordered during the visit, voided lines left out
   * @param received money that arrived from the patient: deposits and counter payments. What a
   *     company paid on its own invoice is not the patient's money.
   * @param returned money already given back or on its way back
   */
  record Totals(BigDecimal additionalFees, BigDecimal received, BigDecimal returned) {}

  Totals totalsOf(Long appointmentId) {
    return db.sql(TOTALS).param("appointmentId", appointmentId).query(Totals.class).single();
  }
}
