package com.se100.clinic.payment;

import java.time.Instant;

/** What VNPAY says happened to a payment. */
record VnpayResult(
    String responseCode, String transactionStatus, String transactionNo, Instant paidAt) {

  /** VNPAY writes success as 00, both as a response code and as a transaction status. */
  static final String SUCCESS = "00";

  // The other values of vnp_TransactionStatus that are acted on.
  static final String INCOMPLETE = "01";
  static final String FAILED = "02";
  static final String REVERSED = "04";
  static final String SUSPECTED = "07";

  /** A payment VNPAY reports as made. */
  static VnpayResult paid(String transactionNo, Instant paidAt) {
    return new VnpayResult(SUCCESS, SUCCESS, transactionNo, paidAt);
  }

  /** A payment VNPAY reports as failed, without saying with which response code. */
  static VnpayResult failed(String transactionNo) {
    return new VnpayResult(null, FAILED, transactionNo, null);
  }

  /** Both codes must say so; either one alone is not a payment. */
  boolean succeeded() {
    return SUCCESS.equals(responseCode) && SUCCESS.equals(transactionStatus);
  }

  /**
   * The customer may have been charged although the payment did not succeed: 07 is a suspected
   * transaction, status 04 one reversed after the bank took the money.
   */
  boolean doubtful() {
    return SUSPECTED.equals(responseCode)
        || SUSPECTED.equals(transactionStatus)
        || REVERSED.equals(transactionStatus);
  }
}
