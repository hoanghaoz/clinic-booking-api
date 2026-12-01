package com.se100.clinic.payment;

import java.time.Instant;

/** What VNPAY says happened to a payment. */
record VnpayResult(
    String responseCode, String transactionStatus, String transactionNo, Instant paidAt) {

  /** Both codes must say so; either one alone is not a payment. */
  boolean succeeded() {
    return "00".equals(responseCode) && "00".equals(transactionStatus);
  }

  /**
   * The customer may have been charged although the payment did not succeed: 07 is a suspected
   * transaction, status 04 one reversed after the bank took the money.
   */
  boolean doubtful() {
    return "07".equals(responseCode)
        || "07".equals(transactionStatus)
        || "04".equals(transactionStatus);
  }
}
