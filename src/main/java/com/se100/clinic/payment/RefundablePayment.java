package com.se100.clinic.payment;

import java.math.BigDecimal;

/**
 * A payment that arrived, with what has already gone back or is on its way back. Only the rest can
 * still be refunded.
 */
record RefundablePayment(Payment payment, BigDecimal returned) {

  BigDecimal room() {
    return payment.getAmount().subtract(returned);
  }
}
