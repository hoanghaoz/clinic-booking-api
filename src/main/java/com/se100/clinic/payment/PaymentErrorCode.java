package com.se100.clinic.payment;

import com.se100.clinic.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

enum PaymentErrorCode implements ErrorCode {
  PATIENT_PROFILE_REQUIRED(HttpStatus.CONFLICT),
  DEPOSIT_ALREADY_PAID(HttpStatus.CONFLICT),
  PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND),
  PAYMENT_SIGNATURE_INVALID(HttpStatus.BAD_REQUEST),
  PAYMENT_GATEWAY_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE),
  NO_OVERPAYMENT(HttpStatus.CONFLICT),
  VISIT_NOT_COMPLETED(HttpStatus.CONFLICT),
  APPOINTMENT_NOT_COLLECTABLE(HttpStatus.CONFLICT),
  NOTHING_TO_COLLECT(HttpStatus.CONFLICT),
  AMOUNT_MISMATCH(HttpStatus.CONFLICT),
  REFUND_NOT_FOUND(HttpStatus.NOT_FOUND),
  REFUND_NOT_CONFIRMABLE(HttpStatus.CONFLICT),
  INVOICE_NOT_FOUND(HttpStatus.NOT_FOUND),
  INVOICE_ALREADY_PAID(HttpStatus.CONFLICT),
  BANK_REFERENCE_USED(HttpStatus.CONFLICT),
  TRANSFER_NOT_FOUND(HttpStatus.NOT_FOUND),
  PAYMENT_NOT_CANCELLABLE(HttpStatus.CONFLICT),
  PAYMENT_NOT_RECEIVED(HttpStatus.CONFLICT);

  private final HttpStatus status;

  PaymentErrorCode(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }
}
