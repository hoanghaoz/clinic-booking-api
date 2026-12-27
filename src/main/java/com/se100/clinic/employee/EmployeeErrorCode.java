package com.se100.clinic.employee;

import com.se100.clinic.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** Business error codes of the {@code employee} module. */
enum EmployeeErrorCode implements ErrorCode {
  STAFF_NOT_FOUND(HttpStatus.NOT_FOUND),
  STAFF_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND),
  STAFF_CLINIC_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** The account's role is not MEDICAL_STAFF, so it could not work at a desk. */
  ACCOUNT_NOT_MEDICAL_STAFF(HttpStatus.BAD_REQUEST),
  STAFF_ALREADY_EXISTS(HttpStatus.CONFLICT);

  private final HttpStatus status;

  EmployeeErrorCode(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }
}
