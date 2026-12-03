package com.se100.clinic.payment;

/**
 * VNPAY answered, but not with something that can be read. The message says what was wrong and
 * never repeats the answer, so it is safe to store and to log.
 */
class VnpayAnswerException extends RuntimeException {

  VnpayAnswerException(String message) {
    super(message);
  }

  VnpayAnswerException(String message, Throwable cause) {
    super(message, cause);
  }
}
