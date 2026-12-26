package com.se100.clinic.payment;

import java.math.BigDecimal;

/**
 * <b>PUBLIC</b> — what the payment module tells other modules about the final amount of a visit.
 */
public final class SettlementDtos {

  private SettlementDtos() {}

  /** Who owes whom once the visit is priced. */
  public enum Outcome {
    /** The patient still has to pay. */
    DUE,
    /** The clinic has collected more than the final amount and owes the patient the excess. */
    REFUND_DUE,
    /** What was collected is exactly the final amount. */
    SETTLED
  }

  /**
   * The final amount of one visit. All amounts are in VND and never negative.
   *
   * @param baseFee the price fixed when the appointment was booked, 0 under a corporate contract
   * @param additionalFees the fees of services the doctor ordered during the visit
   * @param totalFee {@code baseFee + additionalFees}
   * @param collected money received (payments that succeeded) less money returned or on its way
   *     back
   * @param amountDue what the patient still has to pay, 0 when nothing is owed
   * @param amountToReturn what the clinic has to give back, 0 when nothing is owed
   * @param outcome which of the two (or neither) applies
   */
  public record Settlement(
      Long appointmentId,
      BigDecimal baseFee,
      BigDecimal additionalFees,
      BigDecimal totalFee,
      BigDecimal collected,
      BigDecimal amountDue,
      BigDecimal amountToReturn,
      Outcome outcome) {
    public static Settlement of(
        Long appointmentId,
        BigDecimal baseFee,
        BigDecimal additionalFees,
        BigDecimal totalFee,
        BigDecimal collected,
        BigDecimal amountDue,
        BigDecimal amountToReturn,
        Outcome outcome) {
      return new Settlement(
          appointmentId,
          baseFee,
          additionalFees,
          totalFee,
          collected,
          amountDue,
          amountToReturn,
          outcome);
    }
  }
}
