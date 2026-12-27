package com.se100.clinic.company;

import com.se100.clinic.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

enum CompanyErrorCode implements ErrorCode {
  COMPANY_NOT_FOUND(HttpStatus.NOT_FOUND),
  CORPORATE_CONTRACT_NOT_FOUND(HttpStatus.NOT_FOUND),
  CONTRACT_PACKAGE_NOT_FOUND(HttpStatus.NOT_FOUND),
  CONTRACT_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND),
  COMPANY_DUPLICATE(HttpStatus.CONFLICT),
  CORPORATE_CONTRACT_DUPLICATE(HttpStatus.CONFLICT),
  CORPORATE_CONTRACT_INACTIVE(HttpStatus.CONFLICT),
  CORPORATE_CONTRACT_LOCKED(HttpStatus.CONFLICT),
  /** The contract was edited after the client read the version it sent. */
  CORPORATE_CONTRACT_CHANGED(HttpStatus.CONFLICT),
  CORPORATE_DATE_OUTSIDE_CONTRACT(HttpStatus.CONFLICT),
  CONTRACT_PACKAGE_DUPLICATE(HttpStatus.CONFLICT),
  CONTRACT_CAPACITY_EXCEEDED(HttpStatus.CONFLICT),
  CONTRACT_MEMBER_CONFLICT(HttpStatus.CONFLICT),
  CONTRACT_MEMBER_ALREADY_BOOKED(HttpStatus.CONFLICT),
  CORPORATE_IMPORT_INVALID(HttpStatus.BAD_REQUEST),
  /** The account is not an active HR account of this company. */
  COMPANY_HR_ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND);

  private final HttpStatus status;

  CompanyErrorCode(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }
}
