package com.se100.clinic.assistant;

import com.se100.clinic.shared.error.ErrorCode;
import org.springframework.http.HttpStatus;

enum AssistantErrorCode implements ErrorCode {
  /** No API key for the model provider; the rest of the application keeps working. */
  ASSISTANT_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE),
  /** The model cannot answer right now. */
  ASSISTANT_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE);

  private final HttpStatus status;

  AssistantErrorCode(HttpStatus status) {
    this.status = status;
  }

  @Override
  public HttpStatus status() {
    return status;
  }
}
