package com.se100.clinic.payment;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;

/** VNPAY gave no answer at all: the connection failed or the time ran out. */
class VnpayUnavailableException extends RuntimeException {

  VnpayUnavailableException(Throwable cause) {
    super("VNPAY did not answer", cause);
  }

  /**
   * True only when the failure came before anything was sent, so the same request may be sent
   * again. A timeout while waiting for the answer is not such a failure: the request may have
   * arrived.
   */
  boolean neverReached() {
    for (Throwable cause = getCause(); cause != null; cause = cause.getCause()) {
      if (cause instanceof ConnectException
          || cause instanceof HttpConnectTimeoutException
          || cause instanceof UnknownHostException) {
        return true;
      }
    }
    return false;
  }
}
