package com.se100.clinic.appointment;

import com.se100.clinic.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

enum WaitlistErrorCode implements ErrorCode {
  WAITLIST_NOT_FOUND(HttpStatus.NOT_FOUND),
  WAITLIST_SLOT_AVAILABLE(HttpStatus.CONFLICT),
  WAITLIST_DUPLICATE(HttpStatus.CONFLICT),
  WAITLIST_NOT_OFFERED(HttpStatus.CONFLICT),
  WAITLIST_OFFER_EXPIRED(HttpStatus.CONFLICT),
  WAITLIST_DEPOSIT_REQUIRED(HttpStatus.CONFLICT),
  WAITLIST_NOT_CANCELLABLE(HttpStatus.CONFLICT);

  private final HttpStatus status;

  WaitlistErrorCode(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }
}
