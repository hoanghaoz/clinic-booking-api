package com.se100.clinic.auth;

import com.se100.clinic.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

public enum AuthErrorCode implements ErrorCode {
  INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED),
  INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED),
  EMAIL_EXISTS(HttpStatus.CONFLICT),
  USERNAME_EXISTS(HttpStatus.CONFLICT),
  EMAIL_NOT_VERIFIED(HttpStatus.FORBIDDEN),
  INVALID_OTP(HttpStatus.BAD_REQUEST),
  /** A code was mailed to this address moments ago. */
  OTP_COOLDOWN(HttpStatus.TOO_MANY_REQUESTS),
  ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND),
  /** Patients and companies register themselves and never change role. */
  ACCOUNT_ROLE_NOT_ALLOWED(HttpStatus.BAD_REQUEST),
  OWN_ACCOUNT_PROTECTED(HttpStatus.CONFLICT),
  /** The uploaded file is not a JPG, PNG or WebP image. */
  PHOTO_INVALID(HttpStatus.BAD_REQUEST),
  /** The image host rejected the upload or could not be reached. */
  PHOTO_UPLOAD_FAILED(HttpStatus.BAD_GATEWAY),
  /** No image host is configured on this server. */
  PHOTO_UPLOAD_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);

  private final HttpStatus status;

  AuthErrorCode(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }
}
