package com.se100.clinic.shared.error;

import java.util.List;
import java.util.Map;
import lombok.Getter;

/**
 * Base class for expected, business-level failures. Carries an {@link ErrorCode}; {@link
 * GlobalExceptionHandler} turns it into a {@code ProblemDetail} with the code's HTTP status and
 * {@code code} field, so services never touch HTTP.
 *
 * <p>Throw it directly for module-specific rules:
 *
 * <pre>{@code
 * throw new BusinessException(BookingErrorCode.SLOT_FULL, "Khung giờ đã hết chỗ");
 * }</pre>
 *
 * <p>Never put sensitive data (national ID, medical history...) in the message — it is returned to
 * the client.
 */
@Getter
public class BusinessException extends RuntimeException {

  private final ErrorCode errorCode;

  /** -- GETTER -- Field-level details; empty unless the failure is about specific input fields. */
  private final transient List<FieldViolation> violations;

  public BusinessException(ErrorCode errorCode, String message) {
    this(errorCode, message, List.of());
  }

  /** Extra properties of the ProblemDetail, for failures whose client needs more than a code. */
  private final transient Map<String, Object> properties;

  public BusinessException(ErrorCode errorCode, String message, List<FieldViolation> violations) {
    this(errorCode, message, violations, Map.of());
  }

  public BusinessException(
      ErrorCode errorCode,
      String message,
      List<FieldViolation> violations,
      Map<String, Object> properties) {
    super(message);
    this.errorCode = errorCode;
    this.violations = List.copyOf(violations);
    this.properties = Map.copyOf(properties);
  }
}
