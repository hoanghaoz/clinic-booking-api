package com.se100.clinic.payment;

import com.se100.clinic.appointment.AppointmentDepositService;
import com.se100.clinic.payment.SettlementDtos.Outcome;
import com.se100.clinic.payment.SettlementDtos.Settlement;
import com.se100.clinic.payment.SettlementQueries.Totals;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * <b>PUBLIC</b> — what the patient finally pays for a visit: the booked price (nothing under a
 * corporate contract) plus the fees of services ordered during the visit, less what was collected.
 * Called by the examination flow (EXAM-09).
 */
@Service
@RequiredArgsConstructor
public class SettlementService {
  private final AppointmentDepositService appointmentDeposits;
  private final SettlementQueries queries;

  /** Read-only: nothing is written, so the answer can be asked for as often as needed. */
  @Transactional(readOnly = true)
  public Settlement settle(Long appointmentId) {
    BigDecimal baseFee = appointmentDeposits.patientPrice(appointmentId);
    Totals totals = queries.totalsOf(appointmentId);
    BigDecimal additionalFees = totals.additionalFees();
    BigDecimal totalFee = baseFee.add(additionalFees);

    // Money that arrived (deposits and counter payments) less what went or is going back.
    BigDecimal collected = totals.received().subtract(totals.returned());

    // Positive: the patient still owes it. Negative: the clinic holds more than the total.
    BigDecimal balance = totalFee.subtract(collected);
    Outcome outcome =
        switch (balance.signum()) {
          case 1 -> Outcome.DUE;
          case -1 -> Outcome.REFUND_DUE;
          default -> Outcome.SETTLED;
        };

    return Settlement.of(
        appointmentId,
        baseFee,
        additionalFees,
        totalFee,
        collected,
        balance.max(BigDecimal.ZERO),
        balance.negate().max(BigDecimal.ZERO),
        outcome);
  }
}
