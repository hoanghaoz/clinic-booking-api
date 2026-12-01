package com.se100.clinic.payment;

/** VNPAY gave no answer at all: the connection failed or the time ran out. */
class VnpayUnavailableException extends RuntimeException {

  VnpayUnavailableException(Throwable cause) {
    super("VNPAY did not answer", cause);
  }
}
